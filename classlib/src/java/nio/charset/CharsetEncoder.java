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
 *  Changed by the brolgac project: renamed from TeaVM's TCharsetEncoder to java.nio.charset.CharsetEncoder,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio.charset;

import java.util.Arrays;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;

public abstract class CharsetEncoder {
    // brolgac: the states carry the names the JVM's IllegalStateException messages use.
    private static final int INIT = 0;
    private static final int ONGOING = 1;
    private static final int END = 2;
    private static final int FLUSH = 3;
    private static final String[] STATE_WORDS = { "RESET", "CODING", "CODING_END", "FLUSHED" };
    private Charset charset;
    private byte[] replacement;
    private float averageBytesPerChar;
    private float maxBytesPerChar;
    private CodingErrorAction malformedAction = CodingErrorAction.REPORT;
    private CodingErrorAction unmappableAction = CodingErrorAction.REPORT;
    private int status;
    /** Reads replacements back; made at the first check. */
    private CharsetDecoder replacementReader;

    protected CharsetEncoder(Charset cs, float averageBytesPerChar, float maxBytesPerChar, byte[] replacement) {
        if (averageBytesPerChar <= 0) {
            throw new IllegalArgumentException("Non-positive averageBytesPerChar");
        }
        if (maxBytesPerChar <= 0) {
            throw new IllegalArgumentException("Non-positive maxBytesPerChar");
        }
        if (averageBytesPerChar > maxBytesPerChar) {
            throw new IllegalArgumentException("averageBytesPerChar exceeds maxBytesPerChar");
        }
        this.charset = cs;
        this.averageBytesPerChar = averageBytesPerChar;
        this.maxBytesPerChar = maxBytesPerChar;
        checkReplacementSize(replacement);
        this.replacement = replacement.clone();
    }

    protected CharsetEncoder(Charset cs, float averageBytesPerChar, float maxBytesPerChar) {
        this(cs, averageBytesPerChar, maxBytesPerChar, new byte[] { (byte) '?' });
    }

    public final Charset charset() {
        return charset;
    }

    public final byte[] replacement() {
        return replacement.clone();
    }

    public final CharsetEncoder replaceWith(byte[] newReplacement) {
        checkReplacement(newReplacement);
        this.replacement = newReplacement.clone();
        implReplaceWith(newReplacement);
        return this;
    }

    private void checkReplacement(byte[] replacement) {
        checkReplacementSize(replacement);
        if (!isLegalReplacement(replacement)) {
            throw new IllegalArgumentException("Illegal replacement");
        }
    }

    private void checkReplacementSize(byte[] replacement) {
        if (replacement == null) {
            throw new IllegalArgumentException("Null replacement");
        }
        if (replacement.length == 0) {
            throw new IllegalArgumentException("Empty replacement");
        }
        if (replacement.length > maxBytesPerChar) {
            throw new IllegalArgumentException("Replacement too long");
        }
    }

    public boolean isLegalReplacement(byte[] repl) {
        CharsetDecoder reader = replacementReader();
        ByteBuffer bytes = ByteBuffer.wrap(repl);
        CharBuffer room = CharBuffer.allocate((int) (bytes.remaining() * reader.maxCharsPerByte()));
        // By probe, one decode call and no flush: room that runs out says nothing against the bytes.
        return !reader.decode(bytes, room, true).isError();
    }

    /** A decoder ready for the next check. By probe, one is reset when used again, and not when new. */
    private CharsetDecoder replacementReader() {
        if (replacementReader != null) {
            return replacementReader.reset();
        }
        CharsetDecoder made = charset.newDecoder();
        made.onMalformedInput(CodingErrorAction.REPORT);
        made.onUnmappableCharacter(CodingErrorAction.REPORT);
        // Kept only when set up: after a failure above, the next check makes another.
        replacementReader = made;
        return made;
    }

    private IllegalStateException illegalTransition(int newState) {
        return new IllegalStateException(
                "Current state = " + STATE_WORDS[status] + ", new state = " + STATE_WORDS[newState]);
    }

    protected void implReplaceWith(@SuppressWarnings("unused") byte[] newReplacement) {
    }

    public CodingErrorAction malformedInputAction() {
        return malformedAction;
    }

    public final CharsetEncoder onMalformedInput(CodingErrorAction newAction) {
        if (newAction == null) {
            throw new IllegalArgumentException("Action must be non-null");
        }
        malformedAction = newAction;
        implOnMalformedInput(newAction);
        return this;
    }

    protected void implOnMalformedInput(@SuppressWarnings("unused") CodingErrorAction newAction) {
    }

    public CodingErrorAction unmappableCharacterAction() {
        return unmappableAction;
    }

    public final CharsetEncoder onUnmappableCharacter(CodingErrorAction newAction) {
        if (newAction == null) {
            throw new IllegalArgumentException("Action must be non-null");
        }
        unmappableAction = newAction;
        implOnUnmappableCharacter(newAction);
        return this;
    }

