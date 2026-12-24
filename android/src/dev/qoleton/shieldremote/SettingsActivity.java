package dev.qoleton.shieldremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** Name, color, buttons and TV. Everything is saved as it is changed. */
public final class SettingsActivity extends Activity {
    interface Got { void text(String s); }

    private Config cfg;
    private LinearLayout page;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        cfg = Config.get(this);
        page = Ui.column(this);
        int m = Ui.dp(this, 20);
        page.setPadding(m, Ui.dp(this, 14), m, m);
        ScrollView s = new ScrollView(this);
        s.addView(page);
        setContentView(s);
        if (MainActivity.tv == null) { finish(); return; }  // Android closed the app in between. Start from the remote.
        build();
    }

    static void ask(Context c, String title, String now, String hint, Got got) {
        EditText e = Ui.field(c, hint);
        e.setText(now);
        e.setSelection(e.length());
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        dialog(c, title, e, () -> got.text(e.getText().toString().trim()));
    }

    private static void dialog(Context c, String title, View inside, Runnable ok) {
        FrameLayout f = new FrameLayout(c);
        int m = Ui.dp(c, 20);
        f.setPadding(m, Ui.dp(c, 12), m, 0);
        f.addView(inside, new FrameLayout.LayoutParams(Ui.MATCH, inside instanceof EditText ? Ui.dp(c, 52) : Ui.WRAP));
        new AlertDialog.Builder(c).setTitle(title).setView(f).setPositiveButton("Save", (d, w) -> ok.run()).setNegativeButton("Cancel", null).show();
    }

    private void head(String s) { Ui.add(page, Ui.text(this, s, 14, Ui.SUB), Ui.MATCH, Ui.WRAP, 0, 26); }

    private LinearLayout line(String name, String value, Runnable act) {
        LinearLayout r = Ui.add(page, Ui.row(this), Ui.MATCH, 56, 0, 8);
        r.setBackground(act == null ? Ui.shape(this, Ui.CARD, 14) : Ui.button(this, Ui.CARD, 14));
        r.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        TextView n = Ui.add(r, Ui.text(this, name, 16, Ui.INK), 0, Ui.WRAP, 1, 0);
        n.setSingleLine();
        n.setEllipsize(TextUtils.TruncateAt.END);
        if (value != null) {
            TextView v = Ui.add(r, Ui.text(this, value, 15, Ui.SUB), Ui.WRAP, Ui.WRAP, 0, 12);
            v.setSingleLine();
            v.setMaxWidth(Ui.dp(this, 190));
            v.setEllipsize(TextUtils.TruncateAt.END);
        }
        if (act != null) r.setOnClickListener(v -> act.run());
        return r;
    }

    private void toggle(String name, final String key, boolean on) {
        LinearLayout r = line(name, null, null);
        Switch s = Ui.add(r, new Switch(this), Ui.WRAP, Ui.WRAP, 0, 12);
        s.setContentDescription(name);
        s.setChecked(on);
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[] {cfg.accent(), Ui.SUB}));
        s.setTrackTintList(new ColorStateList(st, new int[] {cfg.accent(), Ui.SUB}));
        s.setOnCheckedChangeListener((v, now) -> cfg.set(key, now));
        r.setOnClickListener(v -> s.toggle());
    }

    /** A row of colors. The picked one has a ring. */
    private LinearLayout colors(final int now, final java.util.function.IntConsumer got) {
        LinearLayout r = Ui.row(this);
        List<Integer> all = new ArrayList<>();
        for (int c : Config.COLORS) all.add(c);
        if (!all.contains(now)) all.add(0, now);
        for (final int c : all) {
            GradientDrawable d = Ui.shape(this, c, 30);
            if (c == now) d.setStroke(Ui.dp(this, 3), Ui.INK);
            FrameLayout cell = Ui.add(r, new FrameLayout(this), 0, 48, 1, 0);
            View v = new View(this);
            v.setBackground(d);
            cell.addView(v, new FrameLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28), android.view.Gravity.CENTER));
            cell.setContentDescription(String.format("Color #%06X", c & 0xFFFFFF) + (c == now ? ", picked" : ""));
            cell.setOnClickListener(x -> got.accept(c));
        }
        return r;
    }

    private void build() {
        page.removeAllViews();
        LinearLayout top = Ui.add(page, Ui.row(this), Ui.MATCH, 56, 0, 0);
        Ui.add(top, Ui.icon(this, R.drawable.ic_back, "Back", Ui.BG), 48, 48, 0, -10).setOnClickListener(v -> finish());
        Ui.add(top, Ui.text(this, "Settings", 22, Ui.INK), 0, Ui.WRAP, 1, 8);

        line("Name", cfg.name(), () -> ask(this, "Name", cfg.name(), "Living room", s -> { if (!s.isEmpty()) { cfg.setName(s.length() > 40 ? s.substring(0, 40) : s); build(); } }));
        LinearLayout pick = Ui.add(page, colors(cfg.accent(), c -> { cfg.setAccent(c); build(); }), Ui.MATCH, 56, 0, 8);
        pick.setBackground(Ui.shape(this, Ui.CARD, 14));
        pick.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        toggle("Phone volume buttons control the TV", "volumeKeys", cfg.volumeKeys());
        toggle("Vibrate on press", "buzz", cfg.buzz());

        head("App buttons");
        for (int i = 0; i < cfg.apps.size(); i++) {
            final int at = i;
            final Config.App a = cfg.apps.get(i);
            LinearLayout r = line(a.name, null, () -> edit(a, false));
            View d = new View(this);
            d.setBackground(Ui.shape(this, a.color, 11));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(this, 11), Ui.dp(this, 11));
            p.setMarginEnd(Ui.dp(this, 12));
            r.addView(d, 0, p);
            r.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 4), 0);
            arrow(r, R.drawable.ic_up, "Move " + a.name + " up", at > 0, () -> move(at, at - 1));
            arrow(r, R.drawable.ic_down, "Move " + a.name + " down", at < cfg.apps.size() - 1, () -> move(at, at + 1));
        }
        Ui.add(page, Ui.push(this, "Add an app", cfg.accent(), cfg.onAccent(), v -> addApp()), Ui.MATCH, 52, 0, 10);

        head("TV");
        line("Address", cfg.address().isEmpty() ? "None" : cfg.address(), null);
        line("Switch TV", null, () -> { MainActivity.choose = true; finish(); });
        if (!cfg.address().isEmpty()) line("Pair again", null, () -> { MainActivity.choose = false; cfg.useTv(cfg.address(), null); MainActivity.tv.restart(); MainActivity.tv.startPairing(); finish(); });
    }

    private void arrow(LinearLayout r, int icon, String says, boolean can, Runnable act) {
        ImageView v = Ui.add(r, Ui.icon(this, icon, says, 0), 44, 48, 0, 0);
        v.setEnabled(can);
        v.setAlpha(can ? 0.8f : 0.2f);
        v.setOnClickListener(x -> act.run());
    }

    private void move(int from, int to) { cfg.apps.add(to, cfg.apps.remove(from)); cfg.saveApps(); build(); }

    private void addApp() {
        final List<Config.App> offer = new ArrayList<>();
        List<String> names = new ArrayList<>();
        String open = MainActivity.lastApp;
        if (!open.isEmpty() && !cfg.has(open)) {
            Config.App known = null;
            for (Config.App p : Config.PRESETS) if (p.pkg.equals(open)) known = p;
            offer.add(known != null ? known : new Config.App("", open, Config.GREY));
            names.add("Open on the TV now: " + (known != null ? known.name : open));
        }
        for (Config.App p : Config.PRESETS) if (!cfg.has(p.pkg) && !p.pkg.equals(open)) { offer.add(p); names.add(p.name); }
        offer.add(new Config.App("", "", Config.GREY));
        names.add("Another app…");
        new AlertDialog.Builder(this).setTitle("Add an app").setItems(names.toArray(new String[0]), (d, i) -> {
            Config.App a = Config.copy(offer.get(i));
            if (a.name.isEmpty()) edit(a, true);
            else { cfg.apps.add(a); cfg.saveApps(); build(); }
        }).show();
    }

    private void edit(final Config.App a, final boolean fresh) {
        LinearLayout l = Ui.column(this);
        final EditText name = Ui.add(l, Ui.field(this, "Name"), Ui.MATCH, 52, 0, 0), pkg = Ui.add(l, Ui.field(this, "Package, like com.netflix.ninja"), Ui.MATCH, 52, 0, 10);
        name.setText(a.name);
        pkg.setText(a.pkg);
        pkg.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final int[] color = {a.color};
        final FrameLayout spot = Ui.add(l, new FrameLayout(this), Ui.MATCH, 48, 0, 6);
        java.util.function.IntConsumer[] pick = new java.util.function.IntConsumer[1];
        pick[0] = c -> { color[0] = c; spot.removeAllViews(); spot.addView(colors(c, pick[0])); };
        pick[0].accept(a.color);
        FrameLayout f = new FrameLayout(this);
        int m = Ui.dp(this, 20);
        f.setPadding(m, Ui.dp(this, 12), m, 0);
        f.addView(l);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(fresh ? "Add an app" : "App button").setView(f).setPositiveButton("Save", null).setNegativeButton("Cancel", null);
        if (!fresh) b.setNeutralButton("Remove", (d, w) -> { cfg.apps.remove(a); cfg.saveApps(); build(); });
        final AlertDialog d = b.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim(), p = pkg.getText().toString().trim();
            if (n.isEmpty() || !p.matches("\\w+(\\.\\w+)+")) { Toast.makeText(this, "It needs a name, and the package from the app's Play Store link, after id=", Toast.LENGTH_LONG).show(); return; }
            a.name = n;
            a.pkg = p;
            a.color = color[0];
            if (fresh) cfg.apps.add(a);
            cfg.saveApps();
            d.dismiss();
            build();
        });
    }
}
