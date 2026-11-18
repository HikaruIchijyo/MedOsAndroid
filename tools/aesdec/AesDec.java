import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Build-time AES sidecar for the MedOS data converter.
 *
 * The UpToDate/AMBOSS payload layer is AES-128-CBC with PBKDF2-HMAC-SHA1 (19
 * iterations, 128-bit key), a fixed IV, and a gzip body. The JDK has all of it
 * and AES-NI, so the Python converter drives this process over stdin/stdout
 * instead of re-implementing AES in Python.
 *
 * Protocol (big-endian), repeated until EOF:
 *   in : int32 idLen | id bytes (UTF-8) | int32 dataLen | data bytes
 *   out: int32 status (0 ok, 1 error) | int32 outLen | payload bytes
 *
 * The salt is the row id string padded with spaces to at least 8 characters,
 * exactly as the Android client does. Payloads are gzip-decompressed; when the
 * plaintext is not gzip (some rows are stored raw) it is returned unchanged.
 *
 * Usage: java AesDec <password> [--raw]
 */
public final class AesDec {
    private static final byte[] IV = {
        17, 115, 105, 102, 103, 104, 111, 107,
        108, 122, 120, 119, 118, 98, 110, 109,
    };
    private static final int ITERATIONS = 19;
    private static final int KEY_BITS = 128;

    private static byte[] deriveKey(char[] password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] decrypt(byte[] key, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(IV));
        return c.doFinal(data);
    }

    private static boolean looksGzip(byte[] b) {
        return b.length >= 2 && (b[0] & 0xff) == 0x1f && (b[1] & 0xff) == 0x8b;
    }

    private static byte[] gunzip(byte[] b) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(b))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, b.length * 4));
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static byte[] saltFor(String id) {
        StringBuilder s = new StringBuilder(id);
        while (s.length() < 8) s.append(' ');
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("usage: java AesDec <password> [--raw]");
            System.exit(2);
        }
        char[] password = args[0].toCharArray();
        boolean raw = args.length > 1 && args[1].equals("--raw");

        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in, 1 << 20));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(System.out, 1 << 20));

        while (true) {
            String id;
            byte[] data;
            try {
                int idLen = in.readInt();
                byte[] idBytes = new byte[idLen];
                in.readFully(idBytes);
                id = new String(idBytes, StandardCharsets.UTF_8);
                int dataLen = in.readInt();
                data = new byte[dataLen];
                in.readFully(data);
            } catch (EOFException eof) {
                break;
            }

            try {
                byte[] key = deriveKey(password, saltFor(id));
                byte[] plain = decrypt(key, data);
                if (!raw && looksGzip(plain)) plain = gunzip(plain);
                out.writeInt(0);
                out.writeInt(plain.length);
                out.write(plain);
            } catch (Exception e) {
                byte[] msg = String.valueOf(e).getBytes(StandardCharsets.UTF_8);
                out.writeInt(1);
                out.writeInt(msg.length);
                out.write(msg);
            }
            out.flush();
        }
        out.flush();
    }
}
