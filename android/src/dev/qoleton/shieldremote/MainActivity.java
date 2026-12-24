package dev.qoleton.shieldremote;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The remote, and before that, choosing a TV and typing its code. */
public final class MainActivity extends Activity {
    /** Shared with Settings, which can change the TV. */
    static Tv tv;
    static boolean choose;
    /** The app last seen open on the TV: Settings offers it after the connection is let go. */
    static String lastApp = "";

    private enum Mode { PICK, PAIR, CODE, REMOTE }

    private Config cfg;
    private Finder finder;
    private LinearLayout page, tvs;
    private Mode mode;
    private int drawn = -1;
    private TextView status, note, action;
    private View dot;
    private EditText code;
    private PadView pad;
    private TextView level;
    private ImageView mute;
    private final List<View> needTv = new ArrayList<>(), tiles = new ArrayList<>();

    private static MainActivity shown;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        cfg = Config.get(this);
        finder = new Finder(this, this::update);
        if (tv == null) {
            try {
                final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                tv = new Tv(cfg, Identity.load(getFilesDir()), () -> main.post(() -> { if (shown != null) shown.update(); }));
            } catch (java.io.IOException | java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
        }
        page = Ui.column(this);
        int m = Ui.dp(this, 20);
        page.setPadding(m, Ui.dp(this, 14), m, m);
        page.setFocusableInTouchMode(true);  // So the text box isn't picked by itself.
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.addView(page);
        setContentView(s);
    }

    @Override protected void onStart() { super.onStart(); shown = this; tv.start(); update(); }

    @Override protected void onStop() {
        super.onStop();
        if (shown == this) shown = null;
        finder.stop();
        tv.stop();
    }

    @Override public void onBackPressed() {
        if (mode == Mode.PICK && choose && !cfg.address().isEmpty()) { choose = false; update(); } else super.onBackPressed();
    }

    // ---- Keeping the screen in step ----

    private void update() {
        if (shown != this) return;
        Mode want = choose || cfg.address().isEmpty() ? Mode.PICK
                : tv.step == Tv.Step.ENTER_CODE || tv.step == Tv.Step.CHECKING ? Mode.CODE
                : tv.state == Tv.Link.NEEDS_PAIRING ? Mode.PAIR : Mode.REMOTE;
        if (want != mode || drawn != cfg.version) build(want);
        boolean ready = tv.state == Tv.Link.READY;
        if (!tv.app.isEmpty()) lastApp = tv.app;
        Config.App open = null;
        for (Config.App a : cfg.apps) if (a.pkg.equals(tv.app)) open = a;
        status.setText(mode == Mode.PICK ? (cfg.address().isEmpty() ? "No TV yet" : "Choosing a TV") : mode != Mode.REMOTE ? "Not paired"
                : ready ? (!tv.on ? "Asleep" : open != null ? open.name : "Connected") : tv.state == Tv.Link.CONNECTING ? "Connecting…" : "Offline");
        dot.setBackground(Ui.shape(this, mode == Mode.REMOTE && ready && tv.on ? cfg.accent() : Ui.SUB, 9));
        switch (mode) {
            case PICK: showTvs(); break;
            case PAIR:
                note.setText(tv.pairError != null ? tv.pairError : "Turn on the TV. It will show a code to type here. You only do this once.");
                note.setTextColor(tv.pairError != null ? Ui.BAD : Ui.SUB);
                boolean asking = tv.step == Tv.Step.ASKING;
                action.setText(asking ? "Asking the TV…" : "Show code on TV");
                action.setEnabled(!asking);
                action.setAlpha(asking ? 0.5f : 1);
                break;
            case CODE:
                boolean checking = tv.step == Tv.Step.CHECKING;
                note.setText(tv.pairError != null ? tv.pairError : checking ? "Checking…" : "It has 6 letters and numbers.");
                note.setTextColor(tv.pairError != null ? Ui.BAD : Ui.SUB);
                code.setEnabled(!checking);
                if (!checking && tv.pairError != null && code.length() == 6) { code.setText(""); code.requestFocus(); }
                break;
            case REMOTE:
                pad.setReady(ready);
                for (View v : needTv) { v.setEnabled(ready); v.setAlpha(ready ? 1 : 0.45f); }
                boolean known = ready && tv.volumeMax > 0;
                level.setText(known ? Math.round(100f * tv.volume / tv.volumeMax) + "%" : "");
                level.setVisibility(known ? View.VISIBLE : View.GONE);
                mute.setImageResource(tv.muted ? R.drawable.ic_muted : R.drawable.ic_sound);
                mute.setImageTintList(ColorStateList.valueOf(tv.muted ? Ui.BAD : Ui.INK));
                for (int i = 0; i < tiles.size(); i++) tiles.get(i).setBackground(Ui.button(this, ready && cfg.apps.get(i) == open ? Ui.CARD2 : Ui.CARD, 14));
                break;
        }
    }

