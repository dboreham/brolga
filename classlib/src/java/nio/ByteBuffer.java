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
 *  Changed by the brolgac project: renamed from TeaVM's TByteBuffer to java.nio.ByteBuffer,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio;

import java.nio.BufferUnderflowException;
import java.util.Objects;

public abstract class ByteBuffer extends Buffer implements Comparable<ByteBuffer> {
    ByteOrder order = ByteOrder.BIG_ENDIAN;

    ByteBuffer() {
    }

    public static ByteBuffer allocate(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("capacity < 0: (" + capacity + " < 0)");
        }
        return new ByteBufferImpl(capacity, false);
    }

    public static ByteBuffer wrap(byte[] array, int offset, int length) {
        if (offset < 0 || length < 0 || offset > array.length - length) {
            throw new IndexOutOfBoundsException();
        }
        return new ByteBufferImpl(0, array.length, array, offset, offset + length, false, false);
    }

    public static ByteBuffer wrap(byte[] array) {
        return wrap(array, 0, array.length);
    }

    // brolgac: a coder's step over a run of bytes that are chars of their own value, those below
    // limit (0x80 or 0x100), between two writable heap buffers. It reads fields, so that a program
    // that only prints links no array accessor. Other buffers are left to the loop.
    public final void __jrtDecodeRun(CharBuffer out, int limit) {
        if (!(this instanceof ByteBufferImpl in) || in.readOnly
                || !(out instanceof CharBufferOverArray to) || to.readOnly) {
            return;
        }
        int n = widen(in.array, in.start + position, to.array, to.start + to.position,
                Math.min(limit() - position, to.limit() - to.position), limit);
        position += n;
        to.position += n;
    }

    // brolgac: the same for well-formed UTF-8.
    public final void __jrtDecodeUtf8(CharBuffer out) {
        if (!(this instanceof ByteBufferImpl in) || in.readOnly
                || !(out instanceof CharBufferOverArray to) || to.readOnly) {
            return;
        }
        long done = decodeUtf8(in.array, in.start + position, limit() - position,
                to.array, to.start + to.position, to.limit() - to.position);
        position += (int) (done >>> 32);
        to.position += (int) done;
    }

    private static native long decodeUtf8(byte[] src, int from, int count, char[] dst, int to, int room);

    private static native int widen(byte[] src, int from, char[] dst, int to, int count, int limit);

    public abstract ByteBuffer slice();

    public abstract ByteBuffer slice(int index, int length);

    public abstract ByteBuffer duplicate();

    public abstract ByteBuffer asReadOnlyBuffer();

    public abstract byte get();

    public abstract ByteBuffer put(byte b);

    public abstract byte get(int index);

    public abstract ByteBuffer put(int index, byte b);

    public ByteBuffer get(byte[] dst, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, dst.length);
        if (length > remaining()) {
            throw new BufferUnderflowException();
        }
        getImpl(position, dst, offset, length);
        position += length;
        return this;
    }

    public ByteBuffer get(byte[] dst) {
        return get(dst, 0, dst.length);
    }

    public ByteBuffer get(int index, byte[] dst, int offset, int length) {
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, dst.length);
        getImpl(index, dst, offset, length);
        return this;
    }

    public ByteBuffer get(int index, byte[] dst) {
        return get(index, dst, 0, dst.length);
    }

    abstract void getImpl(int index, byte[] dst, int offset, int length);

    public ByteBuffer put(ByteBuffer src) {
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

    public ByteBuffer put(int index, ByteBuffer src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, src.limit());
        putImpl(index, src, offset, length);
        return this;
    }

    abstract void putImpl(int index, ByteBuffer src, int offset, int length);

    public ByteBuffer put(byte[] src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(offset, length, src.length);
        if (length > remaining()) {
            throw new BufferOverflowException();
        }
        putImpl(src, offset, position, length);
        position += length;
        return this;
    }

    public final ByteBuffer put(byte[] src) {
        return put(src, 0, src.length);
    }

    public ByteBuffer put(int index, byte[] src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, src.length);
        putImpl(src, offset, index, length);
        return this;
    }

    public ByteBuffer put(int index, byte[] src) {
        return put(index, src, 0, src.length);
    }

    abstract void putImpl(byte[] src, int srcOffset, int destOffset, int length);

    @Override
    public final boolean hasArray() {
        return hasArrayImpl() && !isReadOnly();
    }

    @Override
    public final byte[] array() {
        checkArrayAccess();
        return arrayImpl();
    }

    @Override
    public final int arrayOffset() {
        checkArrayAccess();
        return arrayOffsetImpl();
    }

    private void checkArrayAccess() {
        if (!hasArrayImpl()) {
            throw new UnsupportedOperationException();
        }
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
    }

    abstract boolean hasArrayImpl();

    abstract byte[] arrayImpl();

    abstract int arrayOffsetImpl();

    public abstract ByteBuffer compact();

    @Override
    public abstract boolean isDirect();

    @Override
    public String toString() {
        return printedClassName() + "[pos=" + position + " lim=" + limit + " cap=" + capacity() + "]";
    }

    // brolgac: the class name OpenJDK's toString prints for this kind of buffer.
    abstract String printedClassName();

    @Override
    public int hashCode() {
        // 31^n plus the sum of 31^i times element i of the n remaining: probe LibraryRewrite.
        int hash = 0;
        int weight = 1;
        for (int i = position; i < limit; ++i) {
            hash += weight * get(i);
            weight *= 31;
        }
        return hash + weight;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof ByteBuffer)) {
            return false;
        }
        ByteBuffer other = (ByteBuffer) obj;
        int sz = remaining();
        if (sz != other.remaining()) {
            return false;
        }
        int a = position();
        int b = other.position();
        for (int i = 0; i < sz; ++i) {
            if (get(a++) != other.get(b++)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int compareTo(ByteBuffer other) {
        if (this == other) {
            return 0;
        }
        int sz = Math.min(remaining(), other.remaining());
        int a = position();
        int b = other.position();
        for (int i = 0; i < sz; ++i) {
            int r = Byte.compare(get(a++), other.get(b++));
            if (r != 0) {
                return r;
            }
        }
        return Integer.compare(remaining(), other.remaining());
    }

    public final ByteOrder order() {
        return order;
    }

    public final ByteBuffer order(ByteOrder bo) {
        order = bo == ByteOrder.BIG_ENDIAN ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
        onOrderChanged();
        return this;
    }

    void onOrderChanged() {
    }

    public abstract char getChar();

    public abstract ByteBuffer putChar(char value);

    public abstract char getChar(int index);

    public abstract ByteBuffer putChar(int index, char value);

    public abstract CharBuffer asCharBuffer();

    public abstract short getShort();

    public abstract ByteBuffer putShort(short value);

    public abstract short getShort(int index);

    public abstract ByteBuffer putShort(int index, short value);

    public abstract ShortBuffer asShortBuffer();

    public abstract int getInt();

    public abstract ByteBuffer putInt(int value);

    public abstract int getInt(int index);

    public abstract ByteBuffer putInt(int index, int value);

    public abstract IntBuffer asIntBuffer();

    public abstract long getLong();

    public abstract ByteBuffer putLong(long value);

    public abstract long getLong(int index);

    public abstract ByteBuffer putLong(int index, long value);

    public abstract LongBuffer asLongBuffer();

    public abstract float getFloat();

    public abstract ByteBuffer putFloat(float value);

    public abstract float getFloat(int index);

    public abstract ByteBuffer putFloat(int index, float value);

    public abstract FloatBuffer asFloatBuffer();

    public abstract double getDouble();

    public abstract ByteBuffer putDouble(double value);

    public abstract double getDouble(int index);

    public abstract ByteBuffer putDouble(int index, double value);

    public abstract DoubleBuffer asDoubleBuffer();

    @Override
    public ByteBuffer mark() {
        super.mark();
        return this;
    }

    @Override
    public ByteBuffer reset() {
        super.reset();
        return this;
    }

    @Override
    public ByteBuffer clear() {
        super.clear();
        return this;
    }

    @Override
    public ByteBuffer flip() {
        super.flip();
        return this;
    }

    @Override
    public ByteBuffer rewind() {
        super.rewind();
        return this;
    }

    @Override
    public ByteBuffer limit(int newLimit) {
        super.limit(newLimit);
        return this;
    }

    @Override
    public ByteBuffer position(int newPosition) {
        super.position(newPosition);
        return this;
    }

    public int mismatch(ByteBuffer that) {
        int length = Math.min(remaining(), that.remaining());
        for (int i = 0; i < length; ++i) {
            if (get(position + i) != that.get(that.position + i)) {
                return i;
            }
        }
        return remaining() == that.remaining() ? -1 : length;
    }

    // brolgac: as on the JDK, a heap buffer's address can move, so only one-byte units have a
    // stable alignment, and their offset is always zero.
    public final int alignmentOffset(int index, int unitSize) {
        if (index < 0) {
            throw new IllegalArgumentException("Index less than zero: " + index);
        }
        if (unitSize < 1 || Integer.bitCount(unitSize) != 1) {
            throw new IllegalArgumentException("Unit size not a power of two: " + unitSize);
        }
        if (unitSize > 1) {
            throw new UnsupportedOperationException("Unit size unsupported for non-direct buffers: " + unitSize);
        }
        return 0;
    }

    public final ByteBuffer alignedSlice(int unitSize) {
        // Called for its checks. Only one-byte units pass them, and those need no rounding.
        alignmentOffset(position, unitSize);
        return slice();
    }
}
