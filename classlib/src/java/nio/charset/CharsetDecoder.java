/*
 *  Copyright 2015 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TCharsetDecoder to java.nio.charset.CharsetDecoder,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio.charset;

import java.util.Arrays;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;

public abstract class CharsetDecoder {
    // brolgac: the states carry the names the JVM's IllegalStateException messages use.
    private static final int INIT = 0;
    private static final int IN_PROGRESS = 1;
    private static final int END = 2;
    private static final int FLUSH = 3;
    private static final String[] STATE_WORDS = { "RESET", "CODING", "CODING_END", "FLUSHED" };
    private Charset charset;
    private float averageCharsPerByte;
    private float maxCharsPerByte;
    private String replacement = "\uFFFD";
    private CodingErrorAction malformedAction = CodingErrorAction.REPORT;
    private CodingErrorAction unmappableAction = CodingErrorAction.REPORT;
    private int state;

    @SuppressWarnings("this-escape")
    protected CharsetDecoder(Charset cs, float averageCharsPerByte, float maxCharsPerByte) {
        if (averageCharsPerByte <= 0) {
            throw new IllegalArgumentException("averageCharsPerByte must be positive. Actual value is "
                    + averageCharsPerByte);
        }
        if (maxCharsPerByte <= 0) {
            throw new IllegalArgumentException("maxCharsPerByte must be positive. Actual value is "
                    + maxCharsPerByte);
        }
        this.charset = cs;
        this.averageCharsPerByte = averageCharsPerByte;
        this.maxCharsPerByte = maxCharsPerByte;
        // By probe, a new decoder sets its replacement as a caller does: a maximum below one is refused,
        // and implReplaceWith is told (fixture Charsets).
        replaceWith(replacement);
    }

    public final Charset charset() {
        return charset;
    }

    public final String replacement() {
        return replacement;
    }

    public final CharsetDecoder replaceWith(String newReplacement) {
        if (newReplacement == null) {
            throw new IllegalArgumentException("Null replacement");
        }
        if (newReplacement.isEmpty()) {
            throw new IllegalArgumentException("Empty replacement");
        }
        if (newReplacement.length() > maxCharsPerByte) {
            throw new IllegalArgumentException("Replacement too long");
        }
        this.replacement = newReplacement;
        implReplaceWith(newReplacement);
        return this;
    }

    protected void implReplaceWith(@SuppressWarnings("unused") String newReplacement) {
    }

    public CodingErrorAction malformedInputAction() {
        return malformedAction;
    }

    public final CharsetDecoder onMalformedInput(CodingErrorAction newAction) {
        if (newAction == null) {
            throw new IllegalArgumentException("newAction must be non-null");
        }
        this.malformedAction = newAction;
        implOnMalformedInput(newAction);
        return this;
    }

    protected void implOnMalformedInput(@SuppressWarnings("unused") CodingErrorAction newAction) {
    }

    public CodingErrorAction unmappableCharacterAction() {
        return unmappableAction;
    }

    public final CharsetDecoder onUnmappableCharacter(CodingErrorAction newAction) {
        if (newAction == null) {
            throw new IllegalArgumentException("newAction must be non-null");
        }
        this.unmappableAction = newAction;
        implOnUnmappableCharacter(newAction);
        return this;
    }

    protected void implOnUnmappableCharacter(@SuppressWarnings("unused") CodingErrorAction newAction) {
    }

    public final float averageCharsPerByte() {
        return averageCharsPerByte;
    }

    public final float maxCharsPerByte() {
        return maxCharsPerByte;
    }

    public final CoderResult decode(ByteBuffer in, CharBuffer out, boolean endOfInput) {
        if (state == END && !endOfInput || state == FLUSH) {
            throw illegalTransition(endOfInput ? END : IN_PROGRESS);
        }
        state = !endOfInput ? IN_PROGRESS : END;
        while (true) {
            CoderResult result;
            try {
                result = decodeLoop(in, out);
            } catch (RuntimeException e) {
                throw new CoderMalfunctionError(e);
            }
            if (result.isOverflow()) {
                return result;
            } else if (result.isUnderflow()) {
                // brolgac: bytes left at the end of input are one malformed sequence.
                if (!endOfInput || !in.hasRemaining()) {
                    return result;
                }
                result = CoderResult.malformedForLength(in.remaining());
            }
            if (result.isMalformed()) {
                if (malformedAction == CodingErrorAction.REPORT) {
                    return result;
                }
                if (malformedAction == CodingErrorAction.REPLACE) {
                    if (out.remaining() < replacement.length()) {
                        return CoderResult.OVERFLOW;
                    }
                    out.put(replacement);
                }
                in.position(in.position() + result.length());
            } else if (result.isUnmappable()) {
                if (unmappableAction == CodingErrorAction.REPORT) {
                    return result;
                }
                if (unmappableAction == CodingErrorAction.REPLACE) {
                    if (out.remaining() < replacement.length()) {
                        return CoderResult.OVERFLOW;
                    }
                    out.put(replacement);
                }
                in.position(in.position() + result.length());
            }
        }
    }

    public final CoderResult flush(CharBuffer out) {
        if (state != FLUSH && state != END) {
            throw illegalTransition(FLUSH);
        }
        CoderResult result = implFlush(out);
        if (result.isUnderflow()) {
            state = FLUSH;
        }
        return result;
    }

    public final CharsetDecoder reset() {
        state = INIT;
        implReset();
        return this;
    }

    public final CharBuffer decode(ByteBuffer in) throws CharacterCodingException {
        if (!in.hasRemaining()) {
            return CharBuffer.allocate(0);
        }
        reset();
        CharBuffer out = CharBuffer.allocate((int) (in.remaining() * averageCharsPerByte));
        CoderResult result;
        while (true) {
            result = decode(in, out, true);
            if (result.isUnderflow()) {
                break;
            } else if (result.isOverflow()) {
                out = expand(out);
            } else {
                result.throwException();
            }
        }
        while (true) {
            result = flush(out);
            if (result.isUnderflow()) {
                break;
            } else if (result.isOverflow()) {
                out = expand(out);
            } else {
                result.throwException();
            }
        }
        out.flip();
        return out;
    }

    public boolean isAutoDetecting() {
        return false;
    }

    public boolean isCharsetDetected() {
        throw new UnsupportedOperationException();
    }

    public Charset detectedCharset() {
        throw new UnsupportedOperationException();
    }

    private CharBuffer expand(CharBuffer buffer) {
        char[] array = buffer.array();
        // brolgac: doubling stops at the longest array there is, where plain doubling would wrap
        // around to a negative length.
        if (array.length == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Required length exceeds implementation limit");
        }
        array = Arrays.copyOf(array, array.length >= 1 << 30 ? Integer.MAX_VALUE : Math.max(8, array.length * 2));
        CharBuffer result = CharBuffer.wrap(array);
        result.position(buffer.position());
        return result;
    }

    private IllegalStateException illegalTransition(int newState) {
        return new IllegalStateException(
                "Current state = " + STATE_WORDS[state] + ", new state = " + STATE_WORDS[newState]);
    }

    protected abstract CoderResult decodeLoop(ByteBuffer in, CharBuffer out);

    protected CoderResult implFlush(@SuppressWarnings("unused") CharBuffer out) {
        return CoderResult.UNDERFLOW;
    }

    protected void implReset() {
    }
}