    private void build(Mode want) {
        if (mode == Mode.CODE && want != Mode.CODE) keyboard(false, code);
        if (mode == Mode.PICK && want != Mode.PICK) finder.stop();
        boolean look = want == Mode.PICK && mode != Mode.PICK;
        mode = want;
        drawn = cfg.version;
        page.removeAllViews();
        needTv.clear();
        tiles.clear();

        LinearLayout top = Ui.add(page, Ui.row(this), Ui.MATCH, 56, 0, 0), names = Ui.add(top, Ui.column(this), 0, Ui.WRAP, 1, 0);
        TextView title = Ui.add(names, Ui.text(this, cfg.name(), 22, Ui.INK), Ui.MATCH, Ui.WRAP, 0, 0);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout sub = Ui.add(names, Ui.row(this), Ui.MATCH, Ui.WRAP, 0, 1);
        dot = Ui.add(sub, new View(this), 9, 9, 0, 1);
        status = Ui.add(sub, Ui.text(this, "", 13, Ui.SUB), Ui.WRAP, Ui.WRAP, 0, 7);
        Ui.add(top, Ui.icon(this, R.drawable.ic_settings, "Settings", Ui.BG), 48, 48, 0, 8).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        if (mode == Mode.REMOTE) key(Ui.add(top, Ui.icon(this, R.drawable.ic_power, "Power", Ui.BG), 48, 48, 0, 0), Tv.POWER, false);

        if (mode == Mode.REMOTE) buildRemote();
        else {
            LinearLayout card = Ui.add(page, Ui.column(this), Ui.MATCH, Ui.WRAP, 0, 18);
            card.setBackground(Ui.shape(this, Ui.CARD, 20));
            int p = Ui.dp(this, 20);
            card.setPadding(p, p, p, p);
            Ui.add(card, Ui.text(this, mode == Mode.PICK ? "Which TV is yours?" : mode == Mode.CODE ? "Type the code from the TV" : "Pair with your TV", 18, Ui.INK), Ui.MATCH, Ui.WRAP, 0, 0);
            note = Ui.add(card, Ui.text(this, "", 14, Ui.SUB), Ui.MATCH, Ui.WRAP, 0, 6);
            if (mode == Mode.PICK) {
                tvs = Ui.add(card, Ui.column(this), Ui.MATCH, Ui.WRAP, 0, 6);
                action = Ui.add(card, Ui.push(this, "Look again", Ui.CARD2, Ui.INK, v -> finder.start()), Ui.MATCH, 48, 0, 14);
                Ui.add(card, Ui.push(this, "Type its address", Ui.CARD, Ui.SUB, v -> typeAddress()), Ui.MATCH, 44, 0, 4);
            } else if (mode == Mode.PAIR) {
                action = Ui.add(card, Ui.push(this, "", cfg.accent(), cfg.onAccent(), v -> tv.startPairing()), Ui.MATCH, 52, 0, 18);
                Ui.add(card, Ui.push(this, "Use another TV", Ui.CARD, Ui.SUB, v -> { choose = true; update(); }), Ui.MATCH, 44, 0, 4);
            } else {
                code = Ui.add(card, Ui.field(this, ""), Ui.MATCH, 60, 0, 16);
                code.setBackground(Ui.shape(this, Ui.CARD2, 14));
                code.setTypeface(Typeface.MONOSPACE);
                code.setTextSize(26);
                code.setLetterSpacing(0.3f);
                code.setGravity(android.view.Gravity.CENTER);
                code.setContentDescription("Code from the TV");
                code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                code.setFilters(new InputFilter[] {new InputFilter.LengthFilter(6), new InputFilter.AllCaps()});
                code.addTextChangedListener(new TextWatcher() {
                    public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                    public void onTextChanged(CharSequence s, int a, int b, int c) {}
                    public void afterTextChanged(Editable s) { if (s.length() == 6) tv.finishPairing(s.toString()); }
                });
                code.requestFocus();
                code.postDelayed(() -> { if (mode == Mode.CODE) keyboard(true, code); }, 200);
            }
        }
        if (look) page.post(() -> { if (mode == Mode.PICK) finder.start(); });
    }

