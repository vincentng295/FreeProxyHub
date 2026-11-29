# Free Proxy Hub

Android app that gets free proxies from ProxyScrape and connects through [Magic V2Ray](https://github.com/vincentng295/Magic_V2Ray). Unofficial app.

Languages: English (default), Vietnamese.

Requires Magic V2Ray with **API level 3**.

## Usage
- **Automatic:** pick a protocol and a country, then tap Connect (up to 256 proxies, `leastPing`).
- **Manual:** filter, select a proxy, then tap Connect.
- **Chain:** phone → your Magic V2Ray node → ProxyScrape proxy (exit). Allow node access, pick your node, then use the best proxy or one from the manual list.

SOCKS4 cannot be connected, and HTTPS proxies are left out: Magic V2Ray supports neither. Do not sign in to important accounts over a public proxy.

## Build
```sh
./build.sh           # release APK in dist/
./build.sh --debug   # debug APK
./build.sh --test    # tests only
```
Requires JDK 17, the Android SDK and Gradle 8.7+.

## Signing
Create `MV2R_KEYSTORE.env` (or the GitHub secret `MV2R_KEYSTORE_ENV`):
```
MV_KEY_PASSWORD=
MV_KEYSTORE_PASSWORD=
MV_KEY_ALIAS=
MV_KEYSTORE_BASE64=
```
Without a keystore the APK is signed with the debug key.
