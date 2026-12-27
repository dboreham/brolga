/*
 *  Copyright 2014 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TCharBuffer to java.nio.CharBuffer,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio;

import java.io.IOException;
import java.util.Objects;

public abstract class CharBuffer extends Buffer implements Comparable<CharBuffer>, Appendable,
        CharSequence, Readable {
    CharBuffer(int position, int limit) {
        this.position = position;
        this.limit = limit;
    }

    abstract char getChar(int index);

    abstract void putChar(int index, char value);

    public static CharBuffer allocate(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("capacity < 0: (" + capacity + " < 0)");
        }
        return new CharBufferOverArray(capacity);
    }

    public static CharBuffer wrap(char[] array, int offset, int length) {
        if (offset < 0 || length < 0 || offset > array.length - length) {
            throw new IndexOutOfBoundsException();
        }
        return new CharBufferOverArray(0, array.length, array, offset, offset + length, false);
    }

    public static CharBuffer wrap(char[] array) {
        return wrap(array, 0, array.length);
    }

    public static CharBuffer wrap(CharSequence csq, int start, int end) {
        if (start < 0 || start > csq.length() || end < start || end > csq.length()) {
            throw new IndexOutOfBoundsException();
        }
        return new CharBufferOverSequence(csq, 0, csq.length(), start, end);
    }

    public static CharBuffer wrap(CharSequence csq) {
        return wrap(csq, 0, csq.length());
    }

    @Override
    public int read(CharBuffer target) throws IOException {
        if (target == this) {
            throw new IllegalArgumentException("The source buffer is this buffer");
        }
        if (!hasRemaining()) {
            return -1;
        }
        int n = Math.min(remaining(), target.remaining());
        if (n > 0) {
            if (target.isReadOnly()) {
                throw new ReadOnlyBufferException();
            }
            target.putImpl(target.position, this, position, n);
            target.position += n;
            position += n;
        }
        return n;
    }

    // brolgac: ByteBuffer.__jrtDecodeRun's and __jrtDecodeUtf8's counterpart, in one method so that
    // a program that prints links one. limit is 0 for UTF-8, which takes chars and surrogate
    // pairs, and otherwise 0x80 or 0x100, below which a char is the byte of its value.
    public final void __jrtEncodeRun(ByteBuffer out, int limit) {
        if (!(this instanceof CharBufferOverArray in) || in.readOnly
                || !(out instanceof ByteBufferImpl to) || to.readOnly) {
            return;
        }
        int from = in.start + position;
        int at = to.start + to.position();
        int count = limit() - position;
        int room = to.limit() - to.position();
        // The chars read are the upper half and the bytes written the lower.
        long done = limit == 0
                ? encodeUtf8(in.array, from, count, to.array, at, room)
                : narrow(in.array, from, Math.min(count, room), to.array, at, limit) * 0x1_0000_0001L;
        position += (int) (done >>> 32);
        ((Buffer) to).position += (int) done;
    }

    private static native long encodeUtf8(char[] src, int from, int count, byte[] dst, int to, int room);

    private static native int narrow(char[] src, int from, int count, byte[] dst, int to, int limit);

    public abstract CharBuffer slice();

    public abstract CharBuffer slice(int index, int length);

    public abstract CharBuffer duplicate();

    public abstract CharBuffer asReadOnlyBuffer();

    public abstract char get();

    public abstract CharBuffer put(char b);

    public abstract char get(int index);

    public abstract CharBuffer put(int index, char b);

    public CharBuffer get(char[] dst, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, dst.length);
        if (length > remaining()) {
            throw new BufferUnderflowException();
        }
        getImpl(position, dst, offset, length);
        position += length;
        return this;
    }

    public CharBuffer get(char[] dst) {
        return get(dst, 0, dst.length);
    }

    public CharBuffer get(int index, char[] dst, int offset, int length) {
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, dst.length);
        getImpl(index, dst, offset, length);
        return this;
    }

    public CharBuffer get(int index, char[] dst) {
        return get(index, dst, 0, dst.length);
    }

    abstract void getImpl(int index, char[] dst, int offset, int length);

    public CharBuffer put(CharBuffer src) {
        if (src == this) {
            throw new IllegalArgumentException("The source buffer is this buffer");
        }
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        int length = src.remaining();
        if (length > remaining()) {
            throw new BufferOverflowException();
        }
        putImpl(position, src, src.position, length);
        position += length;
        src.position += length;
        return this;
    }

    public CharBuffer put(int index, CharBuffer src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, src.limit());
        putImpl(index, src, offset, length);
        return this;
    }

    abstract void putImpl(int index, CharBuffer src, int offset, int length);

    public CharBuffer put(char[] src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(offset, length, src.length);
        if (length > remaining()) {
            throw new BufferOverflowException();
        }
        putImpl(position, src, offset, length);
        position += length;
        return this;
    }

    public final CharBuffer put(char[] src) {
        return put(src, 0, src.length);
    }

    public CharBuffer put(int index, char[] src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, src.length);
        putImpl(index, src, offset, length);
        return this;
    }

    public CharBuffer put(int index, char[] src) {
        return put(index, src, 0, src.length);
    }

    abstract void putImpl(int index, char[] src, int offset, int length);

    public CharBuffer put(String src, int start, int end) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromToIndex(start, end, src.length());
        int length = end - start;
        if (length > remaining()) {
            throw new BufferOverflowException();
        }
        putImpl(position, src, start, length);
        position += length;
        return this;
    }

    public final CharBuffer put(String src) {
        return put(src, 0, src.length());
    }

    abstract void putImpl(int index, String src, int offset, int length);

    @Override
    public final boolean hasArray() {
        return isArrayPresent() && !isReadOnly();
    }

    @Override
    public final char[] array() {
        checkArrayAccess();
        return getArray();
    }

    @Override
    public final int arrayOffset() {
        checkArrayAccess();
        return getArrayOffset();
    }

    private void checkArrayAccess() {
        if (!isArrayPresent()) {
            throw new UnsupportedOperationException();
        }
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
    }

    abstract boolean isArrayPresent();

    abstract char[] getArray();

    abstract int getArrayOffset();

    public abstract CharBuffer compact();

    @Override
    public abstract boolean isDirect();

    @Override
    public int hashCode() {
        // 31^n plus the sum of 31^i times element i of the n remaining: probe LibraryRewrite.
        int hash = 0;
        int weight = 1;
        for (int i = position; i < limit; ++i) {
            hash += weight * getChar(i);
            weight *= 31;
        }
        return hash + weight;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof CharBuffer)) {
            return false;
        }
        CharBuffer other = (CharBuffer) obj;
        int sz = remaining();
        if (sz != other.remaining()) {
            return false;
        }
        int a = position;
        int b = other.position;
        for (int i = 0; i < sz; ++i) {
            if (getChar(a++) != other.getChar(b++)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int compareTo(CharBuffer other) {
        if (this == other) {
            return 0;
        }
        int sz = Math.min(remaining(), other.remaining());
        int a = position;
        int b = other.position;
        for (int i = 0; i < sz; ++i) {
            int r = Character.compare(getChar(a++), other.getChar(b++));
            if (r != 0) {
                return r;
            }
        }
        return Integer.compare(remaining(), other.remaining());
    }

    @Override
    public String toString() {
        char[] chars = new char[limit - position];
        getImpl(position, chars, 0, chars.length);
        return new String(chars);
    }

    @Override
    public final int length() {
        return remaining();
    }

    @Override
    public final char charAt(int index) {
        if (index < 0 || index >= remaining()) {
            throw new IndexOutOfBoundsException();
        }
        return get(position + index);
    }

    @Override
    public abstract CharBuffer subSequence(int start, int end);

    @Override
    public CharBuffer append(CharSequence csq) {
        return put(String.valueOf(csq));
    }

    @Override
    public CharBuffer append(CharSequence csq, int start, int end) {
        if (csq == null) {
            csq = "null";
        }
        Objects.checkFromToIndex(start, end, csq.length());
        return put(csq.subSequence(start, end).toString());
    }

    @Override
    public CharBuffer append(char c) {
        return put(c);
    }

    public abstract ByteOrder order();

    @Override
    public final CharBuffer mark() {
        super.mark();
        return this;
    }

    @Override
    public final CharBuffer reset() {
        super.reset();
        return this;
    }

    @Override
    public final CharBuffer clear() {
        super.clear();
        return this;
    }

    @Override
    public final CharBuffer flip() {
        super.flip();
        return this;
    }

    @Override
    public final CharBuffer rewind() {
        super.rewind();
        return this;
    }

    @Override
    public final CharBuffer limit(int newLimit) {
        super.limit(newLimit);
        return this;
    }

    @Override
    public final CharBuffer position(int newPosition) {
        super.position(newPosition);
        return this;
    }

    public int mismatch(CharBuffer that) {
        int length = Math.min(remaining(), that.remaining());
        for (int i = 0; i < length; ++i) {
            if (getChar(position + i) != that.getChar(that.position + i)) {
                return i;
            }
        }
        return remaining() == that.remaining() ? -1 : length;
    }

    public final boolean isEmpty() {
        return remaining() == 0;
    }

    public void getChars(int srcBegin, int srcEnd, char[] dst, int dstBegin) {
        java.util.Objects.checkFromToIndex(srcBegin, srcEnd, remaining());
        java.util.Objects.checkFromIndexSize(dstBegin, srcEnd - srcBegin, dst.length);
        for (int i = srcBegin; i < srcEnd; ++i) {
            dst[dstBegin++] = getChar(position + i);
        }
    }

    @Override
    public java.util.stream.IntStream chars() {
        return toString().chars();
    }
}
