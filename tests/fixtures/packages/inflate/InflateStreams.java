import deflate.Bits;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.Adler32;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Deflate streams written bit by bit: every error that Inflater reports, the limits of codes and
 * distances, copies that wrap the window, and many random streams.
 */
public class InflateStreams {
    /** Decodes with the given piece sizes and returns one line that shows everything about it. */
    static String decode(byte[] data, boolean nowrap, byte[] dictionary, int inSize, int outSize) {
        Inflater z = new Inflater(nowrap);
        CRC32 sum = new CRC32();
        byte[] out = new byte[outSize];
        int fed = 0;
        int calls = 0;
        String error = "";
        try {
            if (nowrap && dictionary != null) z.setDictionary(dictionary);
            while (true) {
                if (z.needsInput() && fed < data.length) {
                    int n = Math.min(inSize, data.length - fed);
                    z.setInput(data, fed, n);
                    fed += n;
                }
                int n = z.inflate(out);
                calls++;
                sum.update(out, 0, n);
                if (z.needsDictionary()) {
                    error = "dictionary " + z.getAdler() + " ";
                    if (dictionary == null) break;
                    z.setDictionary(dictionary);
                    continue;
                }
                if (z.finished() || (n == 0 && z.needsInput() && fed == data.length)) break;
            }
        } catch (DataFormatException e) {
            error += e.getMessage();
        } catch (IllegalArgumentException e) {
            error += "IllegalArgumentException " + e.getMessage();
        }
        String line = error + (z.finished() ? "finished" : "") + " in " + z.getBytesRead() + " out " + z.getBytesWritten()
                + " left " + z.getRemaining() + " adler " + z.getAdler() + " crc " + Long.toHexString(sum.getValue());
        z.end();
        return line + " calls " + calls;
    }

    static void show(String name, byte[] data, boolean nowrap, byte[] dictionary) {
        System.out.println(name);
        System.out.println("  " + decode(data, nowrap, dictionary, 1 << 20, 1 << 17));
        System.out.println("  " + decode(data, nowrap, dictionary, 1, data.length > 2000 ? 259 : 1));
        System.out.println("  " + decode(data, nowrap, dictionary, 7, 300));
    }

    static void raw(String name, Bits b) {
        show(name, b.toBytes(), true, null);
    }

    static byte[] zlib(int cmf, int flags, byte[] body, int check) {
        byte[] b = new byte[body.length + 6];
        int header = cmf << 8 | flags;
        header += (31 - header % 31) % 31;
        b[0] = (byte) (header >> 8);
        b[1] = (byte) header;
        System.arraycopy(body, 0, b, 2, body.length);
        for (int i = 0; i < 4; i++) b[body.length + 2 + i] = (byte) (check >>> 24 - 8 * i);
        return b;
    }

    static int adler(byte[] b) {
        Adler32 a = new Adler32();
        a.update(b);
        return (int) a.getValue();
    }

    static void headers() {
        byte[] text = "abc".getBytes();
        byte[] body = stored(new Bits(), true, text).toBytes();
        show("zlib", zlib(0x78, 0x9c, body, adler(text)), false, null);
        show("smallest window", zlib(0x08, 0, body, adler(text)), false, null);
        byte[] bad = zlib(0x78, 0x9c, body, adler(text));
        bad[1] ^= 1;
        show("header check", bad, false, null);
        show("method", zlib(0x77, 0, body, adler(text)), false, null);
        show("window size", zlib(0x88, 0, body, adler(text)), false, null);
        show("data check", zlib(0x78, 0x9c, body, adler(text) + 1), false, null);
        byte[] dictionary = "xyzzy".getBytes();
        byte[] with = new byte[body.length + 4];
        for (int i = 0; i < 4; i++) with[i] = (byte) (adler(dictionary) >>> 24 - 8 * i);
        System.arraycopy(body, 0, with, 4, body.length);
        byte[] z = zlib(0x78, 0x20, with, adler(text));
        show("dictionary wanted and not given", z, false, null);
        show("dictionary given", z, false, dictionary);
        show("wrong dictionary", z, false, text);
    }

