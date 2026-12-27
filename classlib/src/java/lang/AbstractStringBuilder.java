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
 *  Changed by the brolgac project: renamed from TeaVM's TAbstractStringBuilder to java.lang.AbstractStringBuilder,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.util.Arrays;
import java.util.stream.IntStream;

abstract class AbstractStringBuilder implements Appendable, CharSequence {
    char[] buffer;
    private int length;

    AbstractStringBuilder() {
        this(16);
    }

    AbstractStringBuilder(int capacity) {
        buffer = new char[capacity];
    }

    AbstractStringBuilder(String value) {
        this(value.length() + 16);
        append(value);
    }

    AbstractStringBuilder(CharSequence value) {
        this(value.length() + 16);
        append(value);
    }

    private static StringIndexOutOfBoundsException rangeError(int begin, int end, int length) {
        return new StringIndexOutOfBoundsException(
                "Range [" + begin + ", " + end + ") out of bounds for length " + length);
    }

    /** Checks a range of an argument, which the JDK reports with the general exception. */
    private static void checkArgumentRange(int begin, int end, int length) {
        if (begin < 0 || begin > end || end > length) {
            throw new IndexOutOfBoundsException(
                    "Range [" + begin + ", " + end + ") out of bounds for length " + length);
        }
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= length) {
            throw new StringIndexOutOfBoundsException(
                    "Index " + index + " out of bounds for length " + length);
        }
    }

    private void checkOffset(int offset) {
        if (offset < 0 || offset > length) {
            throw rangeError(offset, length, length);
        }
    }

    private void checkRange(int begin, int end) {
        if (begin < 0 || begin > end || end > length) {
            throw rangeError(begin, end, length);
        }
    }

    public AbstractStringBuilder append(Object obj) {
        return append(String.valueOf(obj));
    }

    public AbstractStringBuilder append(String string) {
        if (string == null) {
            string = "null";
        }
        int count = string.length();
        ensureCapacity(length + count);
        string.getChars(0, count, buffer, length);
        length += count;
        return this;
    }

    public AbstractStringBuilder insert(int index, String string) {
        checkOffset(index);
        if (string == null) {
            string = "null";
        }
        insertSpace(index, index + string.length());
        string.getChars(0, string.length(), buffer, index);
        return this;
    }

    public AbstractStringBuilder append(int value) {
        return insertDecimal(length, value);
    }

    public AbstractStringBuilder insert(int index, int value) {
        checkOffset(index);
        return insertDecimal(index, value);
    }

    public AbstractStringBuilder append(long value) {
        return insertDecimal(length, value);
    }

    public AbstractStringBuilder insert(int target, long value) {
        checkOffset(target);
        return insertDecimal(target, value);
    }

    // brolgac: the divisors are constants, so no digit costs a division instruction.
    /** Puts the decimal text of {@code value} at {@code target}, an offset already checked. */
    private AbstractStringBuilder insertDecimal(int target, long value) {
        // Zero or less, because the least long has no positive counterpart.
        long rest = value < 0 ? value : -value;
        int digits = 1;
        // The least long has 19 digits, and ten times -10^18 would overflow.
        for (long bound = -10; digits < 19 && rest <= bound; bound *= 10) {
            digits++;
        }
        int size = value < 0 ? digits + 1 : digits;
        int at = target + size;
        reserve(length + size);
        if (target < length) {
            System.arraycopy(buffer, target, buffer, at, length - target);
        }
        length += size;
        char[] into = buffer;
        while (rest <= -100) {
            long higher = rest / 100;
            int pair = (int) (higher * 100 - rest);
            rest = higher;
            into[--at] = (char) ('0' + pair % 10);
            into[--at] = (char) ('0' + pair / 10);
        }
        int first = (int) -rest;
        into[--at] = (char) ('0' + first % 10);
        if (first >= 10) {
            into[--at] = (char) ('0' + first / 10);
        }
        if (value < 0) {
            into[--at] = '-';
        }
        return this;
    }

    // brolgac: the runtime formats floating-point values, as String.valueOf does.
    public AbstractStringBuilder append(float value) {
        return append(String.valueOf(value));
    }

    public AbstractStringBuilder insert(int target, float value) {
        return insert(target, String.valueOf(value));
    }

    public AbstractStringBuilder append(double value) {
        return append(String.valueOf(value));
    }

    public AbstractStringBuilder insert(int target, double value) {
        return insert(target, String.valueOf(value));
    }

    public AbstractStringBuilder append(char c) {
        ensureCapacity(length + 1);
        buffer[length++] = c;
        return this;
    }

    public AbstractStringBuilder insert(int index, char c) {
        checkOffset(index);
        insertSpace(index, index + 1);
        buffer[index] = c;
        return this;
    }

    public AbstractStringBuilder appendCodePoint(int codePoint) {
        Character.checkCodePoint(codePoint);
        if (codePoint < Character.MIN_SUPPLEMENTARY_CODE_POINT) {
            return append((char) codePoint);
        }
        ensureCapacity(length + 2);
        buffer[length++] = Character.highSurrogate(codePoint);
        buffer[length++] = Character.lowSurrogate(codePoint);
        return this;
    }

    public AbstractStringBuilder insert(int index, Object obj) {
        return insert(index, String.valueOf(obj));
    }

    public AbstractStringBuilder append(boolean b) {
        return append(b ? "true" : "false");
    }

    public AbstractStringBuilder insert(int index, boolean b) {
        return insert(index, b ? "true" : "false");
    }

    public void ensureCapacity(int capacity) {
        reserve(capacity);
    }

    // brolgac: appends come here directly, so StringBuffer does not lock a second time for them.
    private void reserve(int capacity) {
        if (buffer.length >= capacity) {
            return;
        }
        int newLength = buffer.length < (Integer.MAX_VALUE - 2) / 2
                ? Math.max(capacity, buffer.length * 2 + 2)
                : Integer.MAX_VALUE;
        buffer = Arrays.copyOf(buffer, newLength);
    }

    public void trimToSize() {
        if (buffer.length > length) {
            buffer = Arrays.copyOf(buffer, length);
        }
    }

    public int capacity() {
        return buffer.length;
    }

    @Override
    public abstract String toString();

    @Override
    public int length() {
        return length;
    }

    @Override
    public char charAt(int index) {
        checkIndex(index);
        return buffer[index];
    }

    public AbstractStringBuilder append(CharSequence s, int start, int end) {
        if (s == null) {
            s = "null";
        }
        checkArgumentRange(start, end, s.length());
        ensureCapacity(length + end - start);
        if (s instanceof String string) {
            string.getChars(start, end, buffer, length);
            length += end - start;
            return this;
        }
        for (int i = start; i < end; ++i) {
            buffer[length++] = s.charAt(i);
        }
        return this;
    }

    public AbstractStringBuilder insert(int index, CharSequence s, int start, int end) {
        checkOffset(index);
        if (s == null) {
            s = "null";
        }
        checkArgumentRange(start, end, s.length());
        insertSpace(index, index + end - start);
        for (int i = start; i < end; ++i) {
            buffer[index++] = s.charAt(i);
        }
        return this;
    }

    public AbstractStringBuilder append(CharSequence s) {
        if (s == null || s instanceof String) {
            return append((String) s);
        }
        return append(s, 0, s.length());
    }

    public AbstractStringBuilder append(StringBuffer s) {
        return append((CharSequence) s);
    }

    public AbstractStringBuilder insert(int index, CharSequence s) {
        checkOffset(index);
        if (s == null) {
            s = "null";
        }
        return insert(index, s, 0, s.length());
    }

    public AbstractStringBuilder append(char[] chars, int offset, int len) {
        checkArgumentRange(offset, offset + len, chars.length);
        ensureCapacity(length + len);
        System.arraycopy(chars, offset, buffer, length, len);
        length += len;
        return this;
    }

    public AbstractStringBuilder insert(int index, char[] chars) {
        checkOffset(index);
        insertSpace(index, index + chars.length);
        System.arraycopy(chars, 0, buffer, index, chars.length);
        return this;
    }

    public AbstractStringBuilder insert(int index, char[] chars, int offset, int len) {
        checkOffset(index);
        if (offset < 0 || len < 0 || offset > chars.length - len) {
            throw rangeError(offset, offset + len, chars.length);
        }
        insertSpace(index, index + len);
        System.arraycopy(chars, offset, buffer, index, len);
        return this;
    }

    public AbstractStringBuilder append(char[] chars) {
        return append(chars, 0, chars.length);
    }

    // brolgac: the array the chars are in now, which a bound chars() stream reads on.
    public char[] __jrtBuffer() {
        return buffer;
    }

    // brolgac: the stream classes behind chars() and codePoints() live in jstdlib.
    @Override
    public IntStream chars() {
        return IntStream.__jrtChars(this);
    }

    @Override
    public IntStream codePoints() {
        return IntStream.__jrtCodePoints(this);
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        return substring(start, end);
    }

    public void getChars(int srcBegin, int srcEnd, char[] dst, int dstBegin) {
        checkRange(srcBegin, srcEnd);
        int count = srcEnd - srcBegin;
        checkArgumentRange(dstBegin, dstBegin + count, dst.length);
        System.arraycopy(buffer, srcBegin, dst, dstBegin, count);
    }

    public void setLength(int newLength) {
        if (newLength < 0) {
            throw new StringIndexOutOfBoundsException("String index out of range: " + newLength);
        }
        ensureCapacity(newLength);
        if (newLength > length) {
            Arrays.fill(buffer, length, newLength, '\0');
        }
        length = newLength;
    }

    public AbstractStringBuilder deleteCharAt(int index) {
        checkIndex(index);
        System.arraycopy(buffer, index + 1, buffer, index, length - index - 1);
        length--;
        return this;
    }

    public AbstractStringBuilder delete(int start, int end) {
        if (end > length) {
            end = length;
        }
        checkRange(start, end);
        System.arraycopy(buffer, end, buffer, start, length - end);
        length -= end - start;
        return this;
    }

    public AbstractStringBuilder replace(int start, int end, String str) {
        if (end > length) {
            end = length;
        }
        checkRange(start, end);
        int count = str.length();
        int newLength = length - (end - start) + count;
        ensureCapacity(newLength);
        System.arraycopy(buffer, end, buffer, start + count, length - end);
        str.getChars(0, count, buffer, start);
        length = newLength;
        return this;
    }

    private void insertSpace(int start, int end) {
        reserve(length + end - start);
        if (start < length) {
            System.arraycopy(buffer, start, buffer, end, length - start);
        }
        length += end - start;
    }

    public int indexOf(String str) {
        return indexOf(str, 0);
    }

    public int indexOf(String str, int fromIndex) {
        int count = str.length();
        int last = length - count;
        outer:
        for (int i = Math.min(Math.max(fromIndex, 0), length); i <= last; ++i) {
            for (int j = 0; j < count; ++j) {
                if (buffer[i + j] != str.charAt(j)) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    public int lastIndexOf(String str) {
        return lastIndexOf(str, length);
    }

    public int lastIndexOf(String str, int fromIndex) {
        int count = str.length();
        outer:
        for (int i = Math.min(fromIndex, length - count); i >= 0; --i) {
            for (int j = 0; j < count; ++j) {
                if (buffer[i + j] != str.charAt(j)) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /** Reverses the characters, keeping each surrogate pair of the original in order. */
    public AbstractStringBuilder reverse() {
        char[] reversed = new char[buffer.length];
        int target = 0;
        for (int i = length - 1; i >= 0; --i) {
            char c = buffer[i];
            if (Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(buffer[i - 1])) {
                reversed[target++] = buffer[--i];
            }
            reversed[target++] = c;
        }
        buffer = reversed;
        return this;
    }

    public String substring(int from, int to) {
        checkRange(from, to);
        return new String(buffer, from, to - from);
    }

    public String substring(int from) {
        return substring(from, length);
    }

    public void setCharAt(int index, char ch) {
        checkIndex(index);
        buffer[index] = ch;
    }

    public int offsetByCodePoints(int index, int codePointOffset) {
        return Character.offsetByCodePoints(this, index, codePointOffset);
    }

    public int codePointCount(int beginIndex, int endIndex) {
        checkArgumentRange(beginIndex, endIndex, length);
        return Character.codePointCount(buffer, beginIndex, endIndex - beginIndex);
    }

    public int codePointAt(int index) {
        checkIndex(index);
        return Character.codePointAt(buffer, index, length);
    }

    public int codePointBefore(int index) {
        checkIndex(index - 1);
        return Character.codePointBefore(buffer, index, 0);
    }

    int compareTo(AbstractStringBuilder other) {
        int common = Math.min(length, other.length);
        for (int i = 0; i < common; ++i) {
            if (buffer[i] != other.buffer[i]) {
                return buffer[i] - other.buffer[i];
            }
        }
        return length - other.length;
    }

    public AbstractStringBuilder repeat(int codePoint, int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count is negative: " + count);
        }
        if (count == 0) {
            return this;
        }
        Character.checkCodePoint(codePoint);
        int width = Character.charCount(codePoint);
        ensureCapacity(length + width * count);
        for (int i = 0; i < count; ++i) {
            Character.toChars(codePoint, buffer, length);
            length += width;
        }
        return this;
    }

    public AbstractStringBuilder repeat(CharSequence cs, int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count is negative: " + count);
        }
        if (cs == null) {
            cs = "null";
        }
        if (count == 0) {
            return this;
        }
        int width = cs.length();
        ensureCapacity(length + width * count);

        // brolgac: the sequence is read once and its copy repeated, as the JVM's calls to charAt
        // show.
        int start = length;
        append(cs, 0, width);
        for (int i = 1; i < count; ++i) {
            System.arraycopy(buffer, start, buffer, length, width);
            length += width;
        }
        return this;
    }
}