    protected void implOnUnmappableCharacter(@SuppressWarnings("unused") CodingErrorAction newAction) {
    }

    public final float averageBytesPerChar() {
        return averageBytesPerChar;
    }

    public final float maxBytesPerChar() {
        return maxBytesPerChar;
    }

    public final CoderResult encode(CharBuffer in, ByteBuffer out, boolean endOfInput) {
        if (status == FLUSH || !endOfInput && status == END) {
            throw illegalTransition(endOfInput ? END : ONGOING);
        }

        status = endOfInput ? END : ONGOING;
        CoderResult result;
        while (true) {
            try {
                result = encodeLoop(in, out);
            } catch (RuntimeException e) {
                throw new CoderMalfunctionError(e);
            }
            if (result.isUnderflow()) {
                if (endOfInput) {
                    int remaining = in.remaining();
                    if (remaining > 0) {
                        result = CoderResult.malformedForLength(remaining);
                    } else {
                        return result;
                    }
                } else {
                    return result;
                }
            } else if (result.isOverflow()) {
                return result;
            }
            CodingErrorAction action = result.isUnmappable() ? unmappableAction : malformedAction;
            if (action == CodingErrorAction.REPLACE) {
                if (out.remaining() < replacement.length) {
                    return CoderResult.OVERFLOW;
                }
                out.put(replacement);
            } else {
                if (action != CodingErrorAction.IGNORE) {
                    return result;
                }
            }
            in.position(in.position() + result.length());
        }
    }

    public final ByteBuffer encode(CharBuffer in) throws CharacterCodingException {
        if (!in.hasRemaining()) {
            return ByteBuffer.allocate(0);
        }
        reset();
        ByteBuffer output = ByteBuffer.allocate((int) (in.remaining() * averageBytesPerChar));

        CoderResult result;
        while (true) {
            result = encode(in, output, false);
            if (result == CoderResult.UNDERFLOW) {
                break;
            } else if (result == CoderResult.OVERFLOW) {
                output = allocateMore(output);
                continue;
            }
            if (result.isError()) {
                result.throwException();
            }
        }

        // brolgac: the replacement for input left over at the end may need more room too.
        while (true) {
            result = encode(in, output, true);
            if (result.isUnderflow()) {
                break;
            } else if (result.isOverflow()) {
                output = allocateMore(output);
            } else {
                result.throwException();
            }
        }

        while (true) {
            result = flush(output);
            if (result.isUnderflow()) {
                break;
            } else if (result.isOverflow()) {
                output = allocateMore(output);
            } else {
                result.throwException();
            }
        }
        output.flip();
        return output;
    }

    protected abstract CoderResult encodeLoop(CharBuffer in, ByteBuffer out);

    public boolean canEncode(char c) {
        return implCanEncode(CharBuffer.wrap(new char[] { c }));
    }

    private boolean implCanEncode(CharBuffer cb) {
        if (status != FLUSH && status != INIT) {
            throw new IllegalStateException("Current state = " + STATE_WORDS[status]);
        }
        CodingErrorAction malformBak = malformedAction;
        CodingErrorAction unmapBak = unmappableAction;
        onMalformedInput(CodingErrorAction.REPORT);
        onUnmappableCharacter(CodingErrorAction.REPORT);
        boolean result = true;
        try {
            encode(cb);
        } catch (CharacterCodingException e) {
            result = false;
        }
        onMalformedInput(malformBak);
        onUnmappableCharacter(unmapBak);
        reset();
        return result;
    }

    public boolean canEncode(CharSequence sequence) {
        CharBuffer cb;
        if (sequence instanceof CharBuffer) {
            cb = ((CharBuffer) sequence).duplicate();
        } else {
            cb = CharBuffer.wrap(sequence);
        }
        return implCanEncode(cb);
    }

    private ByteBuffer allocateMore(ByteBuffer buffer) {
        byte[] array = buffer.array();
        // brolgac: doubling stops at the longest array there is, where plain doubling would wrap
        // around to a negative length.
        if (array.length == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Required length exceeds implementation limit");
        }
        array = Arrays.copyOf(array, array.length >= 1 << 30 ? Integer.MAX_VALUE : Math.max(8, array.length * 2));
        ByteBuffer result = ByteBuffer.wrap(array);
        result.position(buffer.position());
        return result;
    }

    public final CoderResult flush(ByteBuffer out) {
        if (status != END && status != FLUSH) {
            throw illegalTransition(FLUSH);
        }
        CoderResult result = implFlush(out);
        if (result == CoderResult.UNDERFLOW) {
            status = FLUSH;
        }
        return result;
    }

    protected CoderResult implFlush(@SuppressWarnings("unused") ByteBuffer out) {
        return CoderResult.UNDERFLOW;
    }

    public final CharsetEncoder reset() {
        status = INIT;
        implReset();
        return this;
    }

    protected void implReset() {
    }
}
