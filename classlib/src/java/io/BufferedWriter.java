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
 *  Changed by the brolgac project: renamed from TeaVM's TBufferedWriter to java.io.BufferedWriter,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.io;

import java.io.IOException;
import java.io.Writer;
import java.util.Objects;

/**
 * A buffer in front of a writer. Every method holds {@code lock}, the wrapped writer, as the JVM's
 * lock map shows.
 */
public class BufferedWriter extends Writer {
    private Writer out;
    private char[] buf;
    private int pos;
    private final String lineSeparator = "\n";

    public BufferedWriter(Writer out) {
        super(out);
        this.out = out;
        buf = new char[8192];
    }

    public BufferedWriter(Writer out, int size) {
        super(out);
        if (size <= 0) {
            throw new IllegalArgumentException("Buffer size <= 0");
        }
        this.out = out;
        this.buf = new char[size];
    }

    @Override
    public void close() throws IOException {
        synchronized (lock) {
            if (isClosed()) {
                return;
            }

            Throwable thrown = null;
            try {
                flushInternal();
            } catch (Throwable e) {
                thrown = e;
            }
            buf = null;

            try {
                out.close();
            } catch (Throwable e) {
                if (thrown == null) {
                    thrown = e;
                }
            }
            out = null;

            if (thrown != null) {
                if (thrown instanceof IOException) {
                    throw (IOException) thrown;
                } else if (thrown instanceof RuntimeException) {
                    throw (RuntimeException) thrown;
                } else {
                    throw new IOException(thrown);
                }
            }
        }
    }

    @Override
    public void flush() throws IOException {
        synchronized (lock) {
            if (isClosed()) {
                throw new IOException("Stream closed");
            }
            flushInternal();
            out.flush();
        }
    }

    private void flushInternal() throws IOException {
        if (pos > 0) {
            out.write(buf, 0, pos);
        }
        pos = 0;
    }

    private boolean isClosed() {
        return out == null;
    }

    public void newLine() throws IOException {
        write(lineSeparator, 0, lineSeparator.length());
    }

    // brolgac: an array at least as long as the buffer goes straight to the writer after a
    // flush; every other write, strings included, passes through the buffer in chunks.
    @Override
    public void write(char[] cbuf, int offset, int count) throws IOException {
        synchronized (lock) {
            if (isClosed()) {
                throw new IOException("Stream closed");
            }
            Objects.checkFromIndexSize(offset, count, cbuf.length);
            if (count >= buf.length) {
                flushInternal();
                out.write(cbuf, offset, count);
                return;
            }
            // A shorter write fills the buffer at most once, and an empty one never flushes.
            int room = buf.length - pos;
            if (count < room || count == 0) {
                System.arraycopy(cbuf, offset, buf, pos, count);
                pos += count;
            } else {
                System.arraycopy(cbuf, offset, buf, pos, room);
                pos = buf.length;
                flushInternal();
                System.arraycopy(cbuf, offset + room, buf, 0, count - room);
                pos = count - room;
            }
        }
    }

    @Override
    public void write(int oneChar) throws IOException {
        synchronized (lock) {
            if (isClosed()) {
                throw new IOException("Stream closed");
            }
            if (pos >= buf.length) {
                flushInternal();
            }
            buf[pos++] = (char) oneChar;
        }
    }

    @Override
    public void write(String str, int offset, int count) throws IOException {
        synchronized (lock) {
            if (isClosed()) {
                throw new IOException("Stream closed");
            }
            // A count of zero or less writes nothing and looks at neither the string nor the offset.
            int room = buf.length - pos;
            while (count > 0 && count >= room) {
                str.getChars(offset, offset + room, buf, pos);
                pos = buf.length;
                offset += room;
                count -= room;
                flushInternal();
                room = buf.length;
            }
            if (count > 0) {
                str.getChars(offset, offset + count, buf, pos);
                pos += count;
            }
        }
    }
}
