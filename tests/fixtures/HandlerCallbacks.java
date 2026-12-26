import java.io.*;
import java.util.logging.*;

/** {@code StreamHandler.publish} and {@code SimpleFormatter.format} seen from their callbacks. */
public class HandlerCallbacks {
    static class Target extends ByteArrayOutputStream {
        final String name;

        Target(String name) {
            this.name = name;
        }

        @Override
        public void close() {
            System.out.println("    close " + name + " holds " + this);
        }
    }

    static class Recorded extends StreamHandler {
        Recorded(OutputStream out, Formatter formatter) {
            super(out, formatter);
            setErrorManager(new ErrorManager() {
                @Override
                public void error(String message, Exception e, int code) {
                    System.out.println("    error " + message + " " + e.getClass().getSimpleName() + " " + code);
                }
            });
        }

        void to(OutputStream out) {
            setOutputStream(out);
        }

        @Override
        public void reportError(String message, Exception e, int code) {
            System.out.println("    report, locked " + Thread.holdsLock(this));
            super.reportError(message, e, code);
        }
    }

    /** Runs a hook in the next call of format or getHead, once. */
    static class Hooked extends Formatter {
        Runnable inFormat;
        Runnable inHead;
        String name = "";

        public String format(LogRecord record) {
            Runnable run = inFormat;
            inFormat = null;
            if (run != null) {
                run.run();
            }
            return "<" + record.getMessage() + name + ">";
        }

        @Override
        public String getHead(Handler handler) {
            System.out.println("    head, locked " + Thread.holdsLock(handler));
            Runnable run = inHead;
            inHead = null;
            if (run != null) {
                run.run();
            }
            return "H" + name;
        }

        @Override
        public String getTail(Handler handler) {
            return "T" + name;
        }
    }

    static LogRecord record(String message) {
        return new LogRecord(Level.SEVERE, message);
    }

    static void publish(Handler handler, String message) {
        try {
            handler.publish(record(message));
        } catch (RuntimeException e) {
            System.out.println("    threw " + e.getClass().getSimpleName());
        }
    }

    static void handlers() {
        for (String what : new String[] {"nested in head", "nested in format", "close in format",
                "switch in format", "close in head", "switch in head", "format throws", "head throws",
                "formatter changes"}) {
            System.out.println(what);
            Hooked formatter = new Hooked();
            Target first = new Target("a");
            Target second = new Target("b");
            Recorded handler = new Recorded(first, formatter);
            Runnable fail = () -> {
                throw new IllegalStateException();
            };
            switch (what) {
                case "nested in head" -> formatter.inHead = () -> publish(handler, "nested");
                case "nested in format" -> formatter.inFormat = () -> publish(handler, "nested");
                case "close in format" -> formatter.inFormat = handler::close;
                case "switch in format" -> formatter.inFormat = () -> handler.to(second);
                case "close in head" -> formatter.inHead = handler::close;
                case "switch in head" -> formatter.inHead = () -> handler.to(second);
                case "format throws" -> formatter.inFormat = fail;
                case "head throws" -> formatter.inHead = fail;
                default -> formatter.inFormat = () -> {
                    Hooked other = new Hooked();
                    other.name = "other";
                    handler.setFormatter(other);
                };
            }
            publish(handler, "outer");
            publish(handler, "next");
            handler.close();
            System.out.println("    a=" + first + " b=" + second);
        }
        Recorded broken = new Recorded(new Target("c"), new Hooked()) {
            @Override
            public Formatter getFormatter() {
                throw new UnsupportedOperationException();
            }
        };
        publish(broken, "x");
    }

    static void formats() {
        System.setProperty("java.util.logging.SimpleFormatter.format", "%2$s %3$s %4$s %4$h %5$s [%6$s]%n");
        SimpleFormatter formatter = new SimpleFormatter();
        Level level = new Level("MINE", 850) {
            @Override
            public String getLocalizedName() {
                return "localized";
            }

            @Override
            public int hashCode() {
                return 1;
            }
        };
        System.out.print(formatter.format(new LogRecord(level, "custom level")));
        LogRecord traced = new LogRecord(Level.INFO, "traced") {
            @Override
            public String getSourceClassName() {
                return "C";
            }

            @Override
            public String getSourceMethodName() {
                return "m";
            }
        };
        traced.setThrown(new Exception() {
            @Override
            public void printStackTrace(PrintWriter writer) {
                writer.print("trace");
            }
        });
        System.out.print(formatter.format(traced));

        // The writer a trace is printed to is closed afterwards, unless the printing threw.
        for (boolean fails : new boolean[] {false, true}) {
            PrintWriter[] kept = new PrintWriter[1];
            LogRecord record = new LogRecord(Level.INFO, "kept writer");
            record.setThrown(new Exception() {
                @Override
                public void printStackTrace(PrintWriter writer) {
                    kept[0] = writer;
                    if (fails) {
                        throw new IllegalStateException("trace");
                    }
                }
            });
            try {
                formatter.format(record);
            } catch (IllegalStateException e) {
                System.out.println("threw " + e.getMessage());
            }
            kept[0].write("after");
            System.out.println("closed " + kept[0].checkError());
        }
    }

    public static void main(String[] args) {
        handlers();
        formats();
    }
}
