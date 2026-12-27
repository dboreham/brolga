import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.logging.ErrorManager;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Level;
import java.util.logging.StreamHandler;

/**
 * A {@code StreamHandler} whose stream is closed or replaced while a record is being formatted, by
 * another thread and by the formatter itself, and one whose formatter throws.
 */
public class LoggingStreamClose {
    static final class Sink extends OutputStream {
        final String name;
        final StringBuilder text = new StringBuilder();
        int closes;

        Sink(String name) {
            this.name = name;
        }

        @Override
        public void write(int b) {
            text.append(b == '\n' ? '/' : (char) b);
        }

        @Override
        public void close() throws IOException {
            closes++;
        }

        @Override
        public String toString() {
            return name + " [" + text + "] closed " + closes;
        }
    }

    static class Parts extends Formatter {
        Runnable inFormat;
        Runnable inHead;
        Runnable inTail;

        static void run(Runnable action) {
            if (action != null) {
                action.run();
            }
        }

        @Override
        public String format(LogRecord record) {
            run(inFormat);
            return record.getMessage() + "\n";
        }

        @Override
        public String getHead(Handler handler) {
            run(inHead);
            return "head\n";
        }

        @Override
        public String getTail(Handler handler) {
            run(inTail);
            return "tail\n";
        }
    }

    static final class Open extends StreamHandler {
        Open(OutputStream out, Formatter formatter) {
            super(out, formatter);
        }

        void to(OutputStream out) {
            setOutputStream(out);
        }
    }

    static Open handler(Sink sink, Parts parts) {
        Open handler = new Open(sink, parts);
        handler.setErrorManager(new ErrorManager() {
            @Override
            public void error(String message, Exception failure, int code) {
                System.out.println("  error " + code + " " + failure.getClass().getSimpleName());
            }
        });
        return handler;
    }

    static void attempt(String what, Runnable action) {
        try {
            action.run();
            System.out.println("  " + what + " returned");
        } catch (Throwable e) {
            System.out.println("  " + what + " threw " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    static LogRecord record(String message) {
        return new LogRecord(Level.INFO, message);
    }

    static void publish(Handler handler, String message) {
        attempt("publish " + message, () -> handler.publish(record(message)));
    }

    /** One thread waits inside {@code format} while this one runs {@code meanwhile}. */
    static void race(String name, java.util.function.BiConsumer<Open, Sink> meanwhile, boolean earlier)
            throws InterruptedException {
        System.out.println("threads " + name);
        Sink first = new Sink("first");
        Sink second = new Sink("second");
        Parts parts = new Parts();
        Open handler = handler(first, parts);
        if (earlier) {
            publish(handler, "earlier");
        }
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        parts.inFormat = () -> {
            inside.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        };
        Thread other = new Thread(() -> publish(handler, "raced"));
        other.start();
        inside.await();
        meanwhile.accept(handler, second);
        go.countDown();
        other.join();
        System.out.println("  " + first);
        System.out.println("  " + second);
    }

    static Runnable raise(boolean error) {
        return () -> {
            if (error) {
                throw new AssertionError("raised");
            }
            throw new IllegalStateException("raised");
        };
    }

    static void throwing(String part, boolean error, boolean earlier, boolean replace) {
        System.out.println(part + " throws " + (error ? "an error" : "an exception")
                + (earlier ? " after a record" : "") + (replace ? " as the stream is replaced" : ""));
        Sink first = new Sink("first");
        Sink second = new Sink("second");
        Parts parts = new Parts();
        Open handler = handler(first, parts);
        if (earlier) {
            publish(handler, "earlier");
        }
        switch (part) {
            case "format" -> parts.inFormat = raise(error);
            case "head" -> parts.inHead = raise(error);
            default -> parts.inTail = raise(error);
        }
        if (part.equals("tail") || replace) {
            attempt("end", () -> {
                if (replace) {
                    handler.to(second);
                } else {
                    handler.close();
                }
            });
        } else {
            publish(handler, "failing");
        }
        parts.inFormat = null;
        parts.inHead = null;
        parts.inTail = null;
        System.out.println("  " + first + ", loggable " + handler.isLoggable(record("x")));
        publish(handler, "later");
        attempt("close", handler::close);
        attempt("close again", handler::close);
        System.out.println("  " + first);
        System.out.println("  " + second);
    }

    static void within(String part, boolean replace) {
        System.out.println((replace ? "replaced" : "closed") + " from " + part);
        Sink first = new Sink("first");
        Sink second = new Sink("second");
        Parts parts = new Parts();
        Open handler = handler(first, parts);
        Runnable end = () -> {
            parts.inFormat = null;
            parts.inHead = null;
            if (replace) {
                handler.to(second);
            } else {
                handler.close();
            }
        };
        if (part.equals("format")) {
            parts.inFormat = end;
        } else {
            parts.inHead = end;
        }
        publish(handler, "one");
        publish(handler, "two");
        attempt("close", handler::close);
        System.out.println("  " + first);
        System.out.println("  " + second);
    }

    public static void main(String[] args) throws InterruptedException {
        for (boolean earlier : new boolean[] {false, true}) {
            race("close, earlier " + earlier, (handler, second) -> handler.close(), earlier);
            race("replace, earlier " + earlier, (handler, second) -> handler.to(second), earlier);
        }
        for (boolean error : new boolean[] {false, true}) {
            for (boolean earlier : new boolean[] {false, true}) {
                for (String part : new String[] {"format", "head", "tail"}) {
                    throwing(part, error, earlier, false);
                }
                throwing("head", error, earlier, true);
                throwing("tail", error, earlier, true);
            }
        }
        within("format", false);
        within("format", true);
        within("head", false);
    }
}
