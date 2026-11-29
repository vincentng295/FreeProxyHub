#!/usr/bin/env bash
#
# Free Proxy Hub: builder.
#
#   ./build.sh               run the host tests, then build the release APK -> dist/
#   ./build.sh --debug       build the debug APK instead
#   ./build.sh --test        only the host tests (plain JDK, no Android SDK needed)
#   ./build.sh --clean       clean first
#
# Needs JDK 17+ and an Android SDK (ANDROID_HOME / ANDROID_SDK_ROOT, or sdk.dir in local.properties).
# Uses ./gradlew when the project has a wrapper, else `gradle` (8.7+ for AGP 8.5).
#
# Signing (release): MV_KEYSTORE_BASE64, MV_KEYSTORE_PASSWORD, MV_KEY_ALIAS, MV_KEY_PASSWORD, read from
#   1. the variable MV2R_KEYSTORE_ENV (the whole text of the env file, e.g. a CI secret), else
#   2. the file MV2R_KEYSTORE.env (another path: MV2R_KEYSTORE_ENV_FILE), see MV2R_KEYSTORE.env.example.
# The spelling M2VR_KEYSTORE_ENV / M2VR_KEYSTORE.env is accepted too.
# Anything left empty falls back to EX_KEYSTORE_BASE64 (or EX_KEYSTORE, a file path), EX_KEYSTORE_PASSWORD,
# EX_KEY_ALIAS, EX_KEY_PASSWORD. With no keystore at all the debug key is used.
#
set -euo pipefail

cd "$(dirname "$0")"
OUT="dist"
NAME="free-proxy-hub"
VARIANT="Release"
DO_BUILD=1
DO_CLEAN=0
KS_TMP=""

cleanup() { if [[ -n $KS_TMP ]]; then rm -f "$KS_TMP"; fi; }
trap cleanup EXIT

die() { echo "$*" >&2; exit 1; }

for arg in "$@"; do
    case "$arg" in
        --debug) VARIANT="Debug" ;;
        --test)  DO_BUILD=0 ;;
        --clean) DO_CLEAN=1 ;;
        -h|--help) sed -n '2,21p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        *) echo "unknown option: $arg (see --help)" >&2; exit 2 ;;
    esac
done

# ------------------------------------------------------------------------------- tests
run_tests() {
    command -v javac >/dev/null || die "javac not found (JDK needed for the tests)"
    local pkg=app/src/main/java/com/freeproxy/hub
    local tmp; tmp=$(mktemp -d)
    echo "==> host tests"
    javac -encoding utf-8 -Xlint:all -d "$tmp" "$pkg/Proxy.java" "$pkg/ProxySelector.java" tests/ProxySelectorTest.java
    java -cp "$tmp" com.freeproxy.hub.ProxySelectorTest
    rm -rf "$tmp"
}

# ------------------------------------------------------------------------------- signing
MV_KEYSTORE_BASE64="" MV_KEYSTORE_PASSWORD="" MV_KEY_ALIAS="" MV_KEY_PASSWORD=""

