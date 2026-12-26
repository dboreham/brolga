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
 *  Changed by the brolgac project: renamed from TeaVM's TUnmodifiableSequencedCollection to java.util.UnmodifiableSequencedCollection,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;


class UnmodifiableSequencedCollection<E> extends UnmodifiableCollection<E> implements SequencedCollection<E> {
    final boolean emptyReportsAbsence;

    UnmodifiableSequencedCollection(SequencedCollection<? extends E> underlyingCollection) {
        this(underlyingCollection, false);
    }

    UnmodifiableSequencedCollection(SequencedCollection<? extends E> underlyingCollection,
            boolean emptyReportsAbsence) {
        super(underlyingCollection);
        this.emptyReportsAbsence = emptyReportsAbsence;
    }

    private SequencedCollection<? extends E> underlyingSequencedCollection() {
        return (SequencedCollection<? extends E>) underlyingCollection;
    }

    @Override
    public SequencedCollection<E> reversed() {
        return new UnmodifiableSequencedCollection<>(underlyingSequencedCollection().reversed(), emptyReportsAbsence);
    }

    @Override
    public E getFirst() {
        return underlyingSequencedCollection().getFirst();
    }

    @Override
    public E getLast() {
        return underlyingSequencedCollection().getLast();
    }

    @Override
    public void addFirst(E e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void addLast(E e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public E removeFirst() {
        if (emptyReportsAbsence) {
            getFirst();
        }
        throw new UnsupportedOperationException();
    }

    @Override
    public E removeLast() {
        if (emptyReportsAbsence) {
            getLast();
        }
        throw new UnsupportedOperationException();
    }
}
