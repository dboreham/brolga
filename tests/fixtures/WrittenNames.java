import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.UnsupportedEncodingException;
import java.io.Writer;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.util.AbstractList;
import java.util.Formatter;
import java.util.Locale;
import java.util.Random;
import java.util.ResourceBundle;
import java.util.Spliterator;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;
import java.util.regex.Pattern;

/** Traces through calls that the compiler sends to other methods name what the source calls. */
public class WrittenNames {
    interface Call {
        void run() throws Exception;
    }

    static final class Walked extends AbstractList<String> {
        public String get(int index) {
            return "x";
        }

        public int size() {
            return 1;
        }

        @Override
        public Spliterator<String> spliterator() {
            throw new IllegalStateException();
        }
    }

    /** How many frames of that name the trace has, or whether it has one. */
    static void report(String label, String type, String method, Call call) {
        try {
            call.run();
            System.out.println(label + " returned");
        } catch (Exception e) {
            int frames = 0;
            for (StackTraceElement frame : e.getStackTrace()) {
                if (frame.getMethodName().startsWith("__")) {
                    System.out.println("internal name in " + frame.getClassName());
                }
                if (frame.getClassName().equals(type) && frame.getMethodName().equals(method)) {
                    frames++;
                }
            }
            // The JVM's split with a limit has a second frame, of a private method of its own.
            Object found = label.equals("split limit") ? frames > 0 : frames;
            System.out.println(label + " " + e.getClass().getSimpleName() + " " + found);
        }
    }

    /** Walks from inside a step of the library, and from inside a step below a method. */
    static void walk(String label, String method) {
        StackWalker.getInstance().walk(frames -> {
            var names = frames.map(StackWalker.StackFrame::getMethodName).toList();
            System.out.println(label + " walk " + names.stream().filter(method::equals).count() + " "
                    + names.stream().anyMatch(name -> name.startsWith("__")));
            return null;
        });
    }

    static final class Temporal implements TemporalAccessor {
        public boolean isSupported(TemporalField field) {
            walk("step", "format");
            throw new IllegalStateException();
        }

        public long getLong(TemporalField field) {
            return 0;
        }
    }

    static final class Streamed extends AbstractList<String> {
        public String get(int index) {
            return "x";
        }

        public int size() {
            return 1;
        }

        @Override
        public Spliterator<String> spliterator() {
            walk("step below", "stream");
            return super.spliterator();
        }
    }

