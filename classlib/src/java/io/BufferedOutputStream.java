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
 *  Changed by the brolgac project: renamed from TeaVM's TBufferedOutputStream to java.io.BufferedOutputStream,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.io;

import java.io.IOException;
import java.io.OutputStream;

public class BufferedOutputStream extends FilterOutputStream {
    protected byte[] buf;
    protected int count;

    public BufferedOutputStream(OutputStream out) {
        super(out);
        buf = new byte[8192];
    }

    public BufferedOutputStream(OutputStream out, int size) {
        super(out);
        if (size <= 0) {
            throw new IllegalArgumentException("Buffer size <= 0");
        }
        buf = new byte[size];
    }

    @Override
    public synchronized void flush() throws IOException {
        flushInternal();
        out.flush();
    }

    @Override
    public synchronized void write(byte[] buffer, int offset, int length) throws IOException {
        // By probe (fixture IoStreams), a range is checked only by what takes the bytes: the
        // stream below for a write at least as large as this buffer, else the copy.
        byte[] internalBuffer = buf;
        if (length >= internalBuffer.length) {
            flushInternal();
            out.write(buffer, offset, length);
            return;
        }
        if (length > internalBuffer.length - count) {
            flushInternal();
        }
        System.arraycopy(buffer, offset, internalBuffer, count, length);
        count += length;
    }

    @Override
    public synchronized void write(int oneByte) throws IOException {
        byte[] internalBuffer = buf;
        if (count == internalBuffer.length) {
            out.write(internalBuffer, 0, count);
            count = 0;
        }
        internalBuffer[count++] = (byte) oneByte;
    }

    // brolgac: closing holds the lock while it flushes, as the JVM's lock map shows.
    @Override
    public synchronized void close() throws IOException {
        super.close();
    }

    private void flushInternal() throws IOException {
        if (count > 0) {
            out.write(buf, 0, count);
            count = 0;
        }
    }
}