    private void buildRemote() {
        float wide = getResources().getConfiguration().screenWidthDp, tall = getResources().getConfiguration().screenHeightDp;
        float size = Math.max(200, Math.min(Math.min(wide - 72, 340), tall - 555));
        LinearLayout mid = Ui.add(page, Ui.row(this), Ui.MATCH, Ui.WRAP, 0, 10);
        mid.setGravity(android.view.Gravity.CENTER);
        pad = Ui.add(mid, new PadView(this, tv, cfg), size, size, 0, 0);

        keys(18, new int[] {R.drawable.ic_back, R.drawable.ic_home, R.drawable.ic_menu}, new String[] {"Back", "Home", "Menu"}, new int[] {Tv.BACK, Tv.HOME, Tv.MENU});
        keys(10, new int[] {R.drawable.ic_prev, R.drawable.ic_play, R.drawable.ic_next}, new String[] {"Previous", "Play or pause", "Next"}, new int[] {Tv.PREV, Tv.PLAY_PAUSE, Tv.NEXT});

        LinearLayout vol = Ui.add(page, Ui.row(this), Ui.MATCH, 54, 0, 10);
        vol.setBackground(Ui.shape(this, Ui.CARD, 14));
        key(Ui.add(vol, Ui.icon(this, R.drawable.ic_minus, "Quieter", 0), 0, Ui.MATCH, 1, 0), Tv.VOL_DOWN, true);
        LinearLayout m = Ui.add(vol, Ui.row(this), 0, Ui.MATCH, 1.2f, 0);
        m.setGravity(android.view.Gravity.CENTER);
        m.setBackground(Ui.button(this, 0, 14));
        m.setContentDescription("Mute");
        key(m, Tv.MUTE, false);
        mute = Ui.add(m, new ImageView(this), 24, 24, 0, 0);
        level = Ui.add(m, Ui.text(this, "", 15, Ui.INK), Ui.WRAP, Ui.WRAP, 0, 8);
        key(Ui.add(vol, Ui.icon(this, R.drawable.ic_plus, "Louder", 0), 0, Ui.MATCH, 1, 0), Tv.VOL_UP, true);

        final EditText type = Ui.add(page, Ui.field(this, "Type on the TV"), Ui.MATCH, 52, 0, 10);
        type.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        type.setOnEditorActionListener((v, id, e) -> {
            if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true;
            if (tv.state != Tv.Link.READY) return true;
            if (type.length() > 0) { tv.type(type.getText().toString()); type.setText(""); } else tv.press(Tv.ENTER);
            return true;
        });
        // Deleting in an empty box deletes on the TV.
        type.setOnKeyListener((v, k, e) -> { if (k == KeyEvent.KEYCODE_DEL && e.getAction() == KeyEvent.ACTION_DOWN && type.length() == 0) tv.press(Tv.DEL); return false; });

        LinearLayout line = null;
        for (int i = 0; i < cfg.apps.size(); i++) {
            final Config.App a = cfg.apps.get(i);
            if (i % 2 == 0) line = Ui.add(page, Ui.row(this), Ui.MATCH, 50, 0, 10);
            LinearLayout tile = Ui.add(line, Ui.row(this), 0, Ui.MATCH, 1, i % 2 == 0 ? 0 : 10);
            tile.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 10), 0);
            View d = Ui.add(tile, new View(this), 11, 11, 0, 0);
            d.setBackground(Ui.shape(this, a.color, 11));
            TextView t = Ui.add(tile, Ui.text(this, a.name, 15, Ui.INK), 0, Ui.WRAP, 1, 12);
            t.setSingleLine();
            t.setEllipsize(TextUtils.TruncateAt.END);
            tile.setOnClickListener(v -> { buzz(v); tv.open(a.pkg); });
            tiles.add(tile);
            needTv.add(tile);
            if (i == cfg.apps.size() - 1 && i % 2 == 0) Ui.add(line, new View(this), 0, 1, 1, 10);
        }
    }

    private void keys(float gap, int[] icons, String[] says, int[] codes) {
        LinearLayout r = Ui.add(page, Ui.row(this), Ui.MATCH, 54, 0, gap);
        for (int i = 0; i < icons.length; i++) key(Ui.add(r, Ui.icon(this, icons[i], says[i], Ui.CARD), 0, Ui.MATCH, 1, i == 0 ? 0 : 10), codes[i], false);
    }

    private void buzz(View v) { if (cfg.buzz()) v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); }

    private void key(final View v, final int code, boolean repeats) {
        needTv.add(v);
        v.setHapticFeedbackEnabled(true);
        v.setOnClickListener(x -> { buzz(v); tv.press(code); });
        if (!repeats) return;
        final Runnable again = new Runnable() { public void run() { if (v.isPressed()) { tv.press(code); v.postDelayed(this, 110); } } };
        v.setOnLongClickListener(x -> { again.run(); return true; });
        v.setOnTouchListener((x, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) v.removeCallbacks(again); return false; });
    }

    /** The phone's own volume buttons turn the TV up and down while the remote is open. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if ((k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) && mode == Mode.REMOTE && tv.state == Tv.Link.READY && cfg.volumeKeys()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() % 2 == 0) tv.press(k == KeyEvent.KEYCODE_VOLUME_UP ? Tv.VOL_UP : Tv.VOL_DOWN);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void keyboard(boolean show, View v) {
        InputMethodManager m = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (show) m.showSoftInput(v, 0); else if (v != null) m.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    // ---- Choosing a TV ----

    private void showTvs() {
        note.setText(!finder.found.isEmpty() ? "Pick one to pair with." : finder.looking ? "Looking on your network…" : "None found. Is it on, and on this Wi-Fi?");
        note.setTextColor(Ui.SUB);
        action.setVisibility(finder.looking ? View.GONE : View.VISIBLE);
        tvs.removeAllViews();
        for (final Map.Entry<String, String> t : finder.found.entrySet()) {
            LinearLayout r = Ui.add(tvs, Ui.row(this), Ui.MATCH, 56, 0, 10);
            r.setBackground(Ui.button(this, Ui.CARD2, 14));
            r.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            TextView n = Ui.add(r, Ui.text(this, t.getValue(), 16, Ui.INK), 0, Ui.WRAP, 1, 0);
            n.setSingleLine();
            n.setEllipsize(TextUtils.TruncateAt.END);
            Ui.add(r, Ui.text(this, t.getKey(), 13, Ui.SUB), Ui.WRAP, Ui.WRAP, 0, 10);
            r.setOnClickListener(v -> use(t.getKey(), t.getValue()));
        }
    }

    private void use(String address, String name) {
        choose = false;
        if (address.equals(cfg.address()) && cfg.paired()) { update(); return; }
        cfg.useTv(address, name);
        tv.restart();
        tv.startPairing();
    }

    private void typeAddress() {
        SettingsActivity.ask(this, "TV address", cfg.address(), "192.168.1.20", s -> {
            if (Config.goodAddress(s)) use(s, null);
            else Toast.makeText(this, "It should look like 192.168.1.20. The TV shows it in its network settings.", Toast.LENGTH_LONG).show();
        });
    }
}