    public static void main(String[] args) {
        char[] chars = {'a'};
        byte[] bytes = {65};
        report("chars", "java.lang.String", "<init>", () -> new String(chars, -1, 1));
        report("charset", "java.lang.String", "<init>", () -> new String(bytes, "bogus"));
        report("matches", "java.lang.String", "matches", () -> "a".matches("("));
        report("split", "java.lang.String", "split", () -> "a".split("(("));
        report("split limit", "java.lang.String", "split", () -> "a".split("((", 2));
        report("delimiters", "java.lang.String", "splitWithDelimiters",
                () -> "a".splitWithDelimiters("((", 0));
        report("replaceAll", "java.lang.String", "replaceAll", () -> "a".replaceAll("((", "b"));
        report("replaceFirst", "java.lang.String", "replaceFirst",
                () -> "a".replaceFirst("((", "b"));
        report("pattern", "java.util.regex.Pattern", "matches", () -> Pattern.matches("((", "a"));
        report("format", "java.text.MessageFormat", "format", () -> MessageFormat.format("{", 1));
        report("applyPattern", "java.text.MessageFormat", "applyPattern",
                () -> new MessageFormat("{0}").applyPattern("{"));
        report("constructor", "java.text.MessageFormat", "<init>", () -> new MessageFormat("{"));
        report("bundle", "java.util.ResourceBundle", "getBundle",
                () -> ResourceBundle.getBundle("none"));
        report("stream", "java.util.Collection", "stream", () -> new Walked().stream());
        try {
            new Walked().stream();
        } catch (IllegalStateException e) {
            int streams = 0;
            for (StackTraceElement frame : e.getStackTrace()) {
                if (frame.getMethodName().equals("stream")) {
                    streams++;
                }
            }
            System.out.println("stream frames " + streams);
        }
        // A format string that is a constant and one chosen here run different entries.
        String chosen = args.length > 0 ? args[0] : "%d";
        report("format", "java.lang.String", "format", () -> String.format("%d", "x"));
        report("format chosen", "java.lang.String", "format", () -> String.format(chosen, "x"));
        report("format locale", "java.lang.String", "format",
                () -> String.format(Locale.ROOT, chosen, "x"));
        report("formatted", "java.lang.String", "formatted", () -> "%d".formatted("x"));
        report("formatted chosen", "java.lang.String", "formatted", () -> chosen.formatted("x"));
        report("date chosen", "java.lang.String", "format",
                () -> String.format("%tH", LocalDate.EPOCH));
        for (String entry : new String[] {"String.format", "String.formatted"}) {
            report("frames under " + entry, "java.util.Formatter", "format", () -> {
                if (entry.endsWith("formatted")) {
                    chosen.formatted("x");
                } else {
                    String.format(chosen, "x");
                }
            });
        }
        report("formatter", "java.util.Formatter", "format",
                () -> new Formatter().format("%d", "x"));
        report("formatter chosen", "java.util.Formatter", "format",
                () -> new Formatter().format(chosen, "x"));
        report("formatter locale", "java.util.Formatter", "format",
                () -> new Formatter().format(Locale.ROOT, "%d", "x"));
        report("formatter locale chosen", "java.util.Formatter", "format",
                () -> new Formatter().format(Locale.ROOT, chosen, "x"));
        PrintStream stream = new PrintStream(OutputStream.nullOutputStream());
        PrintWriter writer = new PrintWriter(Writer.nullWriter());
        report("stream format", "java.io.PrintStream", "format", () -> stream.format("%d", "x"));
        report("stream locale", "java.io.PrintStream", "format",
                () -> stream.format(Locale.ROOT, "%d", "x"));
        report("stream locale chosen", "java.io.PrintStream", "format",
                () -> stream.format(Locale.ROOT, chosen, "x"));
        report("stream printf", "java.io.PrintStream", "printf", () -> stream.printf("%d", "x"));
        report("under stream printf", "java.io.PrintStream", "format",
                () -> stream.printf("%d", "x"));
        report("under stream formatter", "java.util.Formatter", "format",
                () -> stream.printf("%d", "x"));
        report("writer format", "java.io.PrintWriter", "format", () -> writer.format("%d", "x"));
        report("writer locale chosen", "java.io.PrintWriter", "format",
                () -> writer.format(Locale.ROOT, chosen, "x"));
        report("writer printf", "java.io.PrintWriter", "printf", () -> writer.printf("%d", "x"));
        report("under writer formatter", "java.util.Formatter", "format",
                () -> writer.printf("%d", "x"));
        report("message dates", "java.text.MessageFormat", "format",
                () -> MessageFormat.format("{0,date}", "x"));
        report("apply dates", "java.text.MessageFormat", "applyPattern",
                () -> new MessageFormat("{0}").applyPattern("{0,time,'{'}{"));
        report("ints", "java.util.Random", "ints", () -> new Random().ints(-1));
        report("step", "java.lang.String", "format",
                () -> String.format("%tH", new Temporal()));
        System.out.println(new Streamed().stream().count());
        Object walker = new Object() {
            @Override
            public String toString() {
                return StackWalker.getInstance().walk(frames -> frames
                        .filter(f -> f.getClassName().equals("java.text.MessageFormat"))
                        .anyMatch(f -> f.getMethodName().equals("format"))) ? "in format" : "lost";
            }
        };
        System.out.println(MessageFormat.format("{0}", walker));
        LogRecord record = new LogRecord(Level.INFO, "{0}");
        record.setParameters(new Object[] {walker});
        System.out.println(new SimpleFormatter().formatMessage(record));
    }
}
