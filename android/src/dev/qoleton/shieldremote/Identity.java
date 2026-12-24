package dev.qoleton.shieldremote;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;

/** The key and certificate a TV remembers this phone by. Made once, kept in the app's private files. */
final class Identity {
    final PrivateKey key;
    final X509Certificate cert;

    private Identity(byte[] pkcs8, byte[] der) throws GeneralSecurityException {
        key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
    }

    static Identity load(File dir) throws IOException, GeneralSecurityException {
        File k = new File(dir, "identity.key"), c = new File(dir, "identity.der");
        if (k.exists() && c.exists()) {
            try { return new Identity(Files.readAllBytes(k.toPath()), Files.readAllBytes(c.toPath())); }
            catch (GeneralSecurityException e) { /* Damaged: make a new one. The TV will ask to pair again. */ }
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair pair = g.generateKeyPair();
        byte[] der = certificate(pair);
        write(k, pair.getPrivate().getEncoded());
        write(c, der);
        return new Identity(pair.getPrivate().getEncoded(), der);
    }

    private static void write(File f, byte[] b) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), b);
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    // Android has no public way to make a certificate for a plain key, so it is put together here.

    private static byte[] der(int tag, byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(), out = new ByteArrayOutputStream();
        for (byte[] p : parts) body.write(p, 0, p.length);
        int n = body.size();
        out.write(tag);
        if (n < 128) out.write(n);
        else if (n < 256) { out.write(0x81); out.write(n); }
        else { out.write(0x82); out.write(n >> 8); out.write(n); }
        out.write(body.toByteArray(), 0, n);
        return out.toByteArray();
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    private static byte[] bits(byte[] b) { return der(3, new byte[1], b); }
    private static byte[] text(int tag, String s) { return der(tag, s.getBytes(StandardCharsets.US_ASCII)); }

    private static byte[] certificate(KeyPair pair) throws GeneralSecurityException {
        byte[] sha256rsa = der(0x30, hex("06092A864886F70D01010B0500"));
        byte[] name = der(0x30, der(0x31, der(0x30, hex("0603550403"), text(0x0C, "ShieldRemote"))));
        byte[] valid = der(0x30, text(0x17, "250101000000Z"), text(0x18, "20560101000000Z"));
        byte[] ca = der(0x30, hex("0603551D13"), der(4, der(0x30, hex("0101FF"), hex("020100"))));
        byte[] alt = der(0x30, hex("0603551D11"), der(4, der(0x30, text(0x82, "ShieldRemote"))));
        byte[] body = der(0x30, der(0xA0, hex("020102")), der(2, new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray()),
                sha256rsa, name, valid, name, pair.getPublic().getEncoded(), der(0xA3, der(0x30, ca, alt)));
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(pair.getPrivate());
        s.update(body);
        return der(0x30, body, sha256rsa, bits(s.sign()));
    }
}