# Reads KEY=VALUE lines from stdin. The text is parsed, never sourced or evaluated.
parse_keystore_env() {
    local line key val
    while IFS= read -r line || [[ -n $line ]]; do
        line=${line%$'\r'}
        line=${line#"${line%%[![:space:]]*}"}
        case "$line" in ''|'#'*) continue ;; esac
        line=${line#export }
        [[ $line == *=* ]] || continue
        key=${line%%=*}
        val=${line#*=}
        if [[ $val == \"*\" || $val == \'*\' ]]; then val=${val:1:${#val}-2}; fi
        case "$key" in
            MV_KEYSTORE_BASE64|MV_KEYSTORE_PASSWORD|MV_KEY_ALIAS|MV_KEY_PASSWORD) printf -v "$key" '%s' "$val" ;;
        esac
    done
}

setup_signing() {
    local text="${MV2R_KEYSTORE_ENV:-${M2VR_KEYSTORE_ENV:-}}"
    local file="${MV2R_KEYSTORE_ENV_FILE:-MV2R_KEYSTORE.env}"
    if [[ ! -f $file && -z ${MV2R_KEYSTORE_ENV_FILE:-} && -f M2VR_KEYSTORE.env ]]; then file="M2VR_KEYSTORE.env"; fi

    if [[ -n $text ]]; then
        echo "==> keystore settings from MV2R_KEYSTORE_ENV"
        parse_keystore_env <<<"$text"
    elif [[ -f $file ]]; then
        echo "==> keystore settings from $file"
        parse_keystore_env <"$file"
    elif [[ -n ${MV2R_KEYSTORE_ENV_FILE:-} ]]; then
        die "MV2R_KEYSTORE_ENV_FILE does not exist: $file"
    fi

    local b64="${MV_KEYSTORE_BASE64:-${EX_KEYSTORE_BASE64:-}}"
    if [[ -z $b64 && -z ${EX_KEYSTORE:-} ]]; then
        echo "==> no keystore: signing with the debug key"
        return
    fi
    export EX_KEYSTORE_PASSWORD="${MV_KEYSTORE_PASSWORD:-${EX_KEYSTORE_PASSWORD:-}}"
    export EX_KEY_ALIAS="${MV_KEY_ALIAS:-${EX_KEY_ALIAS:-}}"
    export EX_KEY_PASSWORD="${MV_KEY_PASSWORD:-${EX_KEY_PASSWORD:-}}"
    local v
    for v in EX_KEYSTORE_PASSWORD EX_KEY_ALIAS EX_KEY_PASSWORD; do
        [[ -n ${!v} ]] || die "keystore given but ${v/EX_/MV_} (or $v) is empty"
    done

    if [[ -n $b64 ]]; then
        KS_TMP=$(mktemp)            # mode 600, removed on exit
        printf '%s' "$b64" | tr -d ' \r\n' | base64 -d >"$KS_TMP" || die "the keystore is not valid base64"
        [[ -s $KS_TMP ]] || die "the decoded keystore is empty"
        export EX_KEYSTORE="$KS_TMP"
    else
        [[ -f $EX_KEYSTORE ]] || die "EX_KEYSTORE does not exist: $EX_KEYSTORE"
        # Gradle resolves a relative path against app/, so make it absolute
        EX_KEYSTORE="$(cd "$(dirname "$EX_KEYSTORE")" && pwd)/$(basename "$EX_KEYSTORE")"
        export EX_KEYSTORE
    fi
    echo "==> signing with your own key"
}

# ------------------------------------------------------------------------------- build
find_sdk() {
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [[ -z $sdk && -f local.properties ]]; then
        sdk=$(sed -n 's/^sdk\.dir=//p' local.properties | head -n 1)
    fi
    [[ -n $sdk && -d $sdk ]] || die "Android SDK not found: set ANDROID_HOME or sdk.dir in local.properties"
    echo "$sdk"
}

gradle_cmd() {
    if [[ -x ./gradlew ]]; then echo "./gradlew"; return; fi
    command -v gradle >/dev/null || die "neither ./gradlew nor gradle found"
    echo "gradle"
}

build_apk() {
    local app_id version
    app_id=$(sed -n "s/^[[:space:]]*applicationId[[:space:]]*'\(.*\)'.*/\1/p" app/build.gradle | head -n 1)
    version=$(sed -n "s/^[[:space:]]*versionName[[:space:]]*'\(.*\)'.*/\1/p" app/build.gradle | head -n 1)
    [[ -n $app_id && -n $version ]] || die "cannot read applicationId / versionName from app/build.gradle"

    local sdk; sdk=$(find_sdk)
    export ANDROID_HOME="$sdk"
    local g; g=$(gradle_cmd)
    echo "==> ${NAME} ${version} (${VARIANT}), SDK: ${sdk}"
    if [[ $VARIANT == Release ]]; then setup_signing; fi
    if [[ $DO_CLEAN == 1 ]]; then "$g" --no-daemon -q clean; fi
    "$g" --no-daemon ":app:assemble${VARIANT}"

    local lower; lower=$(echo "$VARIANT" | tr 'A-Z' 'a-z')
    local apk; apk=$(find "app/build/outputs/apk/${lower}" -name '*.apk' | head -n 1)
    [[ -n $apk ]] || die "no APK produced under app/build/outputs/apk/${lower}"

    mkdir -p "$OUT"
    local dest="${OUT}/${NAME}-${version}-${lower}.apk"
    cp -f "$apk" "$dest"
    unzip -tq "$dest" >/dev/null || die "$dest is not a valid zip/APK"
    echo "==> ${dest} ($(du -h "$dest" | cut -f1)), applicationId ${app_id}"
}

run_tests
if [[ $DO_BUILD == 1 ]]; then build_apk; fi
