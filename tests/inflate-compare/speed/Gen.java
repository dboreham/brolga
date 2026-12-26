import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Random;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

/** Writes the files that Speed reads: 100 MB of each kind, in the zlib and gzip formats. */
public class Gen {
    static final int BLOCK = 1 << 20;
    static final int BLOCKS = 100;

    interface Kind {
        void fill(Random r, byte[] block);
    }

    static final String[] WORDS = ("the of and a to in is you that it he was for on are as with his they I at be this have "
            + "from or one had by word but not what all were we when your can said there use an each which she do how "
            + "their if compression window literal distance length block stream archive entry header checksum").split(" ");

    /** Sentences of random words, with a number now and then. */
    static void text(Random r, byte[] block) {
        StringBuilder s = new StringBuilder(BLOCK + 100);
        while (s.length() < BLOCK) {
            s.append(WORDS[(int) (Math.pow(r.nextDouble(), 2) * WORDS.length)]);
            if (r.nextInt(20) == 0) s.append(' ').append(r.nextInt(1_000_000));
            s.append(r.nextInt(12) == 0 ? ".\n" : " ");
        }
        for (int i = 0; i < BLOCK; i++) block[i] = (byte) s.charAt(i);
    }

    /** Random bytes, which a compressor stores as they are. */
    static void random(Random r, byte[] block) {
        r.nextBytes(block);
    }

    /** Random values of six bits, which compress by Huffman codes alone and have few matches. */
    static void sixBit(Random r, byte[] block) {
        r.nextBytes(block);
        for (int i = 0; i < block.length; i++) block[i] &= 63;
    }

    /** A short record over and over, with a few changes. */
    static void repetitive(Random r, byte[] block) {
        byte[] record = "id=0000000,status=ok,name=example,value=3.14159;\n".getBytes();
        for (int i = 0; i < block.length; i++) block[i] = record[i % record.length];
        for (int i = 0; i < 200; i++) block[r.nextInt(block.length)] = (byte) ('0' + r.nextInt(10));
    }

    static void write(String path, Kind kind, boolean gzip) throws IOException {
        Random r = new Random(398);
        byte[] block = new byte[BLOCK];
        try (OutputStream file = new FileOutputStream(path);
                OutputStream out = gzip ? new GZIPOutputStream(file, 65536) : new DeflaterOutputStream(file)) {
            for (int i = 0; i < BLOCKS; i++) {
                kind.fill(r, block);
                out.write(block);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        String[] names = {"text", "random", "sixbit", "repetitive"};
        Kind[] kinds = {Gen::text, Gen::random, Gen::sixBit, Gen::repetitive};
        for (int i = 0; i < names.length; i++) {
            write(args[0] + "/" + names[i] + ".zlib", kinds[i], false);
            write(args[0] + "/" + names[i] + ".gzip", kinds[i], true);
        }
    }
}
