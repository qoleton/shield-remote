package dev.qoleton.shieldremote;

import java.io.File;
import java.nio.file.Files;
import java.util.function.BooleanSupplier;

/** Runs the app's connection code on the PC against ../test/fake_shield.py. See test/run.sh. */
final class Check {
    static int failed;
    static void that(String what, boolean ok) { System.out.println((ok ? "ok    " : "FAIL  ") + what); if (!ok) failed++; }
    static boolean until(BooleanSupplier f, int ms) throws Exception { for (int t = 0; t < ms; t += 20) { if (f.getAsBoolean()) return true; Thread.sleep(20); } return f.getAsBoolean(); }

    static final class Mem implements Tv.Store {
        volatile boolean paired; volatile String pin;
        public String host() { return "127.0.0.1"; }
        public int port() { return 16466; }
        public boolean paired() { return paired; }
        public String pin() { return pin; }
        public void setPairing(boolean p, String f) { paired = p; pin = f; }
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        dir.mkdirs();
        Identity me = Identity.load(dir);
        if (a[1].equals("cert")) { Files.write(new File(dir, "client.der").toPath(), me.cert.getEncoded()); return; }
        me.cert.verify(me.cert.getPublicKey());
        that("keeps its identity", me.cert.equals(Identity.load(dir).cert));
        Mem mem = new Mem();
        Tv tv = new Tv(mem, me, () -> {});
        tv.start();
        that("starts unpaired", tv.state == Tv.Link.NEEDS_PAIRING);
        tv.startPairing();
        that("asks for the code", until(() -> tv.step == Tv.Step.ENTER_CODE, 6000));
        String code = new String(Files.readAllBytes(new File(dir, "code.txt").toPath()));
        tv.finishPairing((code.charAt(0) == '0' ? "1" : "0") + code.substring(1));
        that("a wrong code can be corrected", until(() -> tv.pairError != null && tv.step == Tv.Step.ENTER_CODE, 6000));
        tv.finishPairing(code.toLowerCase());
        that("pairs and connects", until(() -> tv.state == Tv.Link.READY, 6000));
        that("shows the open app", until(() -> tv.app.equals("com.spotify.tv.android"), 3000));
        that("shows the volume", until(() -> tv.volumeMax == 100 && tv.volume == 40, 3000));
        that("remembers the TV", mem.paired && mem.pin != null);
        tv.press(Tv.UP); tv.hold(Tv.OK); tv.release(Tv.OK); tv.type("hello there"); tv.open("com.stremio.one");
        Thread.sleep(300);
        tv.press(Tv.POWER);  // The fake TV hangs up on Power.
        that("notices a lost connection", until(() -> tv.state == Tv.Link.OFFLINE, 6000));
        that("comes back by itself", until(() -> tv.state == Tv.Link.READY, 9000));
        tv.stop();
        Thread.sleep(300);
        tv.start();
        that("reconnects after leaving the app", until(() -> tv.state == Tv.Link.READY, 6000));
        Thread.sleep(5000);
        that("stays connected through pings", tv.state == Tv.Link.READY);
        tv.stop();
        Mem bad = new Mem();
        bad.setPairing(true, "00");
        Tv other = new Tv(bad, me, () -> {});
        other.start();
        Thread.sleep(1500);
        that("refuses a device that isn't the paired one", other.state != Tv.Link.READY && bad.pin.equals("00"));
        other.stop();
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }
}
