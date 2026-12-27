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
 *  Changed by the brolgac project: renamed from TeaVM's TWriter to java.io.Writer,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.io;

import java.io.IOException;
import java.util.Objects;

public abstract class Writer implements Appendable, Closeable, Flushable {
    protected Object lock;

    protected Writer() {
        super();
        lock = this;
    }

    protected Writer(Object lock) {
        if (lock == null) {
            throw new NullPointerException();
        }
        this.lock = lock;
    }

    public void write(char[] buf) throws IOException {
        write(buf, 0, buf.length);
    }

    public abstract void write(char[] buf, int offset, int count) throws IOException;

    public void write(int oneChar) throws IOException {
        synchronized (lock) {
            char[] oneCharArray = new char[1];
            oneCharArray[0] = (char) oneChar;
            write(oneCharArray, 0, 1);
        }
    }

    public void write(String str) throws IOException {
        write(str, 0, str.length());
    }

    public void write(String str, int offset, int count) throws IOException {
        if (count < 0) {
            throw new StringIndexOutOfBoundsException(
                    "Range [" + offset + ", " + (offset + count) + ") out of bounds for length " + str.length());
        }
        char[] buf = new char[count];
        str.getChars(offset, offset + count, buf, 0);
        synchronized (lock) {
            write(buf, 0, buf.length);
        }
    }

    @Override
    public Writer append(char c) throws IOException {
        write(c);
        return this;
    }

    @Override
    public Writer append(CharSequence csq) throws IOException {
        write(csq != null ? csq.toString() : "null");
        return this;
    }

    @Override
    public Writer append(CharSequence csq, int start, int end) throws IOException {
        if (csq == null) {
            csq = "null";
        }
        return append(csq.subSequence(start, end));
    }

    public abstract void flush() throws IOException;

    public abstract void close() throws IOException;

    /**
     * A writer that discards what is written to it. It checks its arguments as a writer does,
     * calls no more of a {@code CharSequence} than its length, and throws once closed.
     */
    public static Writer nullWriter() {
        return new Writer() {
            private boolean closed;

            private void checkOpen() throws IOException {
                if (closed) {
                    throw new IOException("Stream closed");
                }
            }

            /** Drops {@code count} chars from {@code offset} of a source {@code length} chars long. */
            private void discard(int offset, int count, int length) throws IOException {
                Objects.checkFromIndexSize(offset, count, length);
                checkOpen();
            }

            @Override
            public void write(char[] buf, int offset, int count) throws IOException {
                discard(offset, count, buf.length);
            }

            @Override
            public void write(String str, int offset, int count) throws IOException {
                discard(offset, count, str.length());
            }

            @Override
            public void write(int oneChar) throws IOException {
                checkOpen();
            }

            @Override
            public Writer append(CharSequence csq) throws IOException {
                checkOpen();
                return this;
            }

            @Override
            public Writer append(CharSequence csq, int start, int end) throws IOException {
                checkOpen();
                // As on the JVM, a null sequence takes any range.
                if (csq != null) {
                    Objects.checkFromToIndex(start, end, csq.length());
                }
                return this;
            }

            @Override
            public void flush() throws IOException {
                checkOpen();
            }

            @Override
            public void close() {
                closed = true;
            }
        };
    }
}
