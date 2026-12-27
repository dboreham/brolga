/*
 *  Copyright 2013 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TString to java.lang.String,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.lang.constant.ConstantDesc;
import java.lang.constant.Constable;
import java.io.Serializable;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Spliterator;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/*
 * brolgac: the runtime owns a string's layout. Its UTF-16 units follow the object header
 * inline (`JrtStringHeader`), so String declares no fields, and the runtime allocates every
 * string. The compiler turns `new String(...)` into a call of the private static `__jrtNew`
 * factory with the same parameters; the constructors' bodies never run. Native methods are
 * runtime functions that the compiler binds by name.
 */
public final class String implements Serializable, Comparable<String>, CharSequence,
        Constable, ConstantDesc {
    public static final Comparator<String> CASE_INSENSITIVE_ORDER = (o1, o2) -> o1.compareToIgnoreCase(o2);

    public String() {
    }

    private static String __jrtNew() {
        return fromChars(new char[0], 0, 0);
    }

    public String(String original) {
    }

    private static String __jrtNew(String original) {
        return fromChars(original.toCharArray(), 0, original.length());
    }

    public String(char[] value) {
    }

    private static String __jrtNew(char[] value) {
        return fromChars(value, 0, value.length);
    }

    public String(char[] value, int offset, int count) {
    }

    private static String __jrtNew(char[] value, int offset, int count) {
        checkSpan(offset, count, value.length);
        return fromChars(value, offset, count);
    }

    public String(int[] codePoints, int offset, int count) {
    }

    private static String __jrtNew(int[] codePoints, int offset, int count) {
        checkSpan(offset, count, codePoints.length);
        int length = 0;
        for (int i = 0; i < count; ++i) {
            int codePoint = codePoints[offset + i];
            if (Character.isBmpCodePoint(codePoint)) {
                length++;
            } else if (Character.isValidCodePoint(codePoint)) {
                length += 2;
            } else {
                throw new IllegalArgumentException(Integer.toString(codePoint));
            }
        }
        var characters = new char[length];
        int charCount = 0;
        for (int i = 0; i < count; ++i) {
            charCount += Character.toChars(codePoints[offset + i], characters, charCount);
        }
        return fromChars(characters, 0, length);
    }

    @Deprecated
    public String(byte[] ascii, int hibyte, int offset, int count) {
    }

    private static String __jrtNew(byte[] ascii, int hibyte, int offset, int count) {
        checkSpan(offset, count, ascii.length);
        var characters = new char[count];
        int high = (hibyte & 0xFF) << 8;
        for (int i = 0; i < count; ++i) {
            characters[i] = (char) (high | ascii[offset + i] & 0xFF);
        }
        return fromChars(characters, 0, count);
    }

    @Deprecated
    public String(byte[] ascii, int hibyte) {
    }

    private static String __jrtNew(byte[] ascii, int hibyte) {
        return __jrtNew(ascii, hibyte, 0, ascii.length);
    }

    public String(byte[] bytes, int offset, int length, String charsetName) throws UnsupportedEncodingException {
    }

    private static String __jrtNew(byte[] bytes, int offset, int length, String charsetName)
            throws UnsupportedEncodingException {
        Charset charset = charsetOf(charsetName);
        checkSpan(offset, length, bytes.length);
        return decode(bytes, offset, length, charset);
    }

    public String(byte[] bytes, int offset, int length, Charset charset) {
    }

    private static String __jrtNew(byte[] bytes, int offset, int length, Charset charset) {
        Objects.requireNonNull(charset);
        checkSpan(offset, length, bytes.length);
        return decode(bytes, offset, length, charset);
    }

    public String(byte[] bytes, String charsetName) throws UnsupportedEncodingException {
    }

    private static String __jrtNew(byte[] bytes, String charsetName) throws UnsupportedEncodingException {
        return decode(bytes, 0, bytes.length, charsetOf(charsetName));
    }

    public String(byte[] bytes, Charset charset) {
    }

    private static String __jrtNew(byte[] bytes, Charset charset) {
        return decode(bytes, 0, bytes.length, Objects.requireNonNull(charset));
    }

    public String(byte[] bytes, int offset, int length) {
    }

    private static String __jrtNew(byte[] bytes, int offset, int length) {
        checkSpan(offset, length, bytes.length);
        return decode(bytes, offset, length, UTF_8);
    }

    public String(byte[] bytes) {
    }

    private static String __jrtNew(byte[] bytes) {
        return decode(bytes, 0, bytes.length, UTF_8);
    }

    public String(StringBuffer buffer) {
    }

    private static String __jrtNew(StringBuffer buffer) {
        return buffer.toString();
    }

    public String(StringBuilder builder) {
    }

    private static String __jrtNew(StringBuilder builder) {
        return builder.toString();
    }

    /** A new string of {@code count} units of {@code value} from {@code offset}, already checked. */
    private static native String fromChars(char[] value, int offset, int count);

    /** Copies {@code length} units of {@code source} from {@code begin} into {@code dst}, already checked. */
    private static native void copyChars(String source, int begin, char[] dst, int dstBegin, int length);

    private static void checkRange(int begin, int end, int length) {
        if (begin < 0 || begin > end || end > length) {
            throw new StringIndexOutOfBoundsException("Range [" + begin + ", " + end
                    + ") out of bounds for length " + length);
        }
    }

    private static void checkSpan(int offset, int count, int length) {
        if (offset < 0 || count < 0 || offset > length - count) {
            throw new StringIndexOutOfBoundsException("Range [" + offset + ", " + offset + " + " + count
                    + ") out of bounds for length " + length);
        }
    }

    @Override
    public native char charAt(int index);

    public native int codePointAt(int index);

    public int codePointBefore(int index) {
        return Character.codePointBefore(this, index);
    }

    public int codePointCount(int beginIndex, int endIndex) {
        return Character.codePointCount(this, beginIndex, endIndex);
    }

    public int offsetByCodePoints(int index, int codePointOffset) {
        return Character.offsetByCodePoints(this, index, codePointOffset);
    }

    @Override
    public native int length();

    @Override
    public native boolean isEmpty();

    public native boolean isBlank();

    public void getChars(int srcBegin, int srcEnd, char[] dst, int dstBegin) {
        checkRange(srcBegin, srcEnd, length());
        checkSpan(dstBegin, srcEnd - srcBegin, dst.length);
        copyChars(this, srcBegin, dst, dstBegin, srcEnd - srcBegin);
    }

    @Deprecated
    public void getBytes(int srcBegin, int srcEnd, byte[] dst, int dstBegin) {
        checkRange(srcBegin, srcEnd, length());
        Objects.requireNonNull(dst);
        checkSpan(dstBegin, srcEnd - srcBegin, dst.length);
        for (int i = srcBegin; i < srcEnd; ++i) {
            dst[dstBegin++] = (byte) charAt(i);
        }
    }

    public boolean contentEquals(StringBuffer buffer) {
        return contentEquals((CharSequence) buffer);
    }

    public boolean contentEquals(CharSequence charSeq) {
        if (this == charSeq) {
            return true;
        }
        if (length() != charSeq.length()) {
            return false;
        }
        for (int i = 0; i < length(); ++i) {
            if (charAt(i) != charSeq.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public native int compareTo(String anotherString);

    public native int compareToIgnoreCase(String str);

    public boolean startsWith(String prefix, int toffset) {
        if (toffset < 0 || toffset > length() - prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); ++i) {
            if (prefix.charAt(i) != charAt(toffset++)) {
                return false;
            }
        }
        return true;
    }

    public native boolean startsWith(String prefix);

    public boolean regionMatches(boolean ignoreCase, int toffset, String other, int ooffset, int len) {
        if (!ignoreCase) {
            return regionMatches(toffset, other, ooffset, len);
        }
        if (!regionsFit(toffset, other, ooffset, len)) {
            return false;
        }
        return len <= 0 || regionMatchesIgnoreCase(this, toffset, other, ooffset, len);
    }

    private static native boolean regionMatchesIgnoreCase(String a, int aOffset, String b, int bOffset, int len);

    public boolean regionMatches(int toffset, String other, int ooffset, int len) {
        if (!regionsFit(toffset, other, ooffset, len)) {
            return false;
        }
        for (int i = 0; i < len; ++i) {
            if (charAt(toffset++) != other.charAt(ooffset++)) {
                return false;
            }
        }
        return true;
    }

    private boolean regionsFit(int toffset, String other, int ooffset, int len) {
        return toffset >= 0 && ooffset >= 0 && (long) toffset + len <= length()
                && (long) ooffset + len <= other.length();
    }

    public native boolean endsWith(String suffix);

    public int indexOf(int ch, int fromIndex) {
        return indexOfRange(ch, fromIndex, length());
    }

    public int indexOf(int ch, int beginIndex, int endIndex) {
        checkRange(beginIndex, endIndex, length());
        return indexOfRange(ch, beginIndex, endIndex);
    }

    private int indexOfRange(int ch, int fromIndex, int toIndex) {
        fromIndex = Math.max(0, fromIndex);
        return fromIndex < toIndex ? searchCodePoint(this, ch, fromIndex, toIndex) : -1;
    }

    /** The first index of the code point `ch` that lies whole in the range, or -1. */
    private static native int searchCodePoint(String text, int ch, int fromIndex, int toIndex);

    public native int indexOf(int ch);

    public int lastIndexOf(int ch, int fromIndex) {
        fromIndex = Math.min(fromIndex, length() - 1);
        if (Character.isBmpCodePoint(ch)) {
            char bmpChar = (char) ch;
            for (int i = fromIndex; i >= 0; --i) {
                if (charAt(i) == bmpChar) {
                    return i;
                }
            }
        } else if (Character.isValidCodePoint(ch)) {
            char hi = Character.highSurrogate(ch);
            char lo = Character.lowSurrogate(ch);
            for (int i = Math.min(fromIndex, length() - 2); i >= 0; --i) {
                if (charAt(i) == hi && charAt(i + 1) == lo) {
                    return i;
                }
            }
        }
        return -1;
    }

    public native int lastIndexOf(int ch);

    public int indexOf(String str, int fromIndex) {
        return indexOfRange(str, fromIndex, length());
    }

    public int indexOf(String str, int beginIndex, int endIndex) {
        checkRange(beginIndex, endIndex, length());
        return indexOfRange(str, beginIndex, endIndex);
    }

    private int indexOfRange(String str, int fromIndex, int toIndex) {
        fromIndex = Math.max(0, fromIndex);
        int last = toIndex - str.length();
        if (fromIndex > last) {
            return str.isEmpty() ? toIndex : -1;
        }
        return str.isEmpty() ? fromIndex : searchString(this, str, fromIndex, toIndex);
    }

    /** The first index at which `str` lies whole in the range, or -1. */
    private static native int searchString(String text, String str, int fromIndex, int toIndex);

    public native int indexOf(String str);

    public int lastIndexOf(String str, int fromIndex) {
        fromIndex = Math.min(fromIndex, length() - str.length());
        outer:
        for (int i = fromIndex; i >= 0; --i) {
            for (int j = 0; j < str.length(); ++j) {
                if (charAt(i + j) != str.charAt(j)) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    public int lastIndexOf(String str) {
        return lastIndexOf(str, length());
    }

    public native String substring(int beginIndex, int endIndex);

    public native String substring(int beginIndex);

    @Override
    public CharSequence subSequence(int beginIndex, int endIndex) {
        return substring(beginIndex, endIndex);
    }

    public native String concat(String str);

    public native String replace(char oldChar, char newChar);

    public boolean contains(CharSequence s) {
        return indexOf(s.toString()) >= 0;
    }

    public String replace(CharSequence target, CharSequence replacement) {
        String from = target.toString();
        String to = replacement.toString();
        if (from.isEmpty()) {
            var sb = new StringBuilder();
            for (var i = 0; i < length(); ++i) {
                sb.append(to);
                sb.append(charAt(i));
            }
            sb.append(to);
            return sb.toString();
        }
        int first = indexOf(from);
        if (first < 0) {
            return this;
        }
        int targetLength = from.length();
        int replacementLength = to.length();
        int count = 0;
        for (int i = first; i >= 0; i = indexOf(from, i + targetLength)) {
            ++count;
        }

        var buffer = new char[replacedLength(count, targetLength, replacementLength)];
        int src = 0;
        int dst = 0;
        for (int i = first; i >= 0; i = indexOf(from, i + targetLength)) {
            while (src < i) {
                buffer[dst++] = charAt(src++);
            }
            for (int j = 0; j < replacementLength; ++j) {
                buffer[dst++] = to.charAt(j);
            }
            src = i + targetLength;
        }
        while (src < length()) {
            buffer[dst++] = charAt(src++);
        }
        return fromChars(buffer, 0, buffer.length);
    }

    private int replacedLength(int count, int targetLength, int replacementLength) {
        long length = length() + (long) count * (replacementLength - targetLength);
        if (length > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Required length exceeds implementation limit");
        }
        return (int) length;
    }

    public native String trim();

    public String strip() {
        var lower = 0;
        var upper = length() - 1;
        while (lower <= upper && Character.isWhitespace(charAt(lower))) {
            ++lower;
        }
        while (lower <= upper && Character.isWhitespace(charAt(upper))) {
            --upper;
        }
        return substring(lower, upper + 1);
    }

    public String stripLeading() {
        var lower = 0;
        while (lower < length() && Character.isWhitespace(charAt(lower))) {
            ++lower;
        }
        return substring(lower, length());
    }

    public String stripTrailing() {
        var upper = length() - 1;
        while (0 <= upper && Character.isWhitespace(charAt(upper))) {
            --upper;
        }
        return substring(0, upper + 1);
    }

    @Override
    public String toString() {
        return this;
    }

    public char[] toCharArray() {
        int length = length();
        // The runtime fills a long array without zeroing it first. A short one is quicker to
        // allocate and fill here.
        if (length >= 48) {
            return charsOf(this);
        }
        char[] array = new char[length];
        copyChars(this, 0, array, 0, length);
        return array;
    }

    private static native char[] charsOf(String text);

    @Override
    public IntStream chars() {
        return IntStream.__jrtStringChars(this);
    }

    @Override
    public IntStream codePoints() {
        return IntStream.__jrtCodePoints(this);
    }

    public Stream<String> lines() {
        return Stream.__jrtFromIterator(() -> lineList().iterator(),
                Spliterator.ORDERED | Spliterator.NONNULL | Spliterator.IMMUTABLE);
    }

    /** The lines of this string, split at "\n", "\r" and "\r\n", without a final empty line. */
    private List<String> lineList() {
        var lines = new ArrayList<String>();
        int length = length();
        int start = 0;
        while (start < length) {
            int end = lineEnd(start);
            lines.add(substring(start, end));
            start = nextLine(end);
        }
        return lines;
    }

    public String indent(int n) {
        if (isEmpty()) {
            return "";
        }
        var sb = new StringBuilder();
        for (String line : lineList()) {
            if (n > 0) {
                sb.append(" ".repeat(n)).append(line);
            } else if (n < 0) {
                int skip = 0;
                while (skip < line.length() && skip + n < 0 && Character.isWhitespace(line.charAt(skip))) {
                    ++skip;
                }
                sb.append(line.substring(skip));
            } else {
                sb.append(line);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public <R> R transform(Function<? super String, ? extends R> f) {
        return f.apply(this);
    }

    public static native String valueOf(Object obj);

    public static String valueOf(char[] data) {
        return new String(data);
    }

    public static String valueOf(char[] data, int offset, int count) {
        return new String(data, offset, count);
    }

    public static String copyValueOf(char[] data) {
        return valueOf(data);
    }

    public static String copyValueOf(char[] data, int offset, int count) {
        return valueOf(data, offset, count);
    }

    public static native String valueOf(boolean b);

    public static native String valueOf(char c);

    public static native String valueOf(int i);

    public static native String valueOf(long l);

    public static native String valueOf(float f);

    public static native String valueOf(double d);

    @Override
    public native boolean equals(Object other);

    public native boolean equalsIgnoreCase(String other);

    // brolgac: UTF-8, ISO-8859-1 and US-ASCII have fast paths here; other charsets go
    // through java.nio.charset, which replaces malformed input as these paths do.
    private static final int UTF_8 = 0;
    private static final int ISO_8859_1 = 1;
    private static final int US_ASCII = 2;
    private static final int OTHER = -1;

    private static Charset charsetOf(String name) throws UnsupportedEncodingException {
        Objects.requireNonNull(name);
        try {
            return Charset.forName(name);
        } catch (IllegalArgumentException unsupported) {
            throw new UnsupportedEncodingException(name);
        }
    }

    private static int fastPath(Charset charset) {
        return switch (charset.name()) {
            case "UTF-8" -> UTF_8;
            case "ISO-8859-1" -> ISO_8859_1;
            case "US-ASCII" -> US_ASCII;
            default -> OTHER;
        };
    }

    private static String decode(byte[] bytes, int offset, int length, Charset charset) {
        int id = fastPath(charset);
        if (id == OTHER) {
            return charset.decode(java.nio.ByteBuffer.wrap(bytes, offset, length)).toString();
        }
        return decode(bytes, offset, length, id);
    }

    private byte[] encode(Charset charset) {
        int id = fastPath(charset);
        if (id == OTHER) {
            java.nio.ByteBuffer encoded = charset.encode(java.nio.CharBuffer.wrap(this));
            byte[] out = new byte[encoded.remaining()];
            encoded.get(out);
            return out;
        }
        return encode(id);
    }

    /** The least length for which encoding and decoding call the runtime. */
    private static final int BULK_CODING = 8;

    private static native int encodeSingle(String text, byte[] out, int limit);

    private static native String decodeSingle(byte[] bytes, int offset, int length, int limit);

    /** Decodes bytes, replacing each malformed sequence with U+FFFD. */
    private static String decode(byte[] bytes, int offset, int length, int charset) {
        // Bytes that are each a char of their own value need no work here. A short input is
        // decoded sooner than the runtime is called.
        if (length >= BULK_CODING) {
            String single = decodeSingle(bytes, offset, length, charset == ISO_8859_1 ? 0x100 : 0x80);
            if (single != null) {
                return single;
            }
        }
        var out = new char[length];
        int n = 0;
        int end = offset + length;
        int i = offset;
        while (i < end) {
            int b0 = bytes[i++] & 0xFF;
            if (b0 < 0x80 || charset == ISO_8859_1) {
                out[n++] = (char) b0;
                continue;
            }
            if (charset == US_ASCII) {
                out[n++] = '�';
                continue;
            }
            // A malformed UTF-8 sequence is replaced as its longest prefix that a well-formed
            // sequence could start with, except that ED followed by A0-BF takes its full
            // three bytes as the encoding of a surrogate, as OpenJDK does.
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
                out[n++] = '�';
                continue;
            }
            int codePoint = b0 & (0x3F >> need);
            int k = 0;
            while (k < need && i < end) {
                int b = bytes[i] & 0xFF;
                if (b < (k == 0 ? min : 0x80) || b > (k == 0 ? max : 0xBF)) {
                    break;
                }
                codePoint = codePoint << 6 | b & 0x3F;
                ++i;
                ++k;
            }
            if (k < need || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
                out[n++] = '�';
            } else {
                n += Character.toChars(codePoint, out, n);
            }
        }
        return fromChars(out, 0, n);
    }

    /** Encodes this string, writing '?' for each lone surrogate or unmappable character. */
    private byte[] encode(int charset) {
        // The chars below this are one byte each, of their own value.
        int single = charset == ISO_8859_1 ? 0x100 : 0x80;
        int length = length();
        byte[] out = new byte[length];
        for (int i = length >= BULK_CODING ? encodeSingle(this, out, single) : 0; i < length; i++) {
            char c = charAt(i);
            if (c >= single) {
                return charset == UTF_8 ? encodeUtf8(i, out) : substitute(i, out, single);
            }
            out[i] = (byte) c;
        }
        return out;
    }

    /** Ends an encoding from {@code from}, with one '?' for each code point out of range. */
    private byte[] substitute(int from, byte[] out, int single) {
        int size = from;
        for (int i = from; i < length(); size++) {
            int codePoint = codePointAt(i);
            out[size] = codePoint < single ? (byte) codePoint : (byte) '?';
            i += Character.charCount(codePoint);
        }
        return size == out.length ? out : Arrays.copyOf(out, size);
    }

    /**
     * UTF-8 from {@code from}, after the single bytes that {@code head} holds up to there.
     * No result is shorter than the string, so {@code head}, which is as long as the string, takes
     * the first stretches: each is as many chars as fit what is left of it at three bytes a char.
     * Only the chars after them have to be counted before the result is allocated.
     */
    private byte[] encodeUtf8(int from, byte[] head) {
        int length = length();
        int done = from;
        int at = from;
        // Stretches shorter than this are not worth a call.
        for (int fit; (fit = (length - at) / 3) >= 16;) {
            // done is at most at, so the stretch ends inside the string.
            int to = done + fit;
            // It stops short of a high surrogate, so that it never splits a pair.
            if (Character.isHighSurrogate(charAt(to - 1))) {
                to--;
            }
            at = writeUtf8(done, to, head, at);
            done = to;
        }
        byte[] out = new byte[utf8Size(done, at)];
        System.arraycopy(head, 0, out, 0, at);
        writeUtf8(done, length, out, at);
        return out;
    }

    /**
     * Writes the chars from {@code from} to {@code to}, which splits no pair, into {@code out} at
     * {@code at}, and returns where the bytes end. It is apart from its caller so that the loop
     * holds no call, which keeps its variables in registers.
     */
    private int writeUtf8(int from, int to, byte[] out, int at) {
        for (int i = from; i < to; i++) {
            char c = charAt(i);
            if (c < 0x80) {
                out[at++] = (byte) c;
            } else if (c < 0x800) {
                out[at++] = (byte) (0xC0 | c >> 6);
                out[at++] = (byte) (0x80 | c & 0x3F);
            } else if (c < Character.MIN_SURROGATE || c > Character.MAX_SURROGATE) {
                out[at++] = (byte) (0xE0 | c >> 12);
                out[at++] = (byte) (0x80 | c >> 6 & 0x3F);
                out[at++] = (byte) (0x80 | c & 0x3F);
            } else if (pairStartsAt(c, i, to)) {
                int codePoint = Character.toCodePoint(c, charAt(++i));
                out[at++] = (byte) (0xF0 | codePoint >> 18);
                out[at++] = (byte) (0x80 | codePoint >> 12 & 0x3F);
                out[at++] = (byte) (0x80 | codePoint >> 6 & 0x3F);
                out[at++] = (byte) (0x80 | codePoint & 0x3F);
            } else {
                // A surrogate without its partner.
                out[at++] = '?';
            }
        }
        return at;
    }

    /** The size of the whole encoding, when the chars before {@code from} took {@code before}. */
    private int utf8Size(int from, int before) {
        int length = length();
        // Up to three bytes a char, which is more than an int holds.
        long size = before;
        for (int i = from; i < length; i++) {
            char c = charAt(i);
            if (c < 0x80) {
                size++;
            } else if (c < 0x800) {
                size += 2;
            } else if (c < Character.MIN_SURROGATE || c > Character.MAX_SURROGATE) {
                size += 3;
            } else if (pairStartsAt(c, i, length)) {
                size += 4;
                i++;
            } else {
                size++;
            }
        }
        if (size > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Required length exceeds implementation limit");
        }
        return (int) size;
    }

    /** Whether {@code c}, the char at {@code i}, and one after it before {@code end} are a pair. */
    private boolean pairStartsAt(char c, int i, int end) {
        return Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(charAt(i + 1));
    }

    public byte[] getBytes(String charsetName) throws UnsupportedEncodingException {
        return encode(charsetOf(charsetName));
    }

    public byte[] getBytes() {
        return encode(UTF_8);
    }

    public byte[] getBytes(Charset charset) {
        return encode(Objects.requireNonNull(charset));
    }

    @Override
    public native int hashCode();

    /** Full lowercase mappings under the rules of the default locale. */
    public native String toLowerCase();

    // brolgac: the runtime applies the Turkish, Azeri and Lithuanian rules, chosen by language.
    public String toLowerCase(Locale locale) {
        return lowerCaseFor(this, locale.getLanguage());
    }

    /** Full uppercase mappings under the rules of the default locale. */
    public native String toUpperCase();

    public String toUpperCase(Locale locale) {
        return upperCaseFor(this, locale.getLanguage());
    }

    private static native String lowerCaseFor(String text, String language);

    private static native String upperCaseFor(String text, String language);

    public native String intern();

    public boolean matches(String regex) {
        return Pattern.compile(regex).matcher(this).matches();
    }

    /**
     * {@link #matches} for a constant expression: the lifter renames such calls, here and below.
     * Private, so that a program without such a call carries nothing for them.
     */
    private boolean __jrtMatches(String regex) {
        return Pattern.__jrtKept(regex).matcher(this).matches();
    }

    public String[] split(String regex) {
        return split(regex, 0);
    }

    public String[] split(String regex, int limit) {
        int ch = literalChar(regex);
        if (ch >= 0) {
            return splitByChar((char) ch, limit);
        }
        return Pattern.compile(regex).split(this, limit);
    }

    public String[] splitWithDelimiters(String regex, int limit) {
        return Pattern.compile(regex).splitWithDelimiters(this, limit);
    }

    private String[] __jrtSplit(String regex) {
        return __jrtSplit(regex, 0);
    }

    private String[] __jrtSplit(String regex, int limit) {
        int ch = literalChar(regex);
        if (ch >= 0) {
            return splitByChar((char) ch, limit);
        }
        return Pattern.__jrtKept(regex).split(this, limit);
    }

    private String[] __jrtSplitWithDelimiters(String regex, int limit) {
        return Pattern.__jrtKept(regex).splitWithDelimiters(this, limit);
    }

    /** The character a one-character regex matches literally, or -1 when it is not one. From TeaVM's SplitFastPath. */
    private static int literalChar(String regex) {
        if (regex.length() == 1) {
            char c = regex.charAt(0);
            switch (c) {
                case '.', '$', '|', '(', ')', '[', '{', '^', '?', '*', '+', '\\':
                    return -1;
                default:
                    return Character.isSurrogate(c) ? -1 : c;
            }
        }
        if (regex.length() == 2 && regex.charAt(0) == '\\') {
            char c = regex.charAt(1);
            boolean alnum = c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
            if (c < 0x80 && !alnum) {
                return c;
            }
        }
        return -1;
    }

    private String[] splitByChar(char ch, int limit) {
        int length = length();
        if (length == 0) {
            return new String[] { "" };
        }
        int end = length;
        if (limit == 0) {
            while (end > 0 && charAt(end - 1) == ch) {
                --end;
            }
            if (end == 0) {
                return new String[0];
            }
        }
        int maxCount = limit > 0 ? limit : Integer.MAX_VALUE;
        int count = 1;
        for (int i = 0; i < end && count < maxCount; ++i) {
            if (charAt(i) == ch) {
                ++count;
            }
        }

        var result = new String[count];
        int start = 0;
        int filled = 0;
        for (int i = 0; filled < count - 1; ++i) {
            if (charAt(i) == ch) {
                result[filled++] = substring(start, i);
                start = i + 1;
            }
        }
        result[count - 1] = substring(start, end);
        return result;
    }

    public String replaceAll(String regex, String replacement) {
        return Pattern.compile(regex).matcher(this).replaceAll(replacement);
    }

    public String replaceFirst(String regex, String replacement) {
        return Pattern.compile(regex).matcher(this).replaceFirst(replacement);
    }

    private String __jrtReplaceAll(String regex, String replacement) {
        return Pattern.__jrtKept(regex).matcher(this).replaceAll(replacement);
    }

    private String __jrtReplaceFirst(String regex, String replacement) {
        return Pattern.__jrtKept(regex).matcher(this).replaceFirst(replacement);
    }

    public static String join(CharSequence delimiter, CharSequence... elements) {
        Objects.requireNonNull(delimiter);
        var sb = new StringBuilder();
        for (int i = 0; i < elements.length; ++i) {
            if (i > 0) {
                sb.append(delimiter);
            }
            sb.append(joinText(elements[i]));
        }
        return sb.toString();
    }

    // brolgac: a null element joins as "null", but an element whose toString() returns null
    // throws NullPointerException, as the JDK does.
    private static String joinText(CharSequence element) {
        return element == null ? "null" : Objects.requireNonNull(element.toString());
    }

    public static String join(CharSequence delimiter, Iterable<? extends CharSequence> elements) {
        Objects.requireNonNull(delimiter);
        var iter = elements.iterator();
        var sb = new StringBuilder();
        if (iter.hasNext()) {
            sb.append(joinText(iter.next()));
            while (iter.hasNext()) {
                sb.append(delimiter);
                sb.append(joinText(iter.next()));
            }
        }
        return sb.toString();
    }

    // brolgac: formatting goes through java.util.Formatter.
    public static String format(String format, Object... args) {
        java.util.Formatter.__jrtDates();
        return __jrtFormat(format, args);
    }

    public static String format(java.util.Locale l, String format, Object... args) {
        java.util.Formatter.__jrtDates();
        return __jrtFormat(l, format, args);
    }

    public String formatted(Object... args) {
        java.util.Formatter.__jrtDates();
        return __jrtFormatted(args);
    }

    public static String __jrtFormat(String format, Object... args) {
        return new java.util.Formatter().__jrtFormat(format, args).toString();
    }

    public static String __jrtFormat(java.util.Locale l, String format, Object... args) {
        return new java.util.Formatter(l).__jrtFormat(format, args).toString();
    }

    public String __jrtFormatted(Object... args) {
        return new java.util.Formatter().__jrtFormat(this, args).toString();
    }

    public String repeat(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count is negative: " + count);
        }
        // One copy is this string itself, even when it is empty and not "" (DocumentedMethods).
        if (count == 1) {
            return this;
        }
        if (count == 0 || isEmpty()) {
            return "";
        }
        return repeated(this, count);
    }

    // count copies of text, which is not empty, for a count of at least 2.
    private static native String repeated(String text, int count);

    public String translateEscapes() {
        if (indexOf('\\') < 0) {
            return this;
        }
        int length = length();
        var chars = new char[length];
        var j = 0;
        var i = 0;
        while (i < length) {
            var c = charAt(i++);
            if (c != '\\') {
                chars[j++] = c;
                continue;
            }
            char escape = i < length ? charAt(i++) : '\0';
            switch (escape) {
                case 'b':
                    chars[j++] = '\b';
                    break;
                case 't':
                    chars[j++] = '\t';
                    break;
                case 'n':
                    chars[j++] = '\n';
                    break;
                case 'f':
                    chars[j++] = '\f';
                    break;
                case 'r':
                    chars[j++] = '\r';
                    break;
                case 's':
                    chars[j++] = ' ';
                    break;
                case '"':
                case '\'':
                case '\\':
                    chars[j++] = escape;
                    break;
                case '\n':
                    break;
                case '\r':
                    if (i < length && charAt(i) == '\n') {
                        ++i;
                    }
                    break;
                case '0':
                case '1':
                case '2':
                case '3':
                case '4':
                case '5':
                case '6':
                case '7': {
                    // Up to three octal digits when the first is 0-3, else up to two: \377 at most.
                    int value = escape - '0';
                    int more = escape <= '3' ? 2 : 1;
                    while (more-- > 0 && i < length && charAt(i) >= '0' && charAt(i) <= '7') {
                        value = value * 8 + (charAt(i++) - '0');
                    }
                    chars[j++] = (char) value;
                    break;
                }
                default:
                    throw new IllegalArgumentException("Invalid escape sequence: \\" + escape + " \\\\u"
                            + Character.capitalHex(escape | 0x10000).substring(1));
            }
        }
        return new String(chars, 0, j);
    }

    /**
     * Removes the white space that all lines that are not blank, and the last line, start with,
     * and all white space that lines end with. Lines end with '\n' in the result. A final line
     * terminator leaves an empty last line, so then nothing is removed at the start.
     */
    public String stripIndent() {
        int length = length();
        boolean terminated = length > 0
                && (charAt(length - 1) == '\n' || charAt(length - 1) == '\r');
        int margin = terminated ? 0 : margin();
        StringBuilder out = new StringBuilder(length);
        int start = 0;
        while (start < length) {
            int end = lineEnd(start);
            int kept = end;
            while (kept > start && Character.isWhitespace(charAt(kept - 1))) {
                --kept;
            }
            if (kept > start) {
                out.append(this, start + margin, kept);
            }
            if (end < length) {
                out.append('\n');
            }
            start = nextLine(end);
        }
        return out.toString();
    }

    /** The margin of a string that does not end with a line terminator. */
    private int margin() {
        int margin = Integer.MAX_VALUE;
        int start = 0;
        while (true) {
            int end = lineEnd(start);
            int text = start;
            while (text < end && Character.isWhitespace(charAt(text))) {
                ++text;
            }
            if (end == length()) {
                return Math.min(margin, text - start);
            }
            if (text < end) {
                margin = Math.min(margin, text - start);
            }
            start = nextLine(end);
        }
    }

    /** The index of the line terminator at or after {@code from}, or the length. */
    private int lineEnd(int from) {
        int end = from;
        while (end < length() && charAt(end) != '\n' && charAt(end) != '\r') {
            ++end;
        }
        return end;
    }

    /** The index after the line terminator at {@code end}, which may be the length. */
    private int nextLine(int end) {
        boolean pair = end + 1 < length() && charAt(end) == '\r' && charAt(end + 1) == '\n';
        return end + (pair ? 2 : 1);
    }

    /*
     * The variants for a constant expression that matches only {@code text}: the lifter renames
     * such calls and passes the text. None names Pattern (fixture PlainSplit).
     */

    private boolean __jrtPlainMatches(String text) {
        return equals(text);
    }

    private String[] __jrtPlainSplit(String text) {
        return __jrtPlainSplit(text, 0);
    }

    private String[] __jrtPlainSplit(String text, int limit) {
        // The search for a longer text is apart, which keeps this method small enough to take in.
        return text.length() == 1 ? splitByChar(text.charAt(0), limit) : splitByText(text, limit);
    }

    private String[] splitByText(String text, int limit) {
        int width = text.length();
        int count = 1;
        for (int at = indexOf(text); at >= 0 && (limit <= 0 || count < limit); at = indexOf(text, at + width)) {
            ++count;
        }
        var result = new String[count];
        int start = 0;
        for (int i = 0; i < count - 1; ++i) {
            int at = indexOf(text, start);
            result[i] = substring(start, at);
            start = at + width;
        }
        result[count - 1] = substring(start);
        // Without a match the string stays whole, even when it is empty.
        if (limit != 0 || count == 1) {
            return result;
        }
        while (count > 0 && result[count - 1].isEmpty()) {
            --count;
        }
        if (count == result.length) {
            return result;
        }
        var trimmed = new String[count];
        System.arraycopy(result, 0, trimmed, 0, count);
        return trimmed;
    }

    private String[] __jrtPlainSplitWithDelimiters(String text, int limit) {
        int width = text.length();
        int cuts = 0;
        for (int at = indexOf(text); at >= 0 && (limit <= 0 || cuts < limit - 1); at = indexOf(text, at + width)) {
            ++cuts;
        }
        // More elements than an array holds ask for the largest one, which is out of memory.
        var result = new String[cuts < 1 << 30 ? 2 * cuts + 1 : Integer.MAX_VALUE];
        int start = 0;
        for (int i = 0; i < cuts; ++i) {
            int at = indexOf(text, start);
            result[2 * i] = substring(start, at);
            result[2 * i + 1] = substring(at, at + width);
            start = at + width;
        }
        result[2 * cuts] = substring(start);
        // Only the last element can be an empty one that limit zero drops.
        if (limit != 0 || cuts == 0 || start < length()) {
            return result;
        }
        var trimmed = new String[2 * cuts];
        System.arraycopy(result, 0, trimmed, 0, 2 * cuts);
        return trimmed;
    }

    private String __jrtPlainReplaceAll(String text, String replacement) {
        return replace(text, replacement);
    }

    private String __jrtPlainReplaceFirst(String text, String replacement) {
        int at = indexOf(text);
        if (at < 0) {
            return this;
        }
        return new StringBuilder().append(this, 0, at).append(replacement)
                .append(this, at + text.length(), length()).toString();
    }
}
