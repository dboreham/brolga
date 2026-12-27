/*
 *  Copyright 2026 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TUnmodifiableIterator to java.util.UnmodifiableIterator,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;


class UnmodifiableIterator<E> implements Iterator<E> {
    final Iterator<? extends E> underlyingIterator;

    UnmodifiableIterator(Iterator<? extends E> underlyingIterator) {
        this.underlyingIterator = underlyingIterator;
    }

    @Override
    public boolean hasNext() {
        return underlyingIterator.hasNext();
    }

    @Override
    public E next() {
        return underlyingIterator.next();
    }

    // The underlying iterator only reads, so it may take the caller's consumer as it is. It is
    // asked nothing about a null one.
    @Override
    @SuppressWarnings("unchecked")
    public void forEachRemaining(java.util.function.Consumer<? super E> action) {
        Objects.requireNonNull(action);
        ((Iterator<E>) underlyingIterator).forEachRemaining(action);
    }

    @Override
    public void remove() {
        throw new UnsupportedOperationException();
    }
}
