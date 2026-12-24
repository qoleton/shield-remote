package dev.qoleton.shieldremote;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;

/** Talks to a TV the way Google's own remote does (Android TV Remote v2): TLS on 6466, pairing on the port after it. */
final class Tv {
    enum Link { CONNECTING, OFFLINE, NEEDS_PAIRING, READY }
    enum Step { IDLE, ASKING, ENTER_CODE, CHECKING }

    static final int HOME = 3, BACK = 4, UP = 19, DOWN = 20, LEFT = 21, RIGHT = 22, OK = 23, VOL_UP = 24, VOL_DOWN = 25, POWER = 26,
            ENTER = 66, DEL = 67, MENU = 82, PLAY_PAUSE = 85, NEXT = 87, PREV = 88, MUTE = 164;
    private static final int FEATURES = 1 | 2 | 4 | 32 | 64 | 512;  // Ping, keys, typing, power, volume, app links.

    /** What has to survive between runs. */
    interface Store {
        String host();
        int port();
        boolean paired();
        /** Fingerprint of the TV, so another device at its address is not trusted. */
        String pin();
        void setPairing(boolean paired, String pin);
    }

    private static final class Run { volatile boolean quit, nudged; volatile Socket socket; }

    private final Store store;
    private final Identity me;
    private final Runnable changed;
    private final ExecutorService pairing = Executors.newSingleThreadExecutor();
    private Run run;
    private volatile BlockingQueue<byte[]> outbox;
    private volatile int imeCounter, fieldCounter;

    volatile Link state;
    volatile Step step = Step.IDLE;
    volatile String pairError;
    volatile boolean on, muted;
    volatile String app = "";
    volatile int volume, volumeMax;

    Tv(Store store, Identity me, Runnable changed) {
        this.store = store;
        this.me = me;
        this.changed = changed;
        state = store.paired() ? Link.CONNECTING : Link.NEEDS_PAIRING;
    }

    synchronized void start() {
        if (run != null) return;
        final Run r = run = new Run();
        if (state == Link.OFFLINE) state = Link.CONNECTING;
        new Thread(() -> loop(r), "Tv").start();
    }

    synchronized void stop() {
        if (run == null) return;
        run.quit = true;
        close(run.socket);
        nudge();
        run = null;
    }

    /** The TV in the settings changed. */
    synchronized void restart() {
        boolean was = run != null;
        stop();
        state = store.paired() ? Link.CONNECTING : Link.NEEDS_PAIRING;
        step = Step.IDLE;
        pairError = null;
        app = "";
        volumeMax = 0;
        if (was) start();
        changed.run();
    }

    /** Try again now instead of waiting. */
    private synchronized void nudge() {
        Run r = run;
        if (r != null) synchronized (r) { r.nudged = true; r.notifyAll(); }
    }

