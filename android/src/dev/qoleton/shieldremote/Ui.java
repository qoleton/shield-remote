package dev.qoleton.shieldremote;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The look, in one place. Sizes are in dp. */
final class Ui {
    static final int BG = 0xFF1C1C20, CARD = 0xFF28282E, CARD2 = 0xFF383840, LIT = 0xFF4A4A54, INK = 0xFFF2F2F6, SUB = 0xFF9C9CAA, BAD = 0xFFFF786E;

    private Ui() {}

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable shape(Context c, int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radius));
        return d;
    }

    static Drawable button(Context c, int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape(c, color, radius), shape(c, 0xFFFFFFFF, radius));
    }

    static TextView text(Context c, String s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    static TextView push(Context c, String s, int color, int ink, View.OnClickListener act) {
        TextView t = text(c, s, 15, ink);
        t.setGravity(Gravity.CENTER);
        t.setBackground(button(c, color, 14));
        t.setOnClickListener(act);
        return t;
    }

    static ImageView icon(Context c, int res, String says, int color) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(INK));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setContentDescription(says);
        v.setBackground(button(c, color, 14));
        v.setClickable(true);
        return v;
    }

    static EditText field(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(16);
        e.setTextColor(INK);
        e.setHintTextColor(SUB);
        e.setSingleLine(true);
        e.setBackground(shape(c, CARD, 14));
        e.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        return e;
    }

    static LinearLayout row(Context c) { LinearLayout l = new LinearLayout(c); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    static LinearLayout column(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }

    /** Adds with a size in dp (or MATCH/WRAP, which are negative), a share of the row, and a gap before it. */
    static <T extends View> T add(LinearLayout to, T v, float w, float h, float weight, float gap) {
        Context c = to.getContext();
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w < 0 ? (int) w : dp(c, w), h < 0 ? (int) h : dp(c, h), weight);
        if (to.getOrientation() == LinearLayout.VERTICAL) p.topMargin = dp(c, gap); else p.setMarginStart(dp(c, gap));
        to.addView(v, p);
        return v;
    }

    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
}
