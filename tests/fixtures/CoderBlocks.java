import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.util.Arrays;

/**
 * The coders of UTF-8, US-ASCII, ISO-8859-1 and ISO-8859-15 over every kind of buffer: results,
 * positions, marks and every element of the output's storage. Runs of ASCII move in blocks where
 * both buffers have an array, so the text is placed around a block's edges. Each group prints a hash
 * of what its cases saw, and how often array buffers and others saw different things. Any argument
 * prints the cases as well.
 *
 * <p>Where the output fills up in front of bad text the coders here name the error, and a JVM's may
 * answer OVERFLOW first, by a rule that depends on the kind of buffer. Such a case is compared with
 * the JVM by what has been produced and reported once the output is emptied; its exact calls are
 * compared between the kinds of buffer only. After a malfunction, which a read-only output causes,
 * the JVM's input position differs, and is not recorded.
 */
public class CoderBlocks {
    static final String[] NAMES = { "UTF-8", "US-ASCII", "ISO-8859-1", "ISO-8859-15" };
    static final int[] OFFSETS = { 0, 1, 2, 3, 7, 8, 14, 15, 16, 17, 18, 30, 31, 32, 33, 47, 48, 49 };
    static final CodingErrorAction[] ACTIONS =
            { CodingErrorAction.REPORT, CodingErrorAction.REPLACE, CodingErrorAction.IGNORE };
    static final int BYTE_KINDS = 7;
    static final int CHAR_IN_KINDS = 10;
    static final int CHAR_OUT_KINDS = 9;
    static final int BYTE_OUT_KINDS = 6;

    static boolean dump;
    static int stride = 1;
    static long hash;
    static int cases;

    static void note(long value) {
        hash = hash * 1_000_003 + value;
    }

    static void note(String text) {
        for (int i = 0; i < text.length(); i++) {
            note(text.charAt(i));
        }
        if (dump) {
            System.out.print(" " + text);
        }
    }

    static int differences;
    static boolean draining;
    static boolean singleByte;

    static void group(String name) {
        System.out.println(name + " " + cases + " " + Long.toHexString(hash) + " " + differences);
        hash = 0;
        cases = 0;
        differences = 0;
    }

    static ByteBuffer byteInput(int kind, byte[] text) {
        int n = text.length;
        byte[] around = new byte[n + 10];
        Arrays.fill(around, (byte) 'z');
        System.arraycopy(text, 0, around, 5, n);
        return switch (kind) {
            case 0 -> ByteBuffer.wrap(text.clone());
            case 1 -> ByteBuffer.wrap(around, 5, n);
            case 2 -> ByteBuffer.wrap(around, 5, n).slice();
            case 3 -> ByteBuffer.wrap(around).slice(5, n);
            case 4 -> ByteBuffer.wrap(around, 3, n + 2).slice().position(2).duplicate();
            case 5 -> ByteBuffer.wrap(around, 5, n).asReadOnlyBuffer();
            default -> ByteBuffer.wrap(around, 5, n).slice().asReadOnlyBuffer();
        };
    }