    private static void pause(Run r, long ms) {
        synchronized (r) {
            try { if (!r.nudged) r.wait(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            r.nudged = false;
        }
    }

    // ---- Commands ----

    private void send(Msg m) {
        BlockingQueue<byte[]> q = outbox;
        if (q != null && state == Link.READY) q.add(m.toBytes());
    }

    private void key(int code, int how) { send(new Msg().sub(10, new Msg().num(1, code).num(2, how))); }
    void press(int code) { key(code, 3); }
    void hold(int code) { key(code, 1); }
    void release(int code) { key(code, 2); }
    void open(String pkg) { send(new Msg().sub(90, new Msg().str(1, "market://launch?id=" + pkg))); }

    /** Types into the text field that is open on the TV. */
    void type(String text) {
        if (text.isEmpty()) return;
        Msg value = new Msg().num(1, text.length()).num(2, text.length()).str(3, text);
        send(new Msg().sub(21, new Msg().num(1, imeCounter).num(2, fieldCounter).sub(3, new Msg().num(1, 1).sub(2, value))));
    }

    // ---- The connection ----

    private void loop(Run r) {
        int refused = 0;
        while (!r.quit) {
            if (!store.paired()) { set(r, Link.NEEDS_PAIRING); refused = 0; pause(r, 0); continue; }
            boolean[] heard = {false};
            try {
                session(r, heard);
                refused = heard[0] ? 0 : refused + 1;  // Hung up without a word: it doesn't know this phone.
            } catch (SSLException e) {
                refused = heard[0] ? 0 : refused + 1;
            } catch (IOException | GeneralSecurityException e) {
                if (heard[0]) refused = 0;
            }
            if (r.quit) return;
            on = false;
            app = "";
            set(r, refused >= 3 ? Link.NEEDS_PAIRING : Link.OFFLINE);
            pause(r, heard[0] ? 500 : refused >= 3 ? 30000 : 3000);
        }
    }

    private void set(Run r, Link s) {
        if (r.quit || state == s) return;
        state = s;
        changed.run();
    }

    private static void close(Socket s) { if (s != null) try { s.close(); } catch (IOException e) { /* Already gone. */ } }

    private SSLSocket connect(Run r, int port, final String pin, final X509Certificate[] server) throws IOException, GeneralSecurityException {
        KeyManager mine = new X509ExtendedKeyManager() {
            public String[] getClientAliases(String type, Principal[] issuers) { return new String[] {"me"}; }
            public String chooseClientAlias(String[] types, Principal[] issuers, Socket s) { return "me"; }
            public String chooseEngineClientAlias(String[] types, Principal[] issuers, SSLEngine e) { return "me"; }
            public String[] getServerAliases(String type, Principal[] issuers) { return null; }
            public String chooseServerAlias(String type, Principal[] issuers, Socket s) { return null; }
            public X509Certificate[] getCertificateChain(String alias) { return new X509Certificate[] {me.cert}; }
            public PrivateKey getPrivateKey(String alias) { return me.key; }
        };
        // TVs sign their own certificates, so it is checked against the one seen when pairing.
        TrustManager theirs = new X509ExtendedTrustManager() {
            private void check(X509Certificate[] chain) throws CertificateException {
                server[0] = chain[0];
                if (pin != null && !pin.equals(fingerprint(chain[0]))) throw new CertificateException("Not the TV this was paired with");
            }
            public void checkServerTrusted(X509Certificate[] c, String t) throws CertificateException { check(c); }
            public void checkServerTrusted(X509Certificate[] c, String t, Socket s) throws CertificateException { check(c); }
            public void checkServerTrusted(X509Certificate[] c, String t, SSLEngine e) throws CertificateException { check(c); }
            public void checkClientTrusted(X509Certificate[] c, String t) throws CertificateException { throw new CertificateException(); }
            public void checkClientTrusted(X509Certificate[] c, String t, Socket s) throws CertificateException { throw new CertificateException(); }
            public void checkClientTrusted(X509Certificate[] c, String t, SSLEngine e) throws CertificateException { throw new CertificateException(); }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(new KeyManager[] {mine}, new TrustManager[] {theirs}, null);
        String host = store.host();
        if (host.isEmpty()) throw new IOException("No TV");
        Socket raw = new Socket();
        if (r != null) { r.socket = raw; if (r.quit) { close(raw); throw new IOException("Stopped"); } }
        try {
            raw.setTcpNoDelay(true);
            raw.connect(new InetSocketAddress(host, port), 4000);
            raw.setSoTimeout(10000);
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket(raw, host, port, true);
            s.setEnabledProtocols(new String[] {"TLSv1.2"});
            s.startHandshake();
            return s;
        } catch (IOException | RuntimeException e) { close(raw); throw e; }
    }

    static String fingerprint(X509Certificate c) throws CertificateException {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(c.getEncoded())) b.append(String.format("%02X", x));
            return b.toString();
        } catch (GeneralSecurityException e) { throw new CertificateException(e); }
    }

    private static void write(OutputStream s, byte[] body) throws IOException {
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        Msg.varint(m, body.length);
        m.write(body, 0, body.length);
        s.write(m.toByteArray());
        s.flush();
    }

    /** The next message, or null when the other side hung up. */
    private static Fields read(InputStream s) throws IOException {
        int len = 0;
        for (int shift = 0; ; shift += 7) {
            int b = s.read();
            if (b < 0) return null;
            len |= (b & 127) << shift;
            if (b < 128) break;
            if (shift >= 21) throw new IOException("Message too long");
        }
        byte[] buf = new byte[len];
        for (int got = 0; got < len; ) {
            int n = s.read(buf, got, len - got);
            if (n < 0) return null;
            got += n;
        }
        return new Fields(buf);
    }

    private void session(Run r, boolean[] heard) throws IOException, GeneralSecurityException {
        X509Certificate[] server = new X509Certificate[1];
        final BlockingQueue<byte[]> q = new LinkedBlockingQueue<>();
        final SSLSocket s = connect(r, store.port(), store.pin(), server);
        Thread sender = new Thread(() -> {
            try { while (true) write(s.getOutputStream(), q.take()); }
            catch (InterruptedException e) { /* Done. */ }
            catch (IOException e) { close(s); }  // The reader notices and starts over.
        }, "Tv sender");
        try {
            s.setSoTimeout(20000);  // It pings every 5 seconds.
            sender.start();
            outbox = q;
            while (!r.quit) {
                Fields m = read(s.getInputStream());
                if (m == null) return;
                if (!heard[0]) {
                    heard[0] = true;
                    if (store.pin() == null) store.setPairing(true, fingerprint(server[0]));
                }
                handle(r, m, q);
            }
        } finally {
            if (outbox == q) outbox = null;
            sender.interrupt();
            close(s);
        }
    }

    private int features;

    private void handle(Run r, Fields m, BlockingQueue<byte[]> q) throws IOException {
        if (m.has(8)) q.add(new Msg().sub(9, new Msg().num(1, m.sub(8).num(1))).toBytes());
        else if (m.has(1)) {
            features = FEATURES & m.sub(1).num(1);
            q.add(new Msg().sub(1, new Msg().num(1, features).sub(2, new Msg().num(3, 1).str(4, "1").str(5, "atvremote").str(6, "1.0.0"))).toBytes());
        }
        else if (m.has(2)) q.add(new Msg().sub(2, new Msg().num(1, features)).toBytes());
        else if (m.has(40)) { on = m.sub(40).num(1) != 0; if (state == Link.READY) changed.run(); else set(r, Link.READY); }
        else if (m.has(20)) {
            Fields a = m.sub(20).sub(1);
            imeCounter = a.num(1);
            fieldCounter = m.sub(20).sub(2).num(1);
            app = a.str(12);
            changed.run();
        }
        else if (m.has(22)) { if (m.sub(22).has(2)) fieldCounter = m.sub(22).sub(2).num(1); }
        else if (m.has(21)) {
            if (imeCounter == 0) imeCounter = m.sub(21).num(1);
            if (fieldCounter == 0) fieldCounter = m.sub(21).num(2);
        }
        else if (m.has(50)) {
            Fields v = m.sub(50);
            volumeMax = v.num(6);
            volume = v.num(7);
            muted = v.num(8) != 0;
            changed.run();
        }
    }

    // ---- Pairing ----

    private SSLSocket pairSocket;
    private X509Certificate pairServer;

    private static Msg out() { return new Msg().num(1, 2).num(2, 200); }

    private Fields expect(int field) throws IOException {
        Fields m = read(pairSocket.getInputStream());
        if (m == null || m.num(2) != 200 || !m.has(field)) throw new IOException("The TV said no");
        return m;
    }

    private void step(Step s, String error) { step = s; pairError = error; changed.run(); }
    private void endPairing() { close(pairSocket); pairSocket = null; }

    /** Makes the TV show a code. */
    void startPairing() {
        if (step == Step.ASKING || step == Step.CHECKING) return;
        step(Step.ASKING, null);
        pairing.execute(() -> {
            endPairing();
            try {
                X509Certificate[] server = new X509Certificate[1];
                pairSocket = connect(null, store.port() + 1, null, server);
                pairServer = server[0];
                OutputStream o = pairSocket.getOutputStream();
                Msg hex = new Msg().num(1, 3).num(2, 6);
                write(o, out().sub(10, new Msg().str(1, "atvremote").str(2, "Phone remote")).toBytes());
                expect(11);
                write(o, out().sub(20, new Msg().sub(1, hex).num(3, 1)).toBytes());
                expect(20);
                write(o, out().sub(30, new Msg().sub(1, hex).num(2, 1)).toBytes());
                expect(31);
                step(Step.ENTER_CODE, null);
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                endPairing();
                step(Step.IDLE, "Can't reach the TV. Is it on?");
            }
        });
    }

    void finishPairing(final String code) {
        if (step != Step.ENTER_CODE) return;
        step(Step.CHECKING, null);
        pairing.execute(() -> {
            try {
                byte[] hash = secret(me.cert, pairServer, code);
                if (hash == null) { step(Step.ENTER_CODE, "That code doesn't match. Check the TV."); return; }
                write(pairSocket.getOutputStream(), out().sub(40, new Msg().bytes(1, hash)).toBytes());
                expect(41);
                endPairing();
                store.setPairing(true, null);  // The fingerprint is taken from the first real connection.
                step = Step.IDLE;
                pairError = null;
                state = Link.CONNECTING;
                changed.run();
                nudge();
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                endPairing();
                step(Step.IDLE, "The code ran out. Get a new one.");
            }
        });
    }

    private static byte[] plain(BigInteger n) {
        byte[] b = n.toByteArray();
        return b[0] == 0 ? java.util.Arrays.copyOfRange(b, 1, b.length) : b;
    }

    /** Proves the code was read off this TV. Null when it can't be right: its first two digits check the rest. */
    static byte[] secret(X509Certificate client, X509Certificate server, String code) throws GeneralSecurityException {
        if (!code.matches("[0-9A-Fa-f]{6}")) return null;
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        for (X509Certificate c : new X509Certificate[] {client, server}) {
            RSAPublicKey k = (RSAPublicKey) c.getPublicKey();
            d.update(plain(k.getModulus()));
            d.update(plain(k.getPublicExponent()));
        }
        d.update((byte) Integer.parseInt(code.substring(2, 4), 16));
        d.update((byte) Integer.parseInt(code.substring(4), 16));
        byte[] hash = d.digest();
        return (hash[0] & 255) == Integer.parseInt(code.substring(0, 2), 16) ? hash : null;
    }
}
