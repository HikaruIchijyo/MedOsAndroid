import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Build-time ZipCrypto extractor for the MedOS data archive.
 *
 * The archive encrypts every entry with traditional PKZIP encryption. We hold
 * the archive-wide internal keys (recovered once with a known-plaintext attack),
 * so a single fast pass can decrypt the entries we need without the password.
 *
 * Usage:
 *   java ZipDec <archive.zip> <k0hex> <k1hex> <k2hex> <outDir> <listFile>
 *
 * Each line of listFile is tab-separated:
 *   offset  method  compressedSize  uncompressedSize  crc32hex  name
 * (offset = local header offset, method 0 = stored, 8 = deflate).
 *
 * Writes <outDir>/<name>, creating directories, and prints one line per entry:
 *   OK <name> <bytes>
 * or
 *   FAIL <name> <reason>
 */
public final class ZipDec {
    private static final int[] CRC = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int k = 0; k < 8; k++) c = ((c & 1) != 0) ? (c >>> 1) ^ 0xEDB88320 : c >>> 1;
            CRC[i] = c;
        }
    }

    private int k0, k1, k2;

    private void reset(int a, int b, int c) { k0 = a; k1 = b; k2 = c; }

    /** Decrypt one ciphertext byte and advance the key state. */
    private int next(int cipher) {
        int t = (k2 | 2) & 0xffff;
        int plain = cipher ^ (((t * (t ^ 1)) >>> 8) & 0xff);
        k0 = CRC[(k0 ^ plain) & 0xff] ^ (k0 >>> 8);
        k1 = (k1 + (k0 & 0xff)) * 134775813 + 1;
        k2 = CRC[(k2 ^ (k1 >>> 24)) & 0xff] ^ (k2 >>> 8);
        return plain & 0xff;
    }

    private byte[] decrypt(byte[] buf, int len) {
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) out[i] = (byte) next(buf[i] & 0xff);
        return out;
    }

    private static int u16(byte[] b, int o) { return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8); }
    private static long u32(byte[] b, int o) {
        return ((long) (b[o] & 0xff)) | ((long) (b[o + 1] & 0xff) << 8)
            | ((long) (b[o + 2] & 0xff) << 16) | ((long) (b[o + 3] & 0xff) << 24);
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 6) {
            System.err.println("usage: java ZipDec <archive> <k0hex> <k1hex> <k2hex> <outDir> <listFile>");
            System.exit(2);
        }
        Path archive = Paths.get(args[0]);
        int k0 = (int) Long.parseLong(args[1], 16);
        int k1 = (int) Long.parseLong(args[2], 16);
        int k2 = (int) Long.parseLong(args[3], 16);
        Path outDir = Paths.get(args[4]);
        Path list = Paths.get(args[5]);

        ZipDec z = new ZipDec();
        byte[] readBuf = new byte[1 << 20];
        byte[] head = new byte[30];

        try (RandomAccessFile raf = new RandomAccessFile(archive.toFile(), "r");
             BufferedReader in = Files.newBufferedReader(list, StandardCharsets.UTF_8)) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] f = line.split("\t");
                if (f.length < 6) { System.out.println("FAIL\t" + line + "\tbad-list-line"); continue; }
                long offset = Long.parseLong(f[0]);
                int method = Integer.parseInt(f[1]);
                long compSize = Long.parseLong(f[2]);
                long crc = Long.parseLong(f[4], 16);
                String name = f[5];

                try {
                    raf.seek(offset);
                    raf.readFully(head);
                    if (u32(head, 0) != 0x04034b50L) throw new IOException("bad local header");
                    int nameLen = u16(head, 26);
                    int extraLen = u16(head, 28);
                    raf.seek(offset + 30 + nameLen + extraLen);

                    // 12-byte PKZIP encryption header, then the payload.
                    byte[] enc = new byte[12];
                    raf.readFully(enc);
                    z.reset(k0, k1, k2);
                    byte[] dec = z.decrypt(enc, 12);
                    int check = dec[11] & 0xff;
                    int expected = (int) ((crc >>> 24) & 0xff);
                    if (check != expected) throw new IOException("key check failed");

                    Path target = outDir.resolve(name);
                    Files.createDirectories(target.getParent());
                    try (OutputStream raw = new BufferedOutputStream(new FileOutputStream(target.toFile()), 1 << 20)) {
                        if (method == 0) {
                            long left = compSize;
                            while (left > 0) {
                                int n = (int) Math.min(readBuf.length, left);
                                raf.readFully(readBuf, 0, n);
                                raw.write(z.decrypt(readBuf, n));
                                left -= n;
                            }
                        } else if (method == 8) {
                            Inflater inf = new Inflater(true);
                            long left = compSize;
                            CRC32 crcCheck = new CRC32();
                            byte[] outBuf = new byte[1 << 20];
                            while (left > 0) {
                                int n = (int) Math.min(readBuf.length, left);
                                raf.readFully(readBuf, 0, n);
                                left -= n;
                                byte[] plain = z.decrypt(readBuf, n);
                                inf.setInput(plain);
                                while (!inf.needsInput() && !inf.finished()) {
                                    int got = inf.inflate(outBuf);
                                    if (got == 0) break;
                                    raw.write(outBuf, 0, got);
                                    crcCheck.update(outBuf, 0, got);
                                }
                            }
                            if (!inf.finished()) {
                                // Flush whatever remains (some streams end exactly on a block).
                                int got;
                                while ((got = inf.inflate(outBuf)) > 0) {
                                    raw.write(outBuf, 0, got);
                                    crcCheck.update(outBuf, 0, got);
                                }
                            }
                            if (crcCheck.getValue() != crc) {
                                throw new IOException("crc mismatch");
                            }
                            inf.end();
                        } else {
                            throw new IOException("unsupported method " + method);
                        }
                    }
                    System.out.println("OK\t" + name + "\t" + Files.size(outDir.resolve(name)));
                } catch (Exception e) {
                    System.out.println("FAIL\t" + name + "\t" + e.getMessage());
                }
            }
        }
    }
}
