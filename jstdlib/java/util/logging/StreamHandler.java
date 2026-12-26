package java.util.logging;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Writes formatted records to an output stream, in UTF-8, after the formatter's head. */
public class StreamHandler extends Handler {
    private Writer writer;
    private boolean wroteHead;

    public StreamHandler() {
        setLevel(Level.INFO);
        setFormatter(new SimpleFormatter());
    }

    public StreamHandler(OutputStream out, Formatter formatter) {
        setLevel(Level.INFO);
        setFormatter(formatter);
        setOutputStream(out);
    }

    /** Switches to {@code out}, first writing the tail to the current stream and closing it. */
    protected synchronized void setOutputStream(OutputStream out) throws SecurityException {
        Objects.requireNonNull(out);
        closeWriter();
        writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        wroteHead = false;
    }

    /** Formats without this handler's lock, and writes and remembers the head under it. */
    @Override
    public void publish(LogRecord record) {
        if (!isLoggable(record)) {
            return;
        }
        Formatter formatter = getFormatter();
        int failure = ErrorManager.FORMAT_FAILURE;
        try {
            String text = formatter.format(record);
            failure = ErrorManager.WRITE_FAILURE;
            synchronized (this) {
                writeHead(formatter);
                writer.write(text);
            }
        } catch (Exception e) {
            reportError(null, e, failure);
        }
    }

    /** Writes the formatter's head, unless the current stream has it already. */
    private void writeHead(Formatter formatter) throws IOException {
        if (!wroteHead) {
            writer.write(formatter.getHead(this));
            wroteHead = true;
        }
    }

    @Override
    public boolean isLoggable(LogRecord record) {
        return writer != null && record != null && super.isLoggable(record);
    }

    @Override
    public synchronized void flush() {
        if (writer != null) {
            try {
                writer.flush();
            } catch (Exception e) {
                reportError(null, e, ErrorManager.FLUSH_FAILURE);
            }
        }
    }

    @Override
    public synchronized void close() throws SecurityException {
        closeWriter();
    }

    /** Writes the head if nothing was written, then the tail, and closes the stream. */
    private void closeWriter() {
        if (writer == null) {
            return;
        }
        Formatter formatter = getFormatter();
        try {
            writeHead(formatter);
            writer.write(formatter.getTail(this));
            writer.flush();
            writer.close();
        } catch (Exception e) {
            reportError(null, e, ErrorManager.CLOSE_FAILURE);
        }
        writer = null;
    }
}
