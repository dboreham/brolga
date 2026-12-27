/*
 *  Copyright 2017 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TStack to java.util.Stack,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.util;

public class Stack<E> extends Vector<E> {
    public Stack() {
        super();
    }

    // What each calls is what a subclass sees on the JVM: the changing calls (OverridesLists) and
    // the reading ones (CursorAndStack).
    public boolean empty() {
        return size() == 0;
    }

    public synchronized E peek() {
        int count = size();
        if (count == 0) {
            throw new EmptyStackException();
        }
        return elementAt(count - 1);
    }

    public synchronized E pop() {
        int count = size();
        E top = peek();
        removeElementAt(count - 1);
        return top;
    }

    public E push(E object) {
        addElement(object);
        return object;
    }

    public synchronized int search(Object o) {
        int index = lastIndexOf(o);
        return index < 0 ? -1 : size() - index;
    }
}
