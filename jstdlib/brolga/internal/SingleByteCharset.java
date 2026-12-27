package brolga.internal;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;

/**
 * US-ASCII, ISO-8859-1 and ISO-8859-15: each byte up to {@code max} is one char, of the same value
 * except that ISO-8859-15 maps eight bytes to other chars. It lives here and not in
 * {@code java.nio.charset} so the locale code can use it without loading the charset registry.
 */
public final class SingleByteCharset extends Charset {
    /** ISO-8859-15, the codeset of the {@code en_US.ISO-8859-15} locale. */
    public static final SingleByteCharset ISO_8859_15 = new SingleByteCharset("ISO-8859-15",
        new String[] { "8859_15", "923", "IBM-923", "IBM923", "ISO-8859-15", "ISO8859-15", "ISO8859_15",
            "ISO8859_15_FDIS", "ISO_8859-15", "L9", "LATIN0", "LATIN9", "Latin-9", "cp923", "csISO885915",
            "csISOlatin0", "csISOlatin9" }, 0xFF, true);

    private final int max;
    private final boolean latin9;

    private SingleByteCharset(String name, String[] aliases, int max, boolean latin9) {
        super(name, aliases);
        this.max = max;
        this.latin9 = latin9;
    }

    public static SingleByteCharset ascii() {
        return new SingleByteCharset("US-ASCII", new String[] { "646", "ANSI_X3.4-1968", "ANSI_X3.4-1986",
            "ASCII", "IBM367", "ISO646-US", "ISO_646.irv:1991", "ascii7", "cp367", "csASCII", "iso-ir-6",
            "iso_646.irv:1983", "us" }, 0x7F, false);
    }

    public static SingleByteCharset latin1() {
        return new SingleByteCharset("ISO-8859-1", new String[] { "819", "8859_1", "IBM-819", "IBM819",
            "ISO8859-1", "ISO8859_1", "ISO_8859-1", "ISO_8859-1:1987", "ISO_8859_1", "cp819", "csISOLatin1",
            "iso-ir-100", "l1", "latin1" }, 0xFF, false);
    }

    /** The char ISO-8859-15 maps {@code b} (0 to 255) to. */
    public static char latin9Char(int b) {
        return switch (b) {
            case 0xA4 -> '€';
            case 0xA6 -> 'Š';
            case 0xA8 -> 'š';
            case 0xB4 -> 'Ž';
            case 0xB8 -> 'ž';
            case 0xBC -> 'Œ';
            case 0xBD -> 'œ';
            case 0xBE -> 'Ÿ';
            default -> (char) b;
        };
    }

    /** The byte that encodes {@code c} in ISO-8859-15, or -1 when it has none. */
    public static int latin9Byte(char c) {
        return switch (c) {
            case '€' -> 0xA4;
            case 'Š' -> 0xA6;
            case 'š' -> 0xA8;
            case 'Ž' -> 0xB4;
            case 'ž' -> 0xB8;
            case 'Œ' -> 0xBC;
            case 'œ' -> 0xBD;
            case 'Ÿ' -> 0xBE;
            case 0xA4, 0xA6, 0xA8, 0xB4, 0xB8, 0xBC, 0xBD, 0xBE -> -1;
            default -> c <= 0xFF ? c : -1;
        };
    }

    /** Each charset holds itself and US-ASCII, and no other. */
    @Override
    public boolean contains(Charset cs) {
        return cs == this || cs instanceof SingleByteCharset other && other.max == 0x7F;
    }

    @Override
    public CharsetDecoder newDecoder() {
        return new Decoder(this);
    }

    @Override
    public CharsetEncoder newEncoder() {
        return new Encoder(this);
    }

    private final class Decoder extends CharsetDecoder {
        Decoder(Charset cs) {
            super(cs, 1.0f, 1.0f);
        }

        @Override
        protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
            // Between heap buffers the leading bytes that are chars of their values go in one step.
            in.__jrtDecodeRun(out, latin9 ? 0x80 : max + 1);
            while (in.hasRemaining()) {
                int pos = in.position();
                int b = in.get(pos) & 0xFF;
                if (b > max) {
                    return CoderResult.malformedForLength(1);
                }
                if (!out.hasRemaining()) {
                    return CoderResult.OVERFLOW;
                }
                out.put(latin9 ? latin9Char(b) : (char) b);
                in.position(pos + 1);
            }
            return CoderResult.UNDERFLOW;
        }
    }

    private final class Encoder extends CharsetEncoder {
        Encoder(Charset cs) {
            super(cs, 1.0f, 1.0f);
        }

        /** Every byte is a char of ISO-8859-1, so anything passes; by probe, null does too. */
        @Override
        public boolean isLegalReplacement(byte[] repl) {
            return max == 0xFF && !latin9 || super.isLegalReplacement(repl);
        }

        @Override
        protected CoderResult encodeLoop(CharBuffer in, ByteBuffer out) {
            in.__jrtEncodeRun(out, latin9 ? 0x80 : max + 1);
            while (in.hasRemaining()) {
                int pos = in.position();
                char c = in.get(pos);
                int b = latin9 ? latin9Byte(c) : c <= max ? c : -1;
                if (b < 0) {
                    if (Character.isHighSurrogate(c)) {
                        if (in.remaining() < 2) {
                            return CoderResult.UNDERFLOW;
                        }
                        return Character.isLowSurrogate(in.get(pos + 1))
                                ? CoderResult.unmappableForLength(2)
                                : CoderResult.malformedForLength(1);
                    }
                    return Character.isLowSurrogate(c)
                            ? CoderResult.malformedForLength(1)
                            : CoderResult.unmappableForLength(1);
                }
                if (!out.hasRemaining()) {
                    return CoderResult.OVERFLOW;
                }
                out.put((byte) b);
                in.position(pos + 1);
            }
            return CoderResult.UNDERFLOW;
        }
    }
}
