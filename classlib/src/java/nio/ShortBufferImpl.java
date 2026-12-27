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
 *  Changed by the brolgac project: renamed from TeaVM's TShortBufferImpl to java.nio.ShortBufferImpl,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio;

abstract class ShortBufferImpl extends ShortBuffer {
    ShortBufferImpl(int position, int limit) {
        super(position, limit);
    }

    @Override
    public ShortBuffer slice() {
        return duplicate(position, limit - position, 0, limit - position, isReadOnly());
    }

    @Override
    public ShortBuffer slice(int index, int length) {
        java.util.Objects.checkFromIndexSize(index, length, limit);
        return duplicate(index, length, 0, length, isReadOnly());
    }

    @Override
    public ShortBuffer duplicate() {
        ShortBuffer copy = duplicate(0, capacity(), position, limit, isReadOnly());
        copy.mark = mark;
        return copy;
    }

    @Override
    public ShortBuffer asReadOnlyBuffer() {
        ShortBuffer copy = duplicate(0, capacity(), position, limit, true);
        copy.mark = mark;
        return copy;
    }

    abstract ShortBuffer duplicate(int start, int capacity, int position, int limit, boolean readOnly);

    @Override
    public short get() {
        if (position >= limit) {
            throw new BufferUnderflowException();
        }
        return getElement(position++);
    }

    @Override
    public ShortBuffer put(short b) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (position >= limit) {
            throw new BufferOverflowException();
        }
        putElement(position++, b);
        return this;
    }

    @Override
    public short get(int index) {
        if (index < 0 || index >= limit) {
            throw new IndexOutOfBoundsException();
        }
        return getElement(index);
    }

    @Override
    public ShortBuffer put(int index, short b) {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (index < 0 || index >= limit) {
            throw new IndexOutOfBoundsException();
        }
        putElement(index, b);
        return this;
    }

    @Override
    public ShortBuffer compact() {
        if (isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        int sz = remaining();
        if (position > 0) {
            // Both kinds of heap buffer copy their own elements in bulk, overlapping or not.
            putImpl(0, this, position, sz);
        }
        position = sz;
        limit = capacity();
        mark = -1;
        return this;
    }

    @Override
    public boolean isDirect() {
        return false;
    }

    @Override
    public boolean isReadOnly() {
        return readOnly();
    }

    abstract boolean readOnly();
}