    static Bits stored(Bits b, boolean last, byte[] data) {
        return b.put(last ? 1 : 0, 1).put(0, 2).align().put(data.length, 16).put(~data.length, 16).bytes(data);
    }

    static void storedBlocks() {
        raw("empty stored", stored(new Bits(), true, new byte[0]));
        raw("empty stored blocks in a row", stored(stored(stored(new Bits(), false, new byte[0]), false, new byte[0]),
                true, new byte[] {1}));
        // the bits up to the byte boundary are ignored, whatever they hold
        raw("stored after padding of ones", new Bits().put(1, 1).put(0, 2).put(31, 5).put(1, 16).put(~1, 16)
                .bytes(new byte[] {65}));
        raw("stored lengths", new Bits().put(1, 1).put(0, 2).align().put(3, 16).put(3, 16).bytes(new byte[3]));
        raw("block type", new Bits().put(1, 1).put(3, 2).put(0, 20));
        raw("stored past the window", stored(stored(new Bits(), false, random(1, 40000)), true, random(2, 65535)));
        raw("stored, cut short", new Bits().put(1, 1).put(0, 2).align().put(100, 16).put(~100, 16).bytes(new byte[40]));
    }

    static byte[] random(int seed, int n) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    static int[] lengths(int size, int... symbolThenLength) {
        int[] l = new int[size];
        for (int i = 0; i < symbolThenLength.length; i += 2) l[symbolThenLength[i]] = symbolThenLength[i + 1];
        return l;
    }

    static void put(Bits b, int[] codes, int[] lengths, int symbol) {
        b.code(codes[symbol], lengths[symbol]);
    }

    /** The fixed code's symbol, for literals, lengths and the end of a block. */
    static void fixed(Bits b, int symbol) {
        if (symbol < 144) b.code(0x30 + symbol, 8);
        else if (symbol < 256) b.code(0x190 + symbol - 144, 9);
        else if (symbol < 280) b.code(symbol - 256, 7);
        else b.code(0xc0 + symbol - 280, 8);
    }

