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
 *  Changed by the brolgac project: renamed from TeaVM's TStringReader to java.io.StringReader,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.io;

import java.io.IOException;

public class StringReader extends Reader {
    private String string;
    private int index;
    private int mark;

    public StringReader(String string) {
        if (string == null) {
            throw new NullPointerException();
        }
        this.string = string;
    }

    @Override
    public int read() throws IOException {
        checkOpened();
        if (index >= string.length()) {
            return -1;
        }
        return string.charAt(index++);
    }

    @Override
    public int read(char[] cbuf, int off, int len) throws IOException {
        checkOpened();
        java.util.Objects.checkFromIndexSize(off, len, cbuf.length);
        if (len == 0) {
            return 0;
        }
        if (index >= string.length()) {
            return -1;
        }
        int n = Math.min(string.length() - index, len);
        string.getChars(index, index + n, cbuf, off);
        index += n;
        return n;
    }

    @Override
    public long skip(long n) throws IOException {
        checkOpened();
        // brolgac: once the whole string is read, skip does nothing in either direction.
        if (index >= string.length()) {
            return 0;
        }
        if (n < 0) {
            n = Math.max(n, -index);
        } else {
            n = Math.min(string.length() - index, n);
        }
        index += (int) n;
        return n;
    }

    @Override
    public boolean ready() throws IOException {
        checkOpened();
        return true;
    }

    @Override
    public boolean markSupported() {
        return true;
    }

    @Override
    public void mark(int readAheadLimit) throws IOException {
        checkOpened();
        if (readAheadLimit < 0) {
            throw new IllegalArgumentException("Read-ahead limit < 0");
        }
        mark = index;
    }

    @Override
    public void reset() throws IOException {
        checkOpened();
        index = mark;
    }

    @Override
    public void close() {
        string = null;
    }

    private void checkOpened() throws IOException {
        if (string == null) {
            throw new IOException("Stream closed");
        }
    }
}
