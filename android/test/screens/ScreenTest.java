package dev.qoleton.shieldremote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

/** Goes through the whole app on the PC, against ../../test/fake_shield.py, and takes pictures. See test/screens.sh. */
@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34, qualifiers = "w411dp-h850dp-notnight-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ScreenTest {
    private final File data = new File(System.getProperty("data"));

    private static void settle() { shadowOf(Looper.getMainLooper()).idle(); }
    private static void until(String what, BooleanSupplier f) throws Exception {
        for (int i = 0; i < 400; i++) { settle(); if (f.getAsBoolean()) return; Thread.sleep(20); }
        throw new AssertionError("never happened: " + what);
    }

    private void shot(View v, String name) throws Exception {
        settle();
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Ui.BG);
        v.draw(c);
        try (FileOutputStream o = new FileOutputStream(new File(data, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }
    private void shot(Activity a, String name) throws Exception { shot(a.getWindow().getDecorView(), name); }

    /** The view showing or described by this text. */
    private static View find(View v, String s) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (s.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription()) || v instanceof TextView && s.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { View f = find(((ViewGroup) v).getChildAt(i), s); if (f != null) return f; }
        return null;
    }
    private static boolean shows(Activity a, String s) { return find(a.getWindow().getDecorView(), s) != null; }
    private static void click(Activity a, String s) {
        View v = find(a.getWindow().getDecorView(), s);
        assertTrue("on screen: " + s, v != null);
        while (!v.isClickable()) v = (View) v.getParent();
        assertTrue("enabled: " + s, v.isEnabled());
        v.performClick();
        settle();
    }
    private static EditText box(View v) {
        if (v instanceof EditText) return (EditText) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { EditText e = box(((ViewGroup) v).getChildAt(i)); if (e != null) return e; }
        return null;
    }
    private static void touch(View v, float x, float y, long hold) {
        long t = SystemClock.uptimeMillis();
        v.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, v.getWidth() * x, v.getHeight() * y, 0));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(hold));
        v.dispatchTouchEvent(MotionEvent.obtain(t, t + hold, MotionEvent.ACTION_UP, v.getWidth() * x, v.getHeight() * y, 0));
        settle();
    }
    private List<String> received() throws Exception {
        Thread.sleep(400);
        return Files.readAllLines(new File(data, "tv.log").toPath()).stream().filter(l -> l.startsWith("remote_")).map(l -> l.replaceAll("remote_key_inject \\{ key_code: KEYCODE_(\\w+) direction: (\\w+) }", "$1 $2")).collect(Collectors.toList());
    }

    @Test public void everything() throws Exception {
        File files = RuntimeEnvironment.getApplication().getFilesDir();
        for (String n : new String[] {"identity.key", "identity.der"}) Files.copy(new File(data, n).toPath(), new File(files, n).toPath());
        ActivityController<MainActivity> main = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = main.get();
        settle();
        assertTrue(shows(a, "Which TV is yours?"));
        shot(a, "1-looking");

        click(a, "Type its address");
        AlertDialog d = (AlertDialog) ShadowDialog.getLatestDialog();
        box(d.getWindow().getDecorView()).setText("127.0.0.1:16466");
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        until("code screen", () -> shows(a, "Type the code from the TV"));
        shot(a, "2-code");
        String code = new String(Files.readAllBytes(new File(data, "code.txt").toPath()));
        box(a.getWindow().getDecorView()).setText((code.charAt(0) == '0' ? "1" : "0") + code.substring(1));
        until("wrong code message", () -> shows(a, "That code doesn't match. Check the TV."));
        assertEquals("", box(a.getWindow().getDecorView()).getText().toString());
        box(a.getWindow().getDecorView()).setText(code);
        until("remote", () -> shows(a, "40%") && shows(a, "Spotify"));
        shot(a, "3-remote");

        View pad = find(a.getWindow().getDecorView(), "Arrows and OK");
        touch(pad, 0.5f, 0.1f, 50);
        touch(pad, 0.5f, 0.5f, 50);
        touch(pad, 0.5f, 0.5f, 700);
        touch(pad, 0.95f, 0.5f, 560);  // Held: once, then again after 400 ms and every 110 ms.
        for (String b : new String[] {"Back", "Home", "Menu", "Previous", "Play or pause", "Next", "Quieter", "Mute", "Louder", "Netflix"}) click(a, b);
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP));
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP));
        EditText type = box(a.getWindow().getDecorView());
        type.setText("one piece");
        type.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        assertEquals(0, type.length());
        List<String> got = received();
        assertEquals(java.util.Arrays.asList("DPAD_UP SHORT", "DPAD_CENTER SHORT", "DPAD_CENTER START_LONG", "DPAD_CENTER END_LONG", "DPAD_RIGHT SHORT", "DPAD_RIGHT SHORT", "DPAD_RIGHT SHORT",
                "BACK SHORT", "HOME SHORT", "MENU SHORT", "MEDIA_PREVIOUS SHORT", "MEDIA_PLAY_PAUSE SHORT", "MEDIA_NEXT SHORT", "VOLUME_DOWN SHORT", "VOLUME_MUTE SHORT", "VOLUME_UP SHORT"), got.subList(0, 16));
        assertTrue(got.get(16).contains("market://launch?id=com.netflix.ninja"));
        assertEquals("VOLUME_UP SHORT", got.get(17));
        assertTrue(got.get(18).contains("one piece"));

        // Settings, the way they are reached: the remote goes to the back.
        main.pause().stop();
        ActivityController<SettingsActivity> sets = Robolectric.buildActivity(SettingsActivity.class).setup();
        SettingsActivity s = sets.get();
        click(s, "Color #FF5FA2");
        click(s, "Move Netflix up");
        click(s, "Plex");
        d = (AlertDialog) ShadowDialog.getLatestDialog();
        shot(d.getWindow().getDecorView(), "5-edit");
        d.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        settle();
        assertFalse(shows(s, "Plex"));
        click(s, "Add an app");
        d = (AlertDialog) ShadowDialog.getLatestDialog();
        android.widget.ListView offer = d.getListView();
        int at = 0;
        while (!offer.getAdapter().getItem(at).equals("Stremio")) at++;
        offer.performItemClick(null, at, at);
        settle();
        click(s, "Name");
        d = (AlertDialog) ShadowDialog.getLatestDialog();
        box(d.getWindow().getDecorView()).setText("Living room");
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shot(s, "4-settings");
        View page = ((ViewGroup) s.findViewById(android.R.id.content)).getChildAt(0);
        page.scrollBy(0, 5000);
        shot(s, "6-settings-end");
        sets.pause().stop().destroy();
        main.restart().start().resume();
        until("comes back connected", () -> shows(a, "40%"));
        assertTrue(shows(a, "Living room") && shows(a, "Stremio") && !shows(a, "Plex"));
        assertEquals("Netflix", Config.get(a).apps.get(0).name);
        shot(a, "7-mine");

        click(a, "Power");  // The fake TV hangs up.
        until("offline", () -> shows(a, "Offline"));
        shot(a, "8-offline");
        until("reconnects", () -> shows(a, "40%"));
        main.pause().stop().destroy();
    }

    /** A small old phone: everything still has to be reachable. */
    @org.robolectric.annotation.Config(sdk = 34, qualifiers = "w320dp-h533dp-hdpi")
    @Test public void smallPhone() throws Exception {
        MainActivity.tv = null;
        Config c = Config.get(RuntimeEnvironment.getApplication());
        c.useTv("127.0.0.1:1", "A television with a very long name");
        c.setPairing(true, null);
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        shot(a, "9-small");
        assertTrue(find(a.getWindow().getDecorView(), "Arrows and OK").getWidth() > 0);
    }
}
