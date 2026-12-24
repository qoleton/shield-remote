package dev.qoleton.shieldremote;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Everything a person can make their own, and the TV this phone is paired with. */
final class Config implements Tv.Store {
    static final class App {
        String name, pkg;
        int color;
        App(String name, String pkg, int color) { this.name = name; this.pkg = pkg; this.color = color; }
    }

    static final int GREY = 0xFF9AA4B2;
    static final int[] COLORS = {0xFF76B900, 0xFF22C7A9, 0xFF3D8BFF, 0xFF8A6BFF, 0xFFFF5FA2, 0xFFFF4D4D, 0xFFFF9F1C, 0xFFF5D547};

    /** Offered in Settings. A new setup starts with the first six. */
    static final App[] PRESETS = {
        new App("YouTube", "com.google.android.youtube.tv", 0xFFFF3344), new App("Netflix", "com.netflix.ninja", 0xFFE50914),
        new App("Spotify", "com.spotify.tv.android", 0xFF1DB954), new App("Prime Video", "com.amazon.amazonvideo.livingroom", 0xFF1FA2FF),
        new App("Disney+", "com.disney.disneyplus", 0xFF3D6BFF), new App("Plex", "com.plexapp.android", 0xFFE5A00D),
        new App("YouTube TV", "com.google.android.youtube.tvunplugged", 0xFFFF3344), new App("Hulu", "com.hulu.livingroomplus", 0xFF1CE783),
        new App("HBO Max", "com.wbd.stream", 0xFF8A5CFF), new App("Crunchyroll", "com.crunchyroll.crunchyroid", 0xFFF47521),
        new App("Stremio", "com.stremio.one", 0xFF8A6BFF), new App("Jellyfin", "org.jellyfin.androidtv", 0xFF00A4DC),
        new App("Kodi", "org.xbmc.kodi", 0xFF17B2E7), new App("Twitch", "tv.twitch.android.app", 0xFF9146FF),
        new App("Tubi", "com.tubitv", 0xFFA55CFF), new App("VLC", "org.videolan.vlc", 0xFFFF8800),
        new App("GeForce NOW", "com.nvidia.geforcenow", 0xFF76B900), new App("Steam Link", "com.valvesoftware.steamlink", 0xFF4C8BF5),
        new App("Moonlight", "com.limelight", GREY),
    };

    private static Config one;
    static synchronized Config get(Context c) { return one != null ? one : (one = new Config(c.getApplicationContext())); }

    private final SharedPreferences p;
    final List<App> apps = new ArrayList<>();
    /** Goes up with every change, so the remote knows to redraw itself. */
    int version;

    private Config(Context c) {
        p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        String saved = p.getString("apps", null);
        try {
            if (saved != null) {
                JSONArray a = new JSONArray(saved);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    apps.add(new App(o.getString("name"), o.getString("package"), o.getInt("color")));
                }
                return;
            }
        } catch (JSONException e) { apps.clear(); }
        for (int i = 0; i < 6; i++) apps.add(copy(PRESETS[i]));
    }

    static App copy(App a) { return new App(a.name, a.pkg, a.color); }

    void saveApps() {
        JSONArray a = new JSONArray();
        try { for (App x : apps) a.put(new JSONObject().put("name", x.name).put("package", x.pkg).put("color", x.color)); }
        catch (JSONException e) { throw new IllegalStateException(e); }
        p.edit().putString("apps", a.toString()).apply();
        version++;
    }

    boolean has(String pkg) { for (App a : apps) if (a.pkg.equals(pkg)) return true; return false; }

    String name() { return p.getString("name", "TV Remote"); }
    void setName(String s) { p.edit().putString("name", s).apply(); version++; }
    int accent() { return p.getInt("accent", COLORS[0]); }
    void setAccent(int c) { p.edit().putInt("accent", c).apply(); version++; }
    /** Black or white, whichever reads better on the accent. */
    int onAccent() { int c = accent(); return Color.red(c) * 0.3 + Color.green(c) * 0.59 + Color.blue(c) * 0.11 > 125 ? 0xFF121214 : Color.WHITE; }
    boolean volumeKeys() { return p.getBoolean("volumeKeys", true); }
    boolean buzz() { return p.getBoolean("buzz", true); }
    void set(String key, boolean on) { p.edit().putBoolean(key, on).apply(); }

    /** The address as typed: a port is only there for testing. */
    String address() { return p.getString("address", ""); }
    void useTv(String address, String name) {
        SharedPreferences.Editor e = p.edit().putString("address", address).putBoolean("paired", false).remove("pin");
        if (name != null) e.putString("name", name);
        e.apply();
        version++;
    }

    @Override public String host() { return address().split(":")[0]; }
    @Override public int port() { String[] a = address().split(":"); return a.length > 1 ? Integer.parseInt(a[1]) : 6466; }
    @Override public boolean paired() { return p.getBoolean("paired", false); }
    @Override public String pin() { return p.getString("pin", null); }
    @Override public void setPairing(boolean paired, String pin) { p.edit().putBoolean("paired", paired).putString("pin", pin).apply(); }

    static boolean goodAddress(String s) { return s.matches("(\\d{1,3}\\.){3}\\d{1,3}(:\\d{2,5})?") && Integer.parseInt((s + ":6466").split(":")[1]) < 65535; }
}
