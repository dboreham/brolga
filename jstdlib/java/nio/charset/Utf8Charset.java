package java.nio.charset;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;

/**
 * UTF-8. The decoder replaces a malformed sequence as the longest prefix that a well-formed
 * sequence could start with, except that an encoded surrogate counts as one three-byte sequence.
 */
final class Utf8Charset extends Charset {
    Utf8Charset() {
        super("UTF-8", new String[] { "UTF8", "unicode-1-1-utf-8" });
    }

    @Override
    public boolean contains(Charset cs) {
        return true;
    }

    @Override
    public CharsetDecoder newDecoder() {
        return new Decoder(this);
    }

    @Override
    public CharsetEncoder newEncoder() {
        return new Encoder(this);
    }

    private static final class Decoder extends CharsetDecoder {
        Decoder(Charset cs) {
            super(cs, 1.0f, 1.0f);
        }

        @Override
        protected CoderResult decodeLoop(ByteBuffer in, CharBuffer out) {
            // Between heap buffers the runtime takes the well-formed text in one step, and stops
            // where the loop returns at once.
            in.__jrtDecodeUtf8(out);
            while (in.hasRemaining()) {
                int pos = in.position();
                int b0 = in.get(pos) & 0xFF;
                if (b0 < 0x80) {
                    if (!out.hasRemaining()) {
                        return CoderResult.OVERFLOW;
                    }
                    out.put((char) b0);
                    in.position(pos + 1);
                    continue;
                }
                int need;
                int min = 0x80;
                int max = 0xBF;
                if (b0 >= 0xC2 && b0 <= 0xDF) {
                    need = 1;
                } else if (b0 >= 0xE0 && b0 <= 0xEF) {
                    need = 2;
                    if (b0 == 0xE0) {
                        min = 0xA0;
                    }
                } else if (b0 >= 0xF0 && b0 <= 0xF4) {
                    need = 3;
                    if (b0 == 0xF0) {
                        min = 0x90;
                    } else if (b0 == 0xF4) {
                        max = 0x8F;
                    }
                } else {
                    return CoderResult.malformedForLength(1);
                }
                int available = in.limit() - pos - 1;
                int codePoint = b0 & (0x3F >> need);
                for (int k = 0; k < need; ++k) {
                    if (k == available) {
                        return CoderResult.UNDERFLOW;
                    }
                    int b = in.get(pos + 1 + k) & 0xFF;
                    if (b < (k == 0 ? min : 0x80) || b > (k == 0 ? max : 0xBF)) {
                        return CoderResult.malformedForLength(k + 1);
                    }
                    codePoint = codePoint << 6 | b & 0x3F;
                }
                if (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
                    return CoderResult.malformedForLength(3);
                }
                if (out.remaining() < Character.charCount(codePoint)) {
                    return CoderResult.OVERFLOW;
                }
                if (codePoint < Character.MIN_SUPPLEMENTARY_CODE_POINT) {
                    out.put((char) codePoint);
                } else {
                    out.put(Character.highSurrogate(codePoint));
                    out.put(Character.lowSurrogate(codePoint));
                }
                in.position(pos + 1 + need);
            }
            return CoderResult.UNDERFLOW;
        }
    }

    private static final class Encoder extends CharsetEncoder {
        Encoder(Charset cs) {
            super(cs, 1.1f, 3.0f);
        }

        @Override
        protected CoderResult encodeLoop(CharBuffer in, ByteBuffer out) {
            // As in the decoder.
            in.__jrtEncodeRun(out, 0);
            // The loop asks for positions and limits, not hasRemaining, which stays a call.
            int pos;
            while ((pos = in.position()) < in.limit()) {
                int codePoint = in.get(pos);
                int used = 1;
                if (Character.isSurrogate((char) codePoint)) {
                    if (Character.isLowSurrogate((char) codePoint)) {
                        return CoderResult.malformedForLength(1);
                    }
                    if (in.remaining() < 2) {
                        return CoderResult.UNDERFLOW;
                    }
                    char low = in.get(pos + 1);
                    if (!Character.isLowSurrogate(low)) {
                        return CoderResult.malformedForLength(1);
                    }
                    codePoint = Character.toCodePoint((char) codePoint, low);
                    used = 2;
                }
                int size = codePoint < 0x80 ? 1 : codePoint < 0x800 ? 2 : codePoint < 0x10000 ? 3 : 4;
                if (out.remaining() < size) {
                    return CoderResult.OVERFLOW;
                }
                if (size == 1) {
                    out.put((byte) codePoint);
                } else {
                    // The first byte has the top bits under 'size' ones; the rest take six each.
                    out.put((byte) (0xF00 >> size | codePoint >> 6 * (size - 1)));
                    if (size == 4) {
                        out.put((byte) (0x80 | codePoint >> 12 & 0x3F));
                    }
                    if (size >= 3) {
                        out.put((byte) (0x80 | codePoint >> 6 & 0x3F));
                    }
                    out.put((byte) (0x80 | codePoint & 0x3F));
                }
                in.position(pos + used);
            }
            return CoderResult.UNDERFLOW;
        }
    }
}
