package deflate;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.Adler32;

/**
 * Writes deflate streams bit by bit (RFC 1951), so that code sets, lengths and distances that no
 * compressor writes can be built, valid or not.
 */
public final class Bits {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private int held;
    private int count;

    /** The {@code n} low bits of {@code value}, lowest first. */
    public Bits put(int value, int n) {
        for (int i = 0; i < n; i++) {
            held |= (value >>> i & 1) << count;
            if (++count == 8) {
                out.write(held);
                held = 0;
                count = 0;
            }
        }
        return this;
    }

    /** A Huffman code of {@code n} bits, which goes highest bit first. */
    public Bits code(int code, int n) {
        for (int i = n - 1; i >= 0; i--) put(code >>> i & 1, 1);
        return this;
    }

    public Bits align() {
        if (count != 0) put(0, 8 - count);
        return this;
    }

    public Bits bytes(byte[] b) {
        align();
        out.writeBytes(b);
        return this;
    }

    public byte[] toBytes() {
        align();
        return out.toByteArray();
    }

    public static int[] codes(int[] lengths) {
        int[] count = new int[16];
        for (int l : lengths) count[l]++;
        count[0] = 0;
        int[] next = new int[16];
        int code = 0;
        for (int l = 1; l < 16; l++) {
            code = (code + count[l - 1]) << 1;
            next[l] = code;
        }
        int[] codes = new int[lengths.length];
        for (int i = 0; i < lengths.length; i++) {
            if (lengths[i] != 0) codes[i] = next[lengths[i]]++;
        }
        return codes;
    }

    /**
     * Opens a dynamic block that declares the two codes, giving each length by itself. The code
     * for the lengths has 13 codes of 4 bits and 6 of 5.
     */
    public Bits dynamic(boolean last, int[] literal, int[] distance) {
        put(last ? 1 : 0, 1).put(2, 2);
        put(literal.length - 257, 5).put(distance.length - 1, 5).put(15, 4);
        int[] lengths = new int[19];
        for (int i = 0; i < 19; i++) lengths[i] = i < 13 ? 4 : 5;
        for (int i = 0; i < 19; i++) put(lengths[ORDER[i]], 3);
        int[] codes = codes(lengths);
        for (int l : literal) code(codes[l], lengths[l]);
        for (int l : distance) code(codes[l], lengths[l]);
        return this;
    }

