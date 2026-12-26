/*
 *  Copyright 2013 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TFilterOutputStream to java.io.FilterOutputStream,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.io;

import java.io.IOException;
import java.io.OutputStream;

public class FilterOutputStream extends OutputStream {
    protected OutputStream out;
    private boolean closed;

    public FilterOutputStream(OutputStream out) {
        this.out = out;
    }

    @Override
    public void write(int b) throws IOException {
        out.write(b);
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            flush();
        } catch (Throwable unflushed) {
            closeAfter(unflushed);
            throw unflushed;
        }
        out.close();
    }

    /** Closes the stream below after a failed flush. A failure to close then replaces that of the flush. */
    private void closeAfter(Throwable unflushed) throws IOException {
        try {
            out.close();
        } catch (Throwable unclosed) {
            if (unclosed != unflushed) {
                unclosed.addSuppressed(unflushed);
            }
            throw unclosed;
        }
    }

    @Override
    public void flush() throws IOException {
        out.flush();
    }
}
