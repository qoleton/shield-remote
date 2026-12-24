package dev.qoleton.shieldremote;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Just enough protobuf to write the messages a TV's remote service expects. Fields reads them. */
final class Msg {
    private final ByteArrayOutputStream s = new ByteArrayOutputStream();

    static void varint(ByteArrayOutputStream s, long v) {
        while ((v & ~127L) != 0) { s.write((int) (v & 127) | 128); v >>>= 7; }
        s.write((int) v);
    }

    Msg num(int field, long v) { varint(s, (long) field << 3); varint(s, v); return this; }
    Msg bytes(int field, byte[] b) { varint(s, (long) field << 3 | 2); varint(s, b.length); s.write(b, 0, b.length); return this; }
    Msg str(int field, String v) { return bytes(field, v.getBytes(StandardCharsets.UTF_8)); }
    Msg sub(int field, Msg m) { return bytes(field, m.toBytes()); }
    byte[] toBytes() { return s.toByteArray(); }
}
