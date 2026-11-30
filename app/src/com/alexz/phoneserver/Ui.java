package com.alexz.phoneserver;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Minimal visual vocabulary for the one-screen Control app. */
final class Ui {

    static final int BG = 0xFFF7F5F0;
    static final int TEXT = 0xFF171717;
    static final int MUTED = 0xFF78716C;
    static final int LINE = 0xFFE7E2D9;
    static final int CARD = 0xFFFFFFFF;
    static final int ACCENT = 0xFFA16207;
    static final int DANGER = 0xFF7F1D1D;
    static final int OK = 0xFF15803D;
    static final int BAD = 0xFFB91C1C;
    static final int BUSY = 0xFF1D4ED8;

    private Ui() {
    }

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, String value, float size, int color) {
        TextView t = new TextView(c);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    static GradientDrawable rounded(int color, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static TextView button(Context c, String label, boolean primary, boolean danger, View.OnClickListener click) {
        TextView b = text(c, label, 16, primary ? 0xFFFFFFFF : TEXT);
        b.setBackground(rounded(danger ? DANGER : primary ? ACCENT : CARD, 14, c));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, primary ? 52 : 46));
        b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (!primary) {
            b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        }
        b.setOnClickListener(click);
        return b;
    }

    static LinearLayout card(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(CARD);
        box.setBackground(rounded(CARD, 16, c));
        box.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        return box;
    }
}
