package dev.qoleton.shieldremote;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** A parsed message. When a field repeats, the last one counts; unknown ones are ignored. */
final class Fields {
    private final Map<Integer, Object> all = new HashMap<>();
    private final byte[] b;
    private int i;

    Fields(byte[] b) throws IOException {
        this.b = b;
        while (i < b.length) {
            long tag = read();
            int num = (int) (tag >>> 3);
            switch ((int) (tag & 7)) {
                case 0: all.put(num, read()); break;
                case 1: skip(8); break;
                case 2:
                    long n = read();
                    if (n < 0 || n > b.length - i) throw new IOException("Message cut short");
                    all.put(num, Arrays.copyOfRange(b, i, i + (int) n));
                    i += (int) n;
                    break;
                case 5: skip(4); break;
                default: throw new IOException("Unknown wire type");
            }
        }
    }

    private void skip(int n) throws IOException {
        if (n > b.length - i) throw new IOException("Message cut short");
        i += n;
    }

    private long read() throws IOException {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (i >= b.length) throw new IOException("Message cut short");
            byte x = b[i++];
            v |= (long) (x & 127) << shift;
            if (x >= 0) return v;
        }
        throw new IOException("Bad number");
    }

    private byte[] data(int num) { Object o = all.get(num); return o instanceof byte[] ? (byte[]) o : new byte[0]; }
    boolean has(int num) { return all.containsKey(num); }
    int num(int num) { Object o = all.get(num); return o instanceof Long ? (int) (long) (Long) o : 0; }
    String str(int num) { return new String(data(num), StandardCharsets.UTF_8); }
    Fields sub(int num) throws IOException { return new Fields(data(num)); }
}
