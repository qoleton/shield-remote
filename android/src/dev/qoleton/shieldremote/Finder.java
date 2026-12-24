package dev.qoleton.shieldremote;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Finds TVs: they announce themselves by name, and for networks that block that, every address nearby is tried too. */
final class Finder {
    private static final String TYPE = "_androidtvremote2._tcp.";
    /** Address to name. Only touched on the main thread. */
    final Map<String, String> found = new TreeMap<>();
    boolean looking;

    private final NsdManager nsd;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private NsdManager.DiscoveryListener listener;
    private boolean resolving;
    private int round;

    Finder(Context c, Runnable changed) { nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE); this.changed = changed; }

    void start() {
        stop();
        final int mine = ++round;
        found.clear();
        looking = true;
        changed.run();
        listener = new NsdManager.DiscoveryListener() {
            public void onDiscoveryStarted(String t) {}
            public void onDiscoveryStopped(String t) {}
            public void onStartDiscoveryFailed(String t, int e) {}
            public void onStopDiscoveryFailed(String t, int e) {}
            public void onServiceLost(NsdServiceInfo s) {}
            public void onServiceFound(final NsdServiceInfo s) { main.post(() -> { if (round == mine) { queue.add(s); resolve(); } }); }
        };
        try { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener); } catch (RuntimeException e) { listener = null; }
        new Thread(() -> scan(mine), "Finder").start();
        main.postDelayed(() -> { if (round == mine) { looking = false; changed.run(); } }, 6000);
    }

    void stop() {
        round++;
        looking = false;
        queue.clear();
        if (listener != null) try { nsd.stopServiceDiscovery(listener); } catch (RuntimeException e) { /* It never started. */ }
        listener = null;
    }

    private void add(int mine, String host, String name) {
        main.post(() -> {
            if (round != mine) return;
            if (name != null || !found.containsKey(host)) { found.put(host, name != null ? name : "Android TV"); changed.run(); }
        });
    }

    // Android resolves one at a time.
    private void resolve() {
        if (resolving || queue.isEmpty()) return;
        resolving = true;
        final int mine = round;
        nsd.resolveService(queue.poll(), new NsdManager.ResolveListener() {
            public void onResolveFailed(NsdServiceInfo s, int e) { next(); }
            public void onServiceResolved(NsdServiceInfo s) {
                if (s.getHost() instanceof Inet4Address) add(mine, s.getHost().getHostAddress(), s.getServiceName());
                next();
            }
            private void next() { main.post(() -> { resolving = false; resolve(); }); }
        });
    }

    private void scan(final int mine) {
        ExecutorService pool = Executors.newFixedThreadPool(48);
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.isPointToPoint()) continue;
                for (InterfaceAddress ia : n.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address) || !ia.getAddress().isSiteLocalAddress()) continue;
                    String own = ia.getAddress().getHostAddress(), net = own.substring(0, own.lastIndexOf('.') + 1);
                    for (int i = 1; i < 255; i++) {
                        final String host = net + i;
                        if (host.equals(own)) continue;
                        pool.execute(() -> {
                            try (Socket s = new Socket()) { s.connect(new InetSocketAddress(host, 6466), 700); add(mine, host, null); }
                            catch (java.io.IOException e) { /* Not a TV. */ }
                        });
                    }
                }
            }
        } catch (SocketException e) { /* No network. */ }
        pool.shutdown();
    }
}