    static final int[] ORDER = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};
    static final int[] LENGTH_BASE = {3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258};
    static final int[] LENGTH_EXTRA = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
        3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0};
    static final int[] DISTANCE_BASE = {1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577};
    static final int[] DISTANCE_EXTRA = {0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
        7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13};

    /**
     * The lengths of a complete code for {@code n} symbols, none longer than {@code max}. With
     * {@code skew} the tree grows one deep branch, which needs sub-tables.
     */
    static int[] complete(Random r, int n, int max, boolean skew) {
        if (n == 1) return new int[] {1};
        int[] depth = new int[n];
        depth[0] = 1;
        depth[1] = 1;
        for (int leaves = 2; leaves < n; leaves++) {
            int pick = -1;
            if (skew && r.nextInt(8) != 0) {
                for (int i = 0; i < leaves; i++) {
                    if (depth[i] < max && (pick < 0 || depth[i] > depth[pick])) pick = i;
                }
            }
            while (pick < 0 || depth[pick] >= max) pick = r.nextInt(leaves);
            depth[pick]++;
            depth[leaves] = depth[pick];
        }
        return depth;
    }

    /** Spreads {@code lengths} over {@code symbols} of the {@code size} symbols of an alphabet. */
    static int[] spread(Random r, int[] lengths, int[] symbols, int size) {
        int[] result = new int[size];
        for (int i = lengths.length - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int t = lengths[i];
            lengths[i] = lengths[j];
            lengths[j] = t;
        }
        for (int i = 0; i < symbols.length; i++) result[symbols[i]] = lengths[i];
        return result;
    }

    static int[] choose(Random r, int size, int n, int must) {
        int[] all = new int[size];
        for (int i = 0; i < size; i++) all[i] = i;
        for (int i = 0; i < n; i++) {
            int j = i + r.nextInt(size - i);
            int t = all[i];
            all[i] = all[j];
            all[j] = t;
        }
        int[] chosen = Arrays.copyOf(all, n);
        if (must >= 0 && Arrays.stream(chosen).noneMatch(s -> s == must)) chosen[r.nextInt(n)] = must;
        return chosen;
    }

    /** A random stream, valid or not. */
    public static final class Stream {
        public final Random r;
        final Bits bits = new Bits();
        public final boolean nowrap;
        public byte[] dict;
        private byte[] history = new byte[1024];    // the dictionary and then the output
        private int size;
        private int start;
        private boolean damaged;

        public Stream(Random r) {
            this.r = r;
            nowrap = r.nextBoolean();
            if (r.nextInt(5) == 0) {
                dict = random(r, r.nextInt(20) == 0 ? 30000 + r.nextInt(6000) : 1 + r.nextInt(300));
                for (byte b : dict) add(b);
                start = dict.length;
            }
        }

        private static byte[] random(Random r, int n) {
            byte[] b = new byte[n];
            r.nextBytes(b);
            return b;
        }

        private void add(int b) {
            if (size == history.length) history = Arrays.copyOf(history, size * 2);
            history[size++] = (byte) b;
        }

        /** One chance in {@code n} of doing something that may make the stream invalid. */
        private boolean wrong(int n) {
            return damaged && r.nextInt(n) == 0;
        }

        public byte[] build() {
            damaged = r.nextInt(3) == 0;
            if (!nowrap) {
                int info = r.nextInt(4) == 0 ? r.nextInt(8) : 7;
                if (wrong(10)) info = r.nextInt(16);
                int cmf = info << 4 | (wrong(10) ? r.nextInt(16) : 8);
                int flg = (r.nextInt(4) << 6) | (dict != null ? 32 : 0);
                flg += 31 - (cmf * 256 + flg) % 31;
                if (wrong(20)) flg ^= 1 << r.nextInt(8);
                bits.put(cmf, 8).put(flg, 8);
                if ((flg & 32) != 0) {
                    var id = new Adler32();
                    if (dict != null) id.update(dict);
                    big((int) id.getValue() ^ (wrong(20) ? 1 : 0));
                }
            }
            int blocks = 1 + r.nextInt(r.nextInt(4) == 0 ? 8 : 3);
            for (int i = 0; i < blocks; i++) {
                boolean last = i == blocks - 1;
                bits.put(last && !wrong(20) ? 1 : 0, 1);
                if (wrong(30)) {
                    bits.put(3, 2);
                    continue;
                }
                switch (r.nextInt(6)) {
                    case 0 -> stored();
                    case 1 -> fixed();
                    default -> dynamic();
                }
            }
            if (!nowrap) {
                var sum = new Adler32();
                sum.update(history, start, size - start);
                bits.align();
                big((int) sum.getValue() ^ (wrong(10) ? 1 << r.nextInt(32) : 0));
            }
            byte[] packed = bits.toBytes();
            if (wrong(4)) packed = Arrays.copyOf(packed, r.nextInt(packed.length + 1));
            if (wrong(4) && packed.length > 0) packed[r.nextInt(packed.length)] ^= (byte) (1 << r.nextInt(8));
            if (r.nextInt(5) == 0) {
                byte[] longer = Arrays.copyOf(packed, packed.length + 1 + r.nextInt(12));
                for (int i = packed.length; i < longer.length; i++) longer[i] = (byte) r.nextInt(256);
                packed = longer;
            }
            return packed;
        }

        private void big(int value) {
            for (int s = 24; s >= 0; s -= 8) bits.put(value >>> s & 0xff, 8);
        }

        private void stored() {
            bits.put(0, 2).align();
            int n = r.nextInt(8) == 0 ? r.nextInt(65536) : r.nextInt(8) == 0 ? 0 : r.nextInt(300);
            bits.put(n, 16).put(~n ^ (wrong(10) ? 1 << r.nextInt(16) : 0), 16);
            byte[] data = random(r, n);
            bits.bytes(data);
            for (byte b : data) add(b);
        }

        private void fixed() {
            bits.put(1, 2);
            int[] literal = new int[288];
            for (int i = 0; i < 288; i++) literal[i] = i < 144 ? 8 : i < 256 ? 9 : i < 280 ? 7 : 8;
            int[] distance = new int[32];
            Arrays.fill(distance, 5);
            symbols(literal, distance);
        }

        private void dynamic() {
            bits.put(2, 2);
            int nlen = r.nextBoolean() ? 286 : 257 + r.nextInt(30);
            int ndist = r.nextBoolean() ? 30 : 1 + r.nextInt(30);
            if (wrong(30)) nlen = 257 + r.nextInt(32);
            if (wrong(30)) ndist = 1 + r.nextInt(32);

            // the literal and length code
            boolean skew = r.nextBoolean();
            int used = r.nextInt(6) == 0 ? nlen : 1 + r.nextInt(r.nextBoolean() ? 20 : nlen);
            int[] chosen = choose(r, nlen, used, wrong(20) ? -1 : 256);
            int[] literal = spread(r, complete(r, used, 15, skew), chosen, nlen);

            // the distance code: complete, one code, or none
            int[] distance = new int[ndist];
            int kind = r.nextInt(8);
            if (kind == 1) {
                distance[r.nextInt(ndist)] = 1;
            } else if (kind > 1) {
                int n = 1 + r.nextInt(ndist);
                distance = spread(r, complete(r, n, 15, skew), choose(r, ndist, n, -1), ndist);
            }

            if (wrong(10)) spoil(literal);
            if (wrong(10)) spoil(distance);

            // the two sets of lengths, run length coded
            int[] lengths = new int[nlen + ndist];
            System.arraycopy(literal, 0, lengths, 0, nlen);
            System.arraycopy(distance, 0, lengths, nlen, ndist);
            int[] tokens = new int[lengths.length + 4];
            int[] extra = new int[lengths.length + 4];
            int n = 0;
            for (int i = 0; i < lengths.length;) {
                int run = 1;
                while (i + run < lengths.length && lengths[i + run] == lengths[i]) run++;
                if (lengths[i] == 0 && run >= 3 && r.nextInt(4) != 0) {
                    int take = Math.min(run, 3 + r.nextInt(136));
                    tokens[n] = take > 10 ? 18 : 17;
                    extra[n++] = take > 10 ? take - 11 : take - 3;
                    i += take;
                } else if (i > 0 && lengths[i] == lengths[i - 1] && run >= 3 && r.nextInt(4) != 0) {
                    int take = Math.min(run, 3 + r.nextInt(4));
                    tokens[n] = 16;
                    extra[n++] = take - 3;
                    i += take;
                } else {
                    tokens[n++] = lengths[i++];
                }
            }
            if (wrong(20)) {
                tokens[0] = 16;
                extra[0] = 0;
            }
            if (wrong(20)) {
                tokens[n] = 18;
                extra[n++] = 127;
            }

            boolean[] needed = new boolean[19];
            for (int i = 0; i < n; i++) needed[tokens[i]] = true;
            while (count(needed) < 2 || r.nextInt(3) == 0 && count(needed) < 19) needed[r.nextInt(19)] = true;
            int[] symbols = new int[count(needed)];
            for (int i = 0, j = 0; i < 19; i++) {
                if (needed[i]) symbols[j++] = i;
            }
            int[] codeLengths = spread(r, complete(r, symbols.length, 7, r.nextInt(4) == 0), symbols, 19);
            if (wrong(20)) spoil(codeLengths);

            int ncode = 19;
            while (ncode > 4 && codeLengths[ORDER[ncode - 1]] == 0 && r.nextInt(3) != 0) ncode--;
            bits.put(nlen - 257, 5).put(ndist - 1, 5).put(ncode - 4, 4);
            for (int i = 0; i < ncode; i++) bits.put(codeLengths[ORDER[i]], 3);
            int[] codes = codes(codeLengths);
            for (int i = 0; i < n; i++) {
                int t = tokens[i];
                bits.code(codes[t], codeLengths[t]);
                if (t == 16) bits.put(extra[i], 2);
                if (t == 17) bits.put(extra[i], 3);
                if (t == 18) bits.put(extra[i], 7);
            }
            symbols(literal, distance);
        }

        private static int count(boolean[] set) {
            int n = 0;
            for (boolean b : set) {
                if (b) n++;
            }
            return n;
        }

        /** Makes a set of code lengths over-subscribed or incomplete, unless chance restores it. */
        private void spoil(int[] lengths) {
            for (int i = 1 + r.nextInt(3); i > 0; i--) {
                int at = r.nextInt(lengths.length);
                lengths[at] = r.nextBoolean() ? 0 : 1 + r.nextInt(7);
            }
        }

        /** Literals and matches in the two codes, then usually the end of the block. */
        private void symbols(int[] literal, int[] distance) {
            int[] lcodes = codes(literal);
            int[] dcodes = codes(distance);
            int[] literals = indexes(literal, 0, 256);
            int[] lengths = indexes(literal, 257, literal.length);
            int[] distances = indexes(distance, 0, distance.length);
            int n = r.nextInt(8) == 0 ? r.nextInt(3000) : r.nextInt(80);
            for (int i = 0; i < n; i++) {
                boolean match = lengths.length > 0 && (literals.length == 0 || r.nextBoolean());
                if (match) {
                    int symbol = lengths[r.nextInt(lengths.length)];
                    bits.code(lcodes[symbol], literal[symbol]);
                    if (symbol > 285) return;
                    int index = symbol - 257;
                    int more = r.nextInt(1 << LENGTH_EXTRA[index]);
                    bits.put(more, LENGTH_EXTRA[index]);
                    int length = LENGTH_BASE[index] + more;
                    if (distances.length == 0) {
                        bits.put(r.nextInt(2), 1);
                        return;
                    }
                    // mostly a distance that reaches no further back than the history
                    int d = distances[r.nextInt(distances.length)];
                    for (int k = 0; k < 8 && d < 30 && DISTANCE_BASE[d] > size; k++) d = distances[r.nextInt(distances.length)];
                    bits.code(dcodes[d], distance[d]);
                    if (d >= 30) return;
                    int span = 1 << DISTANCE_EXTRA[d];
                    int reach = size - DISTANCE_BASE[d];
                    int add = reach >= 0 && !wrong(20) ? r.nextInt(Math.min(span, reach + 1)) : r.nextInt(span);
                    if (reach >= 0 && r.nextInt(10) == 0) add = Math.min(span - 1, reach);
                    bits.put(add, DISTANCE_EXTRA[d]);
                    int back = DISTANCE_BASE[d] + add;
                    if (back > size || back > 32768) return;
                    for (int k = 0; k < length; k++) add(history[size - back]);
                } else if (literals.length > 0) {
                    int symbol = literals[r.nextInt(literals.length)];
                    bits.code(lcodes[symbol], literal[symbol]);
                    add(symbol);
                }
            }
            if (literal.length > 256 && literal[256] != 0 && !wrong(20)) bits.code(lcodes[256], literal[256]);
        }

        private static int[] indexes(int[] lengths, int from, int to) {
            int n = 0;
            for (int i = from; i < to; i++) {
                if (lengths[i] != 0) n++;
            }
            int[] result = new int[n];
            for (int i = from, j = 0; i < to; i++) {
                if (lengths[i] != 0) result[j++] = i;
            }
            return result;
        }
    }
}