    /** A dynamic block's first 14 bits and its code length code, given by the lengths. */
    static Bits codeLengthCode(int nlen, int ndist, int[] codeLengths) {
        Bits b = new Bits().put(1, 1).put(2, 2).put(nlen - 257, 5).put(ndist - 1, 5).put(15, 4);
        int[] order = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};
        for (int i = 0; i < 19; i++) b.put(codeLengths[order[i]], 3);
        return b;
    }

    static void tableErrors() {
        raw("287 length symbols", codeLengthCode(287, 1, new int[19]));
        raw("31 distance symbols", codeLengthCode(257, 31, new int[19]));
        raw("no code length codes", codeLengthCode(257, 1, new int[19]).put(0, 20));
        raw("code lengths over-subscribed", codeLengthCode(257, 1, lengths(19, 0, 1, 1, 1, 2, 1)));
        raw("code lengths incomplete", codeLengthCode(257, 1, lengths(19, 0, 2, 1, 2)));

        // the code length code {0, 8, 16, 18}, two bits each
        int[] code = lengths(19, 0, 2, 8, 2, 16, 2, 18, 2);
        int[] codes = Bits.codes(code);
        Bits b = codeLengthCode(257, 1, code);
        put(b, codes, code, 16);
        raw("repeat with nothing to repeat", b.put(0, 2).put(0, 30));
        b = codeLengthCode(257, 1, code);
        for (int i = 0; i < 2; i++) {
            put(b, codes, code, 18);
            b.put(127, 7);
        }
        raw("repeat past the end", b.put(0, 30));
        b = codeLengthCode(257, 1, code);
        put(b, codes, code, 18);
        b.put(127, 7);
        put(b, codes, code, 18);
        b.put(258 - 138 - 11, 7);
        raw("no end of block", b.put(0, 30));

        raw("literals over-subscribed", new Bits().dynamic(true, lengths(257, 0, 1, 1, 1, 256, 1), new int[1]));
        raw("literals incomplete", new Bits().dynamic(true, lengths(257, 0, 2, 256, 2), new int[1]));
        raw("literals incomplete, one code of two bits", new Bits().dynamic(true, lengths(257, 256, 2), new int[1]));
        raw("distances over-subscribed", new Bits().dynamic(true, lengths(257, 0, 1, 256, 1), new int[] {1, 1, 1}));
        raw("distances incomplete", new Bits().dynamic(true, lengths(257, 0, 1, 256, 1), new int[] {2, 2}));
    }

    static void shortCodes() {
        // one code of one bit is incomplete and allowed
        raw("only an end of block", new Bits().dynamic(true, lengths(257, 256, 1), new int[1]).put(0, 1));
        raw("only an end of block, the other bit", new Bits().dynamic(true, lengths(257, 256, 1), new int[1]).put(1, 1).put(0, 7));

        int[] literal = lengths(258, 'a', 1, 256, 2, 257, 2);
        int[] codes = Bits.codes(literal);
        Bits b = new Bits().dynamic(true, literal, new int[] {1});
        put(b, codes, literal, 'a');
        put(b, codes, literal, 257);
        b.put(0, 1);
        put(b, codes, literal, 256);
        raw("one distance code", b);
        b = new Bits().dynamic(true, literal, new int[] {1});
        put(b, codes, literal, 'a');
        put(b, codes, literal, 257);
        raw("the distance code that one code leaves out", b.put(1, 1).put(0, 16));
        b = new Bits().dynamic(true, literal, new int[] {0});
        put(b, codes, literal, 'a');
        put(b, codes, literal, 257);
        raw("a match with no distance codes", b.put(0, 16));
        b = new Bits().dynamic(true, literal, new int[] {0});
        put(b, codes, literal, 'a');
        put(b, codes, literal, 'a');
        put(b, codes, literal, 256);
        raw("no distance codes and no match", b);

        for (int symbol = 286; symbol < 288; symbol++) {
            b = new Bits().put(1, 1).put(1, 2);
            fixed(b, symbol);
            raw("length symbol " + symbol, b.put(0, 16));
        }
        for (int symbol = 30; symbol < 32; symbol++) {
            b = new Bits().put(1, 1).put(1, 2);
            fixed(b, 'a');
            fixed(b, 257);
            b.code(symbol, 5);
            raw("distance symbol " + symbol, b.put(0, 16));
        }
    }

    /** Codes of up to 15 bits, which need the second level of each table. */
    static void longCodes() {
        int[] literal = new int[286];
        int[] used = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 255, 256, 257, 284, 285};
        for (int i = 0; i < used.length; i++) literal[used[i]] = Math.min(i + 1, 15);
        int[] distance = new int[30];
        for (int i = 0; i < 16; i++) distance[i == 15 ? 29 : i] = Math.min(i + 1, 15);
        int[] codes = Bits.codes(literal);
        int[] dcodes = Bits.codes(distance);
        Bits b = new Bits();
        stored(b, false, random(3, 33000));
        b.dynamic(true, literal, distance);
        for (int i = 0; i < used.length; i++) {
            if (used[i] != 256 && used[i] < 257) put(b, codes, literal, used[i]);
        }
        for (int d = 0; d < 16; d++) {
            int symbol = d == 15 ? 29 : d;
            put(b, codes, literal, 285);
            put(b, dcodes, distance, symbol);
            b.put(0, symbol < 4 ? 0 : symbol / 2 - 1);
            put(b, codes, literal, 284);
            b.put(31, 5);
            put(b, dcodes, distance, symbol);
            b.put(-1, symbol < 4 ? 0 : symbol / 2 - 1);
        }
        put(b, codes, literal, 256);
        raw("long codes", b);
    }

    /** A literal, a match in the fixed code and the end of the block. */
    static Bits match(Bits b, int symbol, int extra, int extraBits, int distanceSymbol, int distanceExtra, int distanceBits) {
        b.put(1, 1).put(1, 2);
        fixed(b, symbol);
        b.put(extra, extraBits);
        b.code(distanceSymbol, 5);
        b.put(distanceExtra, distanceBits);
        fixed(b, 256);
        return b;
    }

    static void distances() {
        raw("back before the start", match(new Bits(), 257, 0, 0, 0, 0, 0));
        for (int n : new int[] {1, 2}) {
            Bits b = new Bits();
            stored(b, false, new byte[] {7});
            raw("back " + n + " after one byte", match(b, 265, 1, 1, n - 1, 0, 0));
        }
        for (int have : new int[] {32767, 32768, 32769, 65536, 70001}) {
            Bits b = new Bits();
            stored(b, false, random(4, Math.min(have, 65535)));
            if (have > 65535) stored(b, false, random(5, have - 65535));
            // distance 32768, length 258
            raw("furthest back after " + have, match(b, 285, 0, 0, 29, 8191, 13));
        }
        byte[] dictionary = random(6, 40000);
        for (int n : new int[] {300, 32768, 40000}) {
            byte[] part = Arrays.copyOf(dictionary, n);
            show("dictionary of " + n + ", furthest back", match(new Bits(), 285, 0, 0, 29, 8191, 13).toBytes(), true, part);
            // one byte further than a short dictionary reaches
            show("dictionary of " + n + ", distance 301", match(new Bits(), 270, 3, 2, 16, 44, 7).toBytes(), true, part);
        }

        // matches of every kind of length and distance over several windows
        Bits b = new Bits();
        stored(b, false, random(7, 100));
        b.put(1, 1).put(1, 2);
        Random r = new Random(8);
        int size = 100;
        int[] lengthBase = {3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99,
                115, 131, 163, 195, 227, 258};
        int[] distanceBase = {1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025,
                1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577};
        while (size < 150000) {
            int l = r.nextInt(29);
            int extra = l < 8 || l == 28 ? 0 : l / 4 - 1;
            int more = r.nextInt(1 << extra);
            int d = r.nextInt(30);
            while (distanceBase[d] > size) d = r.nextInt(30);
            int dextra = d < 4 ? 0 : d / 2 - 1;
            int dmore = r.nextInt(Math.min(1 << dextra, size - distanceBase[d] + 1));
            fixed(b, 257 + l);
            b.put(more, extra);
            b.code(d, 5);
            b.put(dmore, dextra);
            size += lengthBase[l] + more;
        }
        fixed(b, 256);
        byte[] long_ = b.toBytes();
        show("matches over several windows", long_, true, null);
        for (int out : new int[] {257, 32767, 32768, 32769, 50000}) {
            System.out.println("  out " + out + ": " + decode(long_, true, null, 1 << 20, out));
            System.out.println("  out " + out + " in 1000: " + decode(long_, true, null, 1000, out));
        }
    }

    static void randomStreams() {
        for (int seed = 0; seed < 600; seed++) {
            Bits.Stream s = new Bits.Stream(new Random(seed));
            byte[] data = s.build();
            System.out.println(seed + " " + decode(data, s.nowrap, s.dict, 1 << 20, 1 << 16));
            System.out.println(seed + " " + decode(data, s.nowrap, s.dict, 1 + s.r.nextInt(5), 1 + s.r.nextInt(400)));
            // every cut and one changed bit of a few of them
            if (seed % 40 == 0) {
                for (int cut = 0; cut < data.length; cut += 1 + data.length / 40) {
                    System.out.println("  " + decode(Arrays.copyOf(data, cut), s.nowrap, s.dict, 1 << 20, 4096));
                }
                if (data.length > 0) {
                    byte[] changed = data.clone();
                    changed[s.r.nextInt(data.length)] ^= (byte) (1 << s.r.nextInt(8));
                    System.out.println("  " + decode(changed, s.nowrap, s.dict, 1 << 20, 4096));
                }
            }
        }
    }

    public static void main(String[] args) {
        headers();
        storedBlocks();
        tableErrors();
        shortCodes();
        longCodes();
        distances();
        randomStreams();
    }
}
