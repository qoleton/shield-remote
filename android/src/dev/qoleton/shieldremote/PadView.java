package dev.qoleton.shieldremote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** The ring and OK. Arrows repeat while held; a long OK is a real hold, for the menus that need it. */
final class PadView extends View {
    private static final int[] KEYS = {Tv.RIGHT, Tv.DOWN, Tv.LEFT, Tv.UP};
    private final Tv tv;
    private final Config cfg;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int down;
    private boolean held, ready;

    PadView(Context c, Tv tv, Config cfg) {
        super(c);
        this.tv = tv;
        this.cfg = cfg;
        setContentDescription("Arrows and OK");
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeWidth(Ui.dp(c, 2));
        fill.setTextAlign(Paint.Align.CENTER);
        fill.setTextSize(Ui.dp(c, 18));
    }

    void setReady(boolean r) { if (ready != r) { ready = r; invalidate(); } }

    private final Runnable repeat = new Runnable() {
        public void run() { tv.press(down); postDelayed(this, 110); }
    }, hold = new Runnable() {
        public void run() { held = true; tv.hold(Tv.OK); buzz(HapticFeedbackConstants.LONG_PRESS); }
    };

    private void buzz(int how) { if (cfg.buzz()) performHapticFeedback(how); }

    @Override protected void onDraw(Canvas g) {
        float r = Math.min(getWidth(), getHeight()) / 2f, x = getWidth() / 2f, y = getHeight() / 2f;
        fill.setColor(Ui.CARD);
        g.drawCircle(x, y, r, fill);
        for (int i = 0; i < 4; i++) {
            if (down == KEYS[i]) { fill.setColor(Ui.LIT); g.drawArc(x - r, y - r, x + r, y + r, i * 90 - 45, 90, true, fill); }
            line.setColor(ready ? Ui.INK : 0xFF696974);
            float a = r * 0.05f;
            g.save();
            g.rotate(i * 90, x, y);
            g.translate(x + r * 0.72f, y);
            g.drawLines(new float[] {-a, -2 * a, a, 0, a, 0, -a, 2 * a}, line);
            g.restore();
        }
        fill.setColor(Ui.BG);
        g.drawCircle(x, y, r * 0.45f, fill);
        fill.setColor(down == Tv.OK ? cfg.accent() : Ui.CARD2);
        g.drawCircle(x, y, r * 0.4f, fill);
        fill.setColor(down == Tv.OK ? cfg.onAccent() : ready ? Ui.INK : 0xFF696974);
        g.drawText("OK", x, y - (fill.ascent() + fill.descent()) / 2, fill);
    }

    private int at(float px, float py) {
        float x = px - getWidth() / 2f, y = py - getHeight() / 2f, r = Math.min(getWidth(), getHeight()) / 2f;
        double d = Math.hypot(x, y);
        if (d > r) return 0;
        if (d < r * 0.42f) return Tv.OK;
        return Math.abs(x) > Math.abs(y) ? (x > 0 ? Tv.RIGHT : Tv.LEFT) : (y > 0 ? Tv.DOWN : Tv.UP);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = at(e.getX(), e.getY());
                if (down == 0) return false;
                getParent().requestDisallowInterceptTouchEvent(true);
                buzz(HapticFeedbackConstants.VIRTUAL_KEY);
                held = false;
                if (down == Tv.OK) postDelayed(hold, 450);
                else { tv.press(down); postDelayed(repeat, 400); }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP: letGo(true); return true;
            case MotionEvent.ACTION_CANCEL: letGo(false); return true;
        }
        return true;
    }

    private void letGo(boolean press) {
        removeCallbacks(repeat);
        removeCallbacks(hold);
        if (down == Tv.OK) { if (held) tv.release(Tv.OK); else if (press) tv.press(Tv.OK); }
        down = 0;
        held = false;
        invalidate();
    }

    @Override protected void onDetachedFromWindow() { letGo(false); super.onDetachedFromWindow(); }
}
