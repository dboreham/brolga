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
 *  Changed by the brolgac project: renamed from TeaVM's TLongBuffer to java.nio.LongBuffer,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio;

import java.util.Objects;

public abstract class LongBuffer extends Buffer implements Comparable<LongBuffer> {
    LongBuffer(int position, int limit) {
        this.position = position;
        this.limit = limit;
    }

    public static LongBuffer allocate(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("capacity < 0: (" + capacity + " < 0)");
        }
        return new LongBufferOverArray(capacity);
    }

    public static LongBuffer wrap(long[] array, int offset, int length) {
        if (offset < 0 || length < 0 || offset > array.length - length) {
            throw new IndexOutOfBoundsException();
        }
        return new LongBufferOverArray(0, array.length, array, offset, offset + length, false);
    }

    public static LongBuffer wrap(long[] array) {
        return wrap(array, 0, array.length);
    }

    public abstract LongBuffer slice();

    public abstract LongBuffer slice(int index, int length);

    public abstract LongBuffer duplicate();

    public abstract LongBuffer asReadOnlyBuffer();

    public abstract long get();

    public abstract LongBuffer put(long b);

    public abstract long get(int index);

    public abstract LongBuffer put(int index, long b);

    abstract long getElement(int index);

    abstract void putElement(int index, long value);

    public LongBuffer get(long[] dst, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, dst.length);
        if (length > remaining()) {
            throw new BufferUnderflowException();
        }
        getImpl(position, dst, offset, length);
        position += length;
        return this;
    }

    public LongBuffer get(long[] dst) {
        return get(dst, 0, dst.length);
    }

    public LongBuffer get(int index, long[] dst, int offset, int length) {
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, dst.length);
        getImpl(index, dst, offset, length);
        return this;
    }

    public LongBuffer get(int index, long[] dst) {
        return get(index, dst, 0, dst.length);
    }

    abstract void getImpl(int index, long[] dst, int offset, int length);

    public LongBuffer put(LongBuffer src) {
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

    public LongBuffer put(int index, LongBuffer src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, src.limit());
        putImpl(index, src, offset, length);
        return this;
    }

    abstract void putImpl(int index, LongBuffer src, int offset, int length);

    public LongBuffer put(long[] src, int offset, int length) {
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

    public final LongBuffer put(long[] src) {
        return put(src, 0, src.length);
    }

    public LongBuffer put(int index, long[] src, int offset, int length) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        Objects.checkFromIndexSize(index, length, limit());
        Objects.checkFromIndexSize(offset, length, src.length);
        putImpl(index, src, offset, length);
        return this;
    }

    public LongBuffer put(int index, long[] src) {
        return put(index, src, 0, src.length);
    }

    abstract void putImpl(int index, long[] src, int offset, int length);

    @Override
    public final boolean hasArray() {
        return isArrayPresent() && !isReadOnly();
    }

    @Override
    public final long[] array() {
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

    abstract long[] getArray();

    abstract int getArrayOffset();

    public abstract LongBuffer compact();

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
            hash += weight * (int) getElement(i);
            weight *= 31;
        }
        return hash + weight;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof LongBuffer)) {
            return false;
        }
        LongBuffer other = (LongBuffer) obj;
        int sz = remaining();
        if (sz != other.remaining()) {
            return false;
        }
        int a = position;
        int b = other.position;
        for (int i = 0; i < sz; ++i) {
            if (getElement(a++) != other.getElement(b++)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int compareTo(LongBuffer other) {
        if (this == other) {
            return 0;
        }
        int sz = Math.min(remaining(), other.remaining());
        int a = position;
        int b = other.position;
        for (int i = 0; i < sz; ++i) {
            int r = Long.compare(getElement(a++), other.getElement(b++));
            if (r != 0) {
                return r;
            }
        }
        return Integer.compare(remaining(), other.remaining());
    }

    public abstract ByteOrder order();

    @Override
    public final LongBuffer mark() {
        super.mark();
        return this;
    }

    @Override
    public final LongBuffer reset() {
        super.reset();
        return this;
    }

    @Override
    public final LongBuffer clear() {
        super.clear();
        return this;
    }

    @Override
    public final LongBuffer flip() {
        super.flip();
        return this;
    }

    @Override
    public final LongBuffer rewind() {
        super.rewind();
        return this;
    }

    @Override
    public final LongBuffer limit(int newLimit) {
        super.limit(newLimit);
        return this;
    }

    @Override
    public final LongBuffer position(int newPosition) {
        super.position(newPosition);
        return this;
    }

    public int mismatch(LongBuffer that) {
        int length = Math.min(remaining(), that.remaining());
        for (int i = 0; i < length; ++i) {
            if (getElement(position + i) != that.getElement(that.position + i)) {
                return i;
            }
        }
        return remaining() == that.remaining() ? -1 : length;
    }
}
