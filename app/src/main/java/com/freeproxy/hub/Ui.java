package com.freeproxy.hub;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/** Colours and small view builders for the dark dashboard look. */
final class Ui {
    static final int BG = 0xFF171C2E;
    static final int CARD = 0xFF222A42;
    static final int CARD_SELECTED = 0xFF2C4670;
    static final int LINE = 0xFF353F5C;
    static final int ACCENT = 0xFF3D8BDB;
    static final int TEXT = 0xFFF3F5FA;
    static final int MUTED = 0xFFA7B0C8;
    static final int GREEN = 0xFF4ED164;
    static final int AMBER = 0xFFF2B84B;
    static final int RED = 0xFFE86A6A;

    private Ui() {
    }

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable box(Context c, int fill, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radius));
        d.setStroke(dp(c, 1), stroke);
        return d;
    }

    static TextView text(Context c, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** A flat clickable text used as button and chip. */
    static TextView button(Context c, String s, int fill, Runnable action) {
        TextView t = text(c, s, 14, TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 44));
        t.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        paint(t, fill);
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(v -> action.run());
        return t;
    }

    static void paint(View v, int fill) {
        Context c = v.getContext();
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                box(c, fill, fill == CARD ? LINE : fill, 10), null));
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** Equal-width cell of a row. */
    static LinearLayout.LayoutParams cell(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        return p;
    }

    static LinearLayout.LayoutParams wide(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        return p;
    }

    static Spinner spinner(Context c) {
        Spinner s = new Spinner(c);
        s.setMinimumHeight(dp(c, 44));
        return s;
    }

    static void fill(Spinner s, List<String> items) {
        ArrayAdapter<String> a = new ArrayAdapter<>(s.getContext(), android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
    }

    static String flag(String code) {
        if (code == null || !code.matches("[A-Z]{2}")) return "🌐";
        return new String(Character.toChars(0x1F1E6 + code.charAt(0) - 'A'))
                + new String(Character.toChars(0x1F1E6 + code.charAt(1) - 'A'));
    }

    static String countryName(Context c, String code, String fallback) {
        // in the language of the strings shown (English unless a translation applies)
        String n = new Locale("", code).getDisplayCountry(new Locale(c.getString(R.string.language_code)));
        return n.isEmpty() || n.equals(code) ? fallback : n;
    }
}
