package java.io;

/**
 * A buffered reader that counts lines. Each '\n', '\r' and "\r\n" ends a line, and so does the
 * end of input after chars that no terminator followed. {@link #read()} returns '\n' for every
 * terminator; {@link #read(char[], int, int)} returns the chars as they are.
 * A read holds {@code lock} until it has counted what it read, as the JVM's lock map shows.
 */
public class LineNumberReader extends BufferedReader {
    private static final int SKIP_CHUNK = 8192;

    private int lineNumber;
    private boolean afterCR;
    /**
     * Whether the last thing read was a char inside a line, which the end of input then ends.
     * {@link #reset} leaves it alone: by the fixture IoText, an end that was counted
     * is not counted again when a mark at the end of the text is reset to.
     */
    private boolean midLine;
    private int lineNumberAtMark;
    private boolean afterCRAtMark;

    public LineNumberReader(Reader in) {
        super(in);
    }

    public LineNumberReader(Reader in, int sz) {
        super(in, sz);
    }

    public void setLineNumber(int lineNumber) {
        this.lineNumber = lineNumber;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    private void endOfInput() {
        if (midLine) {
            lineNumber++;
            midLine = false;
        }
    }

    /** Counts a consumed char: '\r' ends a line, and '\n' does unless it follows a '\r'. */
    private void count(int c) {
        if (c == '\r' || c == '\n' && !afterCR) {
            lineNumber++;
        }
        afterCR = c == '\r';
        midLine = c != '\r' && c != '\n';
    }

    /**
     * Counts {@code n} chars from {@code from}, at least one, as
     * {@link #count(int)} counts each. Only the line number depends on every char: the flags
     * follow from the last one, so the fields are written once.
     */
    private void count(char[] chars, int from, int n) {
        int lines = lineNumber;
        // A char that stands for the one before these: '\r' or any other.
        char last = afterCR ? '\r' : ' ';
        try {
            for (int i = 0; i < n; i++) {
                char c = chars[from + i];
                if (c == '\r' || c == '\n' && last != '\r') {
                    lines++;
                }
                last = c;
            }
        } finally {
            // A source that claims more chars than the array holds ends the loop early.
            lineNumber = lines;
            afterCR = last == '\r';
            midLine = last != '\r' && last != '\n';
        }
    }

    @Override
    public int read() throws IOException {
        synchronized (lock) {
            int c = super.read();
            if (c == '\n' && afterCR) {
                // The second half of "\r\n": the pair was returned as one '\n' already. Cleared after
                // the read, so a source that throws leaves the '\r' pending (fixture IoText).
                c = super.read();
                afterCR = false;
            }
            if (c < 0) {
                endOfInput();
                // A '\n' that arrives later counts again after this end, as after the one
                // readLine meets and not the one an array read meets (fixture IoText).
                afterCR = false;
                return c;
            }
            count(c);
            return c == '\r' ? '\n' : c;
        }
    }

    @Override
    public int read(char[] cbuf, int off, int len) throws IOException {
        synchronized (lock) {
            int got = super.read(cbuf, off, len);
            if (got < 0) {
                endOfInput();
            } else if (got > 0) {
                count(cbuf, off, got);
            }
            return got;
        }
    }

    @Override
    public String readLine() throws IOException {
        synchronized (lock) {
            // A '\r' that read() or an array read consumed has BufferedReader skip a '\n' in this
            // call. An end or an exception takes that order back. The end also forgets the '\r'
            // and an exception keeps it pending (fixture IoText).
            boolean handedOver = afterCR;
            if (handedOver) {
                super.afterCR = true;
            }
            String line = null;
            try {
                line = super.readLine();
            } finally {
                if (handedOver && line == null) {
                    super.afterCR = false;
                }
            }
            afterCR = false;
            if (line != null) {
                lineNumber++;
                midLine = false;
            } else {
                endOfInput();
            }
            return line;
        }
    }

    /** Skips by reading, so the lines passed over are counted. */
    @Override
    public long skip(long n) throws IOException {
        if (n < 0) {
            throw new IllegalArgumentException("skip() value is negative");
        }
        synchronized (lock) {
            char[] passed = new char[(int) Math.min(n, SKIP_CHUNK)];
            long skipped = 0;
            while (skipped < n) {
                int got = read(passed, 0, (int) Math.min(n - skipped, passed.length));
                if (got < 0) {
                    break;
                }
                skipped += got;
            }
            // As on the JVM, an end of input met right after a skip ends no line.
            if (skipped > 0) {
                midLine = false;
            }
            return skipped;
        }
    }

    @Override
    public void mark(int readAheadLimit) throws IOException {
        super.mark(readAheadLimit);
        lineNumberAtMark = lineNumber;
        afterCRAtMark = afterCR;
    }

    @Override
    public void reset() throws IOException {
        super.reset();
        lineNumber = lineNumberAtMark;
        afterCR = afterCRAtMark;
    }
}