    static CharBuffer charInput(int kind, String text) {
        int n = text.length();
        char[] around = new char[n + 10];
        Arrays.fill(around, 'z');
        text.getChars(0, n, around, 5);
        String padded = new String(around);
        return switch (kind) {
            case 0 -> CharBuffer.wrap(text.toCharArray());
            case 1 -> CharBuffer.wrap(around, 5, n);
            case 2 -> CharBuffer.wrap(around, 5, n).slice();
            case 3 -> CharBuffer.wrap(around).slice(5, n).duplicate();
            case 4 -> CharBuffer.wrap(around, 5, n).asReadOnlyBuffer();
            case 5 -> CharBuffer.wrap((CharSequence) padded, 5, 5 + n);
            case 6 -> CharBuffer.wrap(new StringBuilder(padded)).subSequence(5, 5 + n);
            case 7 -> CharBuffer.wrap(around).subSequence(5, 5 + n);
            default -> {
                var bytes = ByteBuffer.allocate(2 * n + 6)
                        .order(kind == 8 ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
                bytes.position(3);
                var view = bytes.asCharBuffer();
                view.put(text).flip();
                yield view;
            }
        };
    }

    /** A char buffer with {@code size} chars of room. Its storage is filled with '#'. */
    static CharBuffer charOutput(int kind, int size) {
        char[] around = new char[size + 8];
        Arrays.fill(around, '#');
        CharBuffer out = switch (kind) {
            case 0 -> CharBuffer.allocate(size);
            case 1 -> CharBuffer.wrap(around, 4, size);
            case 2 -> CharBuffer.wrap(around, 4, size).slice();
            case 3 -> CharBuffer.wrap(around).slice(4, size);
            case 4 -> CharBuffer.wrap(around, 4, size).duplicate();
            case 5 -> ByteBuffer.allocate(2 * size + 1).position(1).asCharBuffer();
            case 6 -> ByteBuffer.allocate(2 * size + 1).order(ByteOrder.LITTLE_ENDIAN).position(1).asCharBuffer();
            case 7 -> CharBuffer.wrap(around, 4, size).asReadOnlyBuffer();
            default -> CharBuffer.allocate(size + 3).position(3).slice();
        };
        return out;
    }

    static ByteBuffer byteOutput(int kind, int size) {
        byte[] around = new byte[size + 8];
        Arrays.fill(around, (byte) '#');
        return switch (kind) {
            case 0 -> ByteBuffer.allocate(size);
            case 1 -> ByteBuffer.wrap(around, 4, size);
            case 2 -> ByteBuffer.wrap(around, 4, size).slice();
            case 3 -> ByteBuffer.wrap(around).slice(4, size);
            case 4 -> ByteBuffer.wrap(around, 4, size).duplicate();
            default -> ByteBuffer.wrap(around, 4, size).asReadOnlyBuffer();
        };
    }

    static void storage(CharBuffer out) {
        var all = out.duplicate().clear();
        for (int i = 0; i < all.limit(); i++) {
            note(all.get(i));
        }
        if (out.hasArray()) {
            for (char c : out.array()) {
                note(c);
            }
        }
    }

    static void storage(ByteBuffer out) {
        var all = out.duplicate().clear();
        for (int i = 0; i < all.limit(); i++) {
            note(all.get(i));
        }
        if (out.hasArray()) {
            for (byte b : out.array()) {
                note(b);
            }
        }
    }

    static String positions(ByteBuffer in, CharBuffer out) {
        return "in=" + in.position() + "/" + in.limit() + " out=" + out.position() + "/" + out.limit()
                + " marks=" + in.duplicate().reset().position() + "," + out.duplicate().reset().position();
    }

    static String positions(CharBuffer in, ByteBuffer out) {
        return "in=" + in.position() + "/" + in.limit() + " out=" + out.position() + "/" + out.limit()
                + " marks=" + in.duplicate().reset().position() + "," + out.duplicate().reset().position();
    }

    /**
     * Decodes {@code text} with an output buffer of {@code size}, the input ending at {@code split}
     * on the first call, emptying the output on overflow while that lets the decoder go on. While
     * {@code draining}, the output is emptied after each call, and positions in it are not recorded.
     * A single-byte coder's result at a full output is recorded as "full".
     */
    static void decodeOnce(CharsetDecoder decoder, byte[] text, int split, int size, int inKind, int outKind,
            int action) {
        decoder.reset().onMalformedInput(ACTIONS[action]).onUnmappableCharacter(ACTIONS[action]);
        ByteBuffer in = byteInput(inKind, text);
        CharBuffer out = charOutput(outKind, size);
        int end = in.limit();
        in.limit(in.position() + split);
        in.mark();
        out.mark();
        boolean last = split == text.length;
        try {
            for (int step = 0; step < 200; step++) {
                int before = in.position();
                CoderResult result = decoder.decode(in, out, last);
                if (draining) {
                    // Only what was produced, the errors and the input position.
                    for (int i = 0; i < out.position(); i++) {
                        note(out.get(i));
                    }
                    out.clear();
                    out.mark();
                    if (result.isOverflow()) {
                        if (in.position() == before) {
                            break;
                        }
                    } else if (result.isError()) {
                        note(result.toString());
                        note(in.position());
                        in.position(in.position() + result.length());
                        in.mark();
                    } else if (!last) {
                        last = true;
                        in.limit(end);
                    } else {
                        note(in.position());
                        break;
                    }
                    continue;
                }
                boolean full = singleByte && !out.hasRemaining();
                note(full ? "full" : result.toString());
                note(positions(in, out));
                storage(out);
                if (full) {
                    if (out.position() == 0) {
                        break;
                    }
                    out.clear();
                    out.mark();
                } else if (result.isError()) {
                    in.position(in.position() + result.length());
                    in.mark();
                } else if (result.isOverflow()) {
                    if (out.position() == 0 && in.position() == before) {
                        break;
                    }
                    out.clear();
                    out.mark();
                } else if (!last) {
                    last = true;
                    in.limit(end);
                } else {
                    note(decoder.flush(out).toString());
                    break;
                }
            }
        } catch (RuntimeException | Error e) {
            note(e.getClass().getName());
            note(out.position());
        }
    }

    static void encodeOnce(CharsetEncoder encoder, String text, int split, int size, int inKind, int outKind,
            int action) {
        encoder.reset().onMalformedInput(ACTIONS[action]).onUnmappableCharacter(ACTIONS[action]);
        CharBuffer in = charInput(inKind, text);
        ByteBuffer out = byteOutput(outKind, size);
        int end = in.limit();
        in.limit(in.position() + split);
        in.mark();
        out.mark();
        boolean last = split == text.length();
        try {
            for (int step = 0; step < 200; step++) {
                int before = in.position();
                CoderResult result = encoder.encode(in, out, last);
                if (draining) {
                    // Only what was produced, the errors and the input position.
                    for (int i = 0; i < out.position(); i++) {
                        note(out.get(i));
                    }
                    out.clear();
                    out.mark();
                    if (result.isOverflow()) {
                        if (in.position() == before) {
                            break;
                        }
                    } else if (result.isError()) {
                        note(result.toString());
                        note(in.position());
                        in.position(in.position() + result.length());
                        in.mark();
                    } else if (!last) {
                        last = true;
                        in.limit(end);
                    } else {
                        note(in.position());
                        break;
                    }
                    continue;
                }
                boolean full = singleByte && !out.hasRemaining();
                note(full ? "full" : result.toString());
                note(positions(in, out));
                storage(out);
                if (full) {
                    if (out.position() == 0) {
                        break;
                    }
                    out.clear();
                    out.mark();
                } else if (result.isError()) {
                    in.position(in.position() + result.length());
                    in.mark();
                } else if (result.isOverflow()) {
                    if (out.position() == 0 && in.position() == before) {
                        break;
                    }
                    out.clear();
                    out.mark();
                } else if (!last) {
                    last = true;
                    in.limit(end);
                } else {
                    note(encoder.flush(out).toString());
                    break;
                }
            }
        } catch (RuntimeException | Error e) {
            note(e.getClass().getName());
            note(out.position());
        }
    }

    static void decode(CharsetDecoder decoder, byte[] text, int split, int size, int inKind, int outKind,
            int action) {
        cases++;
        if (dump) {
            System.out.print("decode " + Arrays.toString(text) + " split=" + split + " size=" + size
                    + " kinds=" + inKind + "," + outKind + " action=" + action + ":");
        }
        var charset = decoder.charset();
        boolean clean = Arrays.equals(new String(text, charset).getBytes(charset), text);
        boolean roomy = size >= text.length + 3;
        long soFar = hash;
        // Array buffers against a read-only input, which the blocks leave to the loop. Where a
        // JVM's two ways differ, single-byte coders replacing or ignoring, neither is compared.
        if (!singleByte || action == 0) {
            boolean shown = dump;
            dump = false;
            hash = 0;
            decodeOnce(decoder, text, split, size, 1, 0, action);
            long arrays = hash;
            hash = 0;
            decodeOnce(decoder, text, split, size, 5, 0, action);
            if (hash != arrays) {
                differences++;
            }
            dump = shown;
        }
        hash = soFar;
        draining = !clean && !roomy;
        decodeOnce(decoder, text, split, draining ? Math.max(4, size) : size, inKind, outKind, action);
        draining = false;
        if (dump) {
            System.out.println();
        }
    }

    static void encode(CharsetEncoder encoder, String text, int split, int size, int inKind, int outKind,
            int action) {
        cases++;
        if (dump) {
            System.out.print("encode " + Arrays.toString(text.chars().toArray()) + " split=" + split
                    + " size=" + size + " kinds=" + inKind + "," + outKind + " action=" + action + ":");
        }
        var charset = encoder.charset();
        boolean clean = new String(text.getBytes(charset), charset).equals(text);
        boolean roomy = size >= 3 * text.length() + 3;
        long soFar = hash;
        if (!singleByte || action == 0) {
            boolean shown = dump;
            dump = false;
            hash = 0;
            encodeOnce(encoder, text, split, size, 1, 0, action);
            long arrays = hash;
            hash = 0;
            encodeOnce(encoder, text, split, size, 4, 0, action);
            if (hash != arrays) {
                differences++;
            }
            dump = shown;
        }
        hash = soFar;
        draining = !clean && !roomy;
        encodeOnce(encoder, text, split, draining ? Math.max(4, size) : size, inKind, outKind, action);
        draining = false;
        if (dump) {
            System.out.println();
        }
    }

    static final int[] BYTES = { 0x00, 0x41, 0x7F, 0x80, 0x8F, 0x90, 0x9F, 0xA0, 0xA4, 0xBF, 0xC0, 0xC1, 0xC2,
        0xDF, 0xE0, 0xE1, 0xEC, 0xED, 0xEE, 0xEF, 0xF0, 0xF1, 0xF4, 0xF5, 0xFF };
    static final int[] LATER_BYTES = { 0x41, 0x7F, 0x80, 0x8F, 0x90, 0xA0, 0xBF, 0xC0 };
    static final String CHARS = "\0a\u007F\u0080\u00A4\u00FF\u0100\u0152\u07FF\u0800\u20AC\uD7FF"
            + "\uD800\uDBFF\uDC00\uDFFF\uE000\uFFFD\uFFFF";

    static byte[] around(int offset, int tail, byte[] middle) {
        byte[] text = new byte[offset + middle.length + tail];
        for (int i = 0; i < text.length; i++) {
            text[i] = (byte) ('a' + i % 23);
        }
        System.arraycopy(middle, 0, text, offset, middle.length);
        return text;
    }

    static String around(int offset, int tail, String middle) {
        var text = new StringBuilder();
        for (int i = 0; i < offset; i++) {
            text.append((char) ('a' + i % 23));
        }
        text.append(middle);
        for (int i = 0; i < tail; i++) {
            text.append((char) ('A' + i % 23));
        }
        return text.toString();
    }

    /** Every sequence of up to four bytes at the edges of the ranges, each placed in one way. */
    static void byteSequences(String name) {
        var decoder = Charset.forName(name).newDecoder();
        for (int length = 1; length <= 4; length++) {
            int total = 1;
            for (int k = 0; k < length; k++) {
                total *= k < 2 ? BYTES.length : LATER_BYTES.length;
            }
            // The single-byte charsets look at one byte at a time.
            int step = name.equals("UTF-8") || length < 3 ? stride : stride * 17;
            for (int index = 0; index < total; index += step) {
                byte[] sequence = new byte[length];
                int rest = index;
                for (int k = 0; k < length; k++) {
                    int[] from = k < 2 ? BYTES : LATER_BYTES;
                    sequence[k] = (byte) from[rest % from.length];
                    rest /= from.length;
                }
                int n = index / step;
                int offset = OFFSETS[n % OFFSETS.length];
                byte[] text = around(offset, n % 5 == 0 ? 0 : n % 37, sequence);
                int size = n % 3 == 0 ? text.length + 2 : Math.max(0, offset + n % 7 - 2);
                int split = n % 4 == 0 ? offset + n % (length + 1) : text.length;
                decode(decoder, text, split, size, n % BYTE_KINDS, n / 7 % CHAR_OUT_KINDS, n % 3);
            }
            group(name + " bytes " + length);
        }
    }

    static final byte[][] MIDDLES = {
        {}, { 'x' }, { (byte) 0xC3, (byte) 0xA9 }, { (byte) 0xE2, (byte) 0x82, (byte) 0xAC },
        { (byte) 0xF0, (byte) 0x9F, (byte) 0x98, (byte) 0x80 }, { (byte) 0x80 }, { (byte) 0xC3 },
        { (byte) 0xE2, (byte) 0x82 }, { (byte) 0xF0, (byte) 0x9F, (byte) 0x98 },
        { (byte) 0xED, (byte) 0xA0, (byte) 0x80 }, { (byte) 0xC3, 'x' }, { (byte) 0xA4 },
        { (byte) 0xCE, (byte) 0xB1, (byte) 0xCE, (byte) 0xB2, ' ', (byte) 0xE4, (byte) 0xB8, (byte) 0xAD },
    };

    /** Every split of the input and every output size, for text around a block's edges. */
    static void byteEdges(String name) {
        var decoder = Charset.forName(name).newDecoder();
        int n = 0;
        for (byte[] middle : MIDDLES) {
            for (int offset : new int[] { 0, 1, 15, 16, 17, 32, 33 }) {
                byte[] text = around(offset, 18, middle);
                for (int size = 0; size <= text.length + 3; size += stride) {
                    decode(decoder, text, text.length, size, n % BYTE_KINDS, n / 7 % CHAR_OUT_KINDS, n % 3);
                    decode(decoder, text, text.length, size, 0, 0, n % 3);
                    n++;
                }
                for (int split = 0; split <= text.length; split += stride) {
                    decode(decoder, text, split, text.length + 3, n % BYTE_KINDS, n / 7 % CHAR_OUT_KINDS, n % 3);
                    decode(decoder, text, split, offset + 1, 1, 1, n % 3);
                    n++;
                }
            }
        }
        group(name + " byte edges");
        for (int inKind = 0; inKind < BYTE_KINDS; inKind++) {
            for (int outKind = 0; outKind < CHAR_OUT_KINDS; outKind++) {
                for (byte[] middle : MIDDLES) {
                    byte[] text = around(17, 18, middle);
                    for (int action = 0; action < 3; action += stride) {
                        decode(decoder, text, text.length, 64, inKind, outKind, action);
                        decode(decoder, text, 18, 17, inKind, outKind, action);
                    }
                }
            }
        }
        group(name + " byte kinds");
    }

    static void charSequences(String name) {
        var encoder = Charset.forName(name).newEncoder();
        for (int length = 1; length <= 3; length++) {
            int total = (int) Math.pow(CHARS.length(), length);
            for (int index = 0; index < total; index += stride) {
                var sequence = new StringBuilder();
                int rest = index;
                for (int k = 0; k < length; k++) {
                    sequence.append(CHARS.charAt(rest % CHARS.length()));
                    rest /= CHARS.length();
                }
                int n = index / stride;
                int offset = OFFSETS[n % OFFSETS.length];
                String text = around(offset, n % 5 == 0 ? 0 : n % 37, sequence.toString());
                int size = n % 3 == 0 ? 3 * text.length() + 2 : Math.max(0, offset + n % 9 - 2);
                int split = n % 4 == 0 ? offset + n % (length + 1) : text.length();
                encode(encoder, text, split, size, n % CHAR_IN_KINDS, n / 10 % BYTE_OUT_KINDS, n % 3);
            }
            group(name + " chars " + length);
        }
    }

    static final String[] CHAR_MIDDLES = {
        "", "x", "\u00E9", "\u20AC", "\uD83D\uDE00", "\uD83D", "\uDE00", "\uD83Dx", "\uDE00\uD83D",
        "\u03B1\u03B2 \u4E2D", "\u00A4\u0152", "\uD800\uD800\uDC00",
    };

    static void charEdges(String name) {
        var encoder = Charset.forName(name).newEncoder();
        int n = 0;
        for (String middle : CHAR_MIDDLES) {
            for (int offset : new int[] { 0, 1, 15, 16, 17, 32, 33 }) {
                String text = around(offset, 18, middle);
                int most = offset + 18 + 3 * middle.length();
                for (int size = 0; size <= most + 3; size += stride) {
                    encode(encoder, text, text.length(), size, n % CHAR_IN_KINDS, n / 10 % BYTE_OUT_KINDS, n % 3);
                    encode(encoder, text, text.length(), size, 0, 0, n % 3);
                    n++;
                }
                for (int split = 0; split <= text.length(); split += stride) {
                    encode(encoder, text, split, most + 3, n % CHAR_IN_KINDS, n / 10 % BYTE_OUT_KINDS, n % 3);
                    encode(encoder, text, split, offset + 1, 1, 1, n % 3);
                    n++;
                }
            }
        }
        group(name + " char edges");
        for (int inKind = 0; inKind < CHAR_IN_KINDS; inKind++) {
            for (int outKind = 0; outKind < BYTE_OUT_KINDS; outKind++) {
                for (String middle : CHAR_MIDDLES) {
                    String text = around(17, 18, middle);
                    for (int action = 0; action < 3; action += stride) {
                        encode(encoder, text, text.length(), 96, inKind, outKind, action);
                        encode(encoder, text, 18, 17, inKind, outKind, action);
                    }
                }
            }
        }
        group(name + " char kinds");
    }

    /** Replacements longer than one, and the methods that make their own buffers. */
    static void others(String name) throws Exception {
        var charset = Charset.forName(name);
        for (byte[] middle : MIDDLES) {
            byte[] text = around(17, 20, middle);
            note(charset.decode(ByteBuffer.wrap(text)).toString());
            note(new String(text, charset));
        }
        for (String middle : CHAR_MIDDLES) {
            String text = around(17, 20, middle);
            for (int kind = 0; kind < CHAR_IN_KINDS; kind++) {
                storage(charset.encode(charInput(kind, text)));
            }
            var encoder = charset.newEncoder();
            note(Boolean.toString(encoder.canEncode(text)));
            try {
                storage(encoder.encode(CharBuffer.wrap(text.toCharArray())));
            } catch (java.nio.charset.CharacterCodingException e) {
                note(e.toString());
            }
        }
        var encoder = charset.newEncoder().onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE).replaceWith(new byte[] { '?' });
        storage(encoder.encode(CharBuffer.wrap(around(33, 33, "\uDE00").toCharArray())));
        group(name + " others");
    }

    public static void main(String[] args) throws Exception {
        dump = args.length > 0;
        // Collecting at every allocation is slow, so a stressed run takes fewer cases.
        stride = System.getenv("JRT_GC_STRESS") == null ? 1 : 29;
        for (String name : NAMES) {
            singleByte = !name.equals("UTF-8");
            byteSequences(name);
            byteEdges(name);
            charSequences(name);
            charEdges(name);
            others(name);
        }
    }
}
