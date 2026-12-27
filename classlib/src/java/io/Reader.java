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
 *  Changed by the brolgac project: renamed from TeaVM's TReader to java.io.Reader,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.io;

import java.io.IOException;
import java.nio.CharBuffer;
import java.nio.ReadOnlyBufferException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public abstract class Reader implements Readable, Closeable {
    protected Object lock;

    protected Reader() {
        this(new Object());
    }

    protected Reader(Object lock) {
        this.lock = Objects.requireNonNull(lock);
    }

    /** A reader at its end. It checks its arguments as a reader does and throws once closed. */
    public static Reader nullReader() {
        // An override stands where the inherited method would answer without looking at closed.
        return new Reader() {
            private boolean closed;

            private void checkOpen() throws IOException {
                if (closed) {
                    throw new IOException("Stream closed");
                }
            }

            /** What a read with room for {@code room} chars gets from a reader at its end. */
            private int endOfData(int room) throws IOException {
                checkOpen();
                return room == 0 ? 0 : -1;
            }

            @Override
            public int read() throws IOException {
                return endOfData(1);
            }

            @Override
            public int read(char[] cbuf, int off, int len) throws IOException {
                Objects.checkFromIndexSize(off, len, cbuf.length);
                return endOfData(len);
            }

            @Override
            public int read(CharBuffer target) throws IOException {
                return endOfData(target.remaining());
            }

            @Override
            public boolean ready() throws IOException {
                checkOpen();
                return false;
            }

            @Override
            public long skip(long n) throws IOException {
                checkOpen();
                return 0;
            }

            @Override
            public long transferTo(Writer out) throws IOException {
                Objects.requireNonNull(out);
                checkOpen();
                return 0;
            }

            @Override
            public void close() {
                closed = true;
            }
        };
    }

    /**
     * A reader of the chars of {@code cs}, which it asks for them as they are read. It takes no
     * lock. As on the JVM, a negative {@code skip} moves back, at most to the start.
     */
    public static Reader of(CharSequence cs) {
        return new SequenceCursor(Objects.requireNonNull(cs));
    }

    /**
     * A position in a sequence. A callback of the sequence may use or close the reader: the
     * method in progress keeps the sequence it took, and moves the position on by what it read,
     * never past the length it saw.
     */
    private static final class SequenceCursor extends Reader {
        /** Null once the reader is closed. */
        private CharSequence text;
        private int position;
        private int marked;

        SequenceCursor(CharSequence text) {
            this.text = text;
        }

        private CharSequence open() throws IOException {
            CharSequence open = text;
            if (open == null) {
                throw new IOException("Stream closed");
            }
            return open;
        }

        @Override
        public int read() throws IOException {
            CharSequence source = open();
            int length = source.length();
            int at = position;
            if (at >= length) {
                return -1;
            }
            // The char counts as read even when charAt throws.
            position = at + 1;
            return source.charAt(at);
        }

        @Override
        public int read(char[] cbuf, int off, int len) throws IOException {
            CharSequence source = open();
            Objects.checkFromIndexSize(off, len, cbuf.length);
            if (len == 0) {
                return 0;
            }
            int length = source.length();
            int from = position;
            if (from >= length) {
                return -1;
            }
            int count = Math.min(len, length - from);
            source.getChars(from, from + count, cbuf, off);
            position += Math.min(count, length - position);
            return count;
        }

        @Override
        String readRest() throws IOException {
            CharSequence source = open();
            int length = source.length();
            int from = position;
            String rest = source.subSequence(from, length).toString();
            position += Math.min(length - from, length - position);
            return rest;
        }

        @Override
        public long skip(long n) throws IOException {
            CharSequence source = open();
            if (position >= source.length()) {
                return 0;
            }
            // The position is read after length(), which may have moved it.
            long ahead = Math.min(n, source.length() - position);
            long step = Math.max(ahead, -position);
            position += (int) step;
            return step;
        }

        @Override
        public boolean ready() throws IOException {
            open();
            return true;
        }

        @Override
        public boolean markSupported() {
            return true;
        }

        @Override
        public void mark(int readAheadLimit) throws IOException {
            if (readAheadLimit < 0) {
                throw new IllegalArgumentException("Read-ahead limit < 0");
            }
            open();
            marked = position;
        }

        @Override
        public void reset() throws IOException {
            open();
            position = marked;
        }

        @Override
        public void close() {
            text = null;
        }
    }

    public int read() throws IOException {
        char[] buf = new char[1];
        return read(buf, 0, 1) >= 0 ? buf[0] : -1;
    }

    public int read(char[] cbuf) throws IOException {
        return read(cbuf, 0, cbuf.length);
    }

    public abstract int read(char[] cbuf, int off, int len) throws IOException;

    @Override
    public int read(CharBuffer cb) throws IOException {
        if (cb.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        int bytesRead;
        if (cb.hasArray()) {
            bytesRead = read(cb.array(), cb.position() + cb.arrayOffset(), cb.remaining());
            if (bytesRead > 0) {
                cb.position(cb.position() + bytesRead);
            }
        } else {
            var array = new char[cb.remaining()];
            bytesRead = read(array);
            if (bytesRead > 0) {
                cb.put(array, 0, bytesRead);
            }
        }
        return bytesRead;
    }

    public long skip(long n) throws IOException {
        synchronized (lock) {
            if (n < 0L) {
                throw new IllegalArgumentException("skip value is negative");
            }
            char[] buffer = new char[(int) Math.min(n, 8192)];
            long skipped = 0;
            while (skipped < n) {
                int charsRead = read(buffer, 0, (int) Math.min(n - skipped, buffer.length));
                if (charsRead < 0) {
                    break;
                }
                skipped += charsRead;
            }
            return skipped;
        }
    }

    public String readAllAsString() throws IOException {
        return readRest();
    }

    // What readAllAsString() and readAllLines() read by, so that neither calls a method a subclass
    // can override but read(char[], int, int), as on the JVM. Reader.of's reader overrides it.
    String readRest() throws IOException {
        StringBuilder text = new StringBuilder();
        char[] buffer = new char[8192];
        for (int n = read(buffer, 0, buffer.length); n >= 0; n = read(buffer, 0, buffer.length)) {
            text.append(buffer, 0, n);
        }
        return text.toString();
    }

    // brolgac: lines end at '\n', '\r' or "\r\n", and the list cannot be modified.
    public List<String> readAllLines() throws IOException {
        String text = readRest();
        List<String> lines = new ArrayList<>();
        int start = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                lines.add(text.substring(start, i));
                i += c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n' ? 2 : 1;
                start = i;
            } else {
                i++;
            }
        }
        if (start < text.length()) {
            lines.add(text.substring(start));
        }
        return List.copyOf(lines);
    }

    public long transferTo(Writer out) throws IOException {
        Objects.requireNonNull(out, "out");
        long transferred = 0;
        char[] buffer = new char[8192];
        for (int n = read(buffer, 0, buffer.length); n >= 0; n = read(buffer, 0, buffer.length)) {
            out.write(buffer, 0, n);
            transferred += n;
        }
        return transferred;
    }

    public boolean ready() throws IOException {
        return false;
    }

    public boolean markSupported() {
        return false;
    }

    public void mark(@SuppressWarnings("unused") int readAheadLimit) throws IOException {
        throw new IOException("mark() not supported");
    }

    public void reset() throws IOException {
        throw new IOException("reset() not supported");
    }

    public abstract void close() throws IOException;
}
