import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Calendar;
import java.util.Date;
import java.util.Formattable;
import java.util.Formatter;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.BiFunction;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

// Every method that takes a format string but Console's (FormatDateConsole), with a constant date format, a constant format without
// dates and a format known only at run time, then user overrides and other callers.
public class FormatDateRoutes {
    static final String CONSTANT = "%tF";

    static class LocaleStream extends PrintStream {
        LocaleStream() {
            super(System.out, true);
        }

        @Override
        public PrintStream format(Locale locale, String format, Object... args) {
            print("[override " + format + "]");
            return super.format(locale, format, args);
        }
    }

    static class Stream extends PrintStream {
        Stream() {
            super(System.out, true);
        }

        @Override
        public PrintStream format(String format, Object... args) {
            print("[override " + format + "]");
            return super.format(format, args);
        }
    }

    static class Writer extends PrintWriter {
        Writer() {
            super(System.out, true);
        }

        @Override
        public PrintWriter format(String format, Object... args) {
            print("[override " + format + "]");
            return super.format(format, args);
        }
    }

    static void every(String runtime, Object value) {
        System.out.println(String.format(runtime, value));
        System.out.println(String.format(Locale.US, runtime, value));
        System.out.println(runtime.formatted(value));
        System.out.println(new Formatter().format(runtime, value));
        System.out.println(new Formatter().format(Locale.US, runtime, value));
        System.out.printf(runtime, value).println();
        System.out.printf(Locale.US, runtime, value).println();
        System.out.format(runtime, value).println();
        System.out.format(Locale.US, runtime, value).println();
        StringWriter text = new StringWriter();
        PrintWriter writer = new PrintWriter(text);
        writer.printf(runtime, value).printf(Locale.US, runtime, value);
        writer.format(runtime, value).format(Locale.US, runtime, value);
        System.out.println(text);
    }

    static void constants(Date date) {
        System.out.println(String.format("%tF", date));
        System.out.println(String.format(Locale.US, "%TB", date));
        System.out.println("%tD".formatted(date));
        System.out.println(CONSTANT.formatted(date));
        System.out.println(new Formatter().format("%tY", date));
        System.out.printf("%ty%n", date);
        System.out.format(Locale.US, "%tm%n", date);
        new PrintWriter(System.out, true).printf("%td%n", date);
    }

    static void constantsWithoutDates(long number) {
        System.out.println(String.format("%d", number));
        System.out.println(String.format(Locale.US, "%08d", number));
        System.out.println("%x".formatted(number));
        System.out.println(new Formatter().format("%o", number));
        System.out.println(new Formatter().format(Locale.US, "%,d", number));
        System.out.printf("%d%n", number);
        System.out.printf(Locale.US, "%d%n", number);
        System.out.format("%d%n", number);
        System.out.format(Locale.US, "%d%n", number);
        PrintWriter writer = new PrintWriter(System.out, true);
        writer.printf("%d%n", number).printf(Locale.US, "%d%n", number);
        writer.format("%d%n", number).format(Locale.US, "%d%n", number);
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"));
        Date date = new Date(1_000_000_000_000L);
        constantsWithoutDates(args.length + 42L);
        constants(date);
        String runtime = args.length > 0 ? args[0] : "%tc";
        every(runtime, date);
        every(runtime, 0L);
        every(runtime.replace('c', 'T'), Calendar.getInstance(TimeZone.getTimeZone("UTC")).getClass().getSimpleName()
                .isEmpty() ? null : date);

        BiFunction<String, Object[], String> reference = String::format;
        System.out.println(reference.apply(runtime, new Object[] {date}));

        LocaleStream localeStream = new LocaleStream();
        localeStream.printf(Locale.US, "%d %tF%n", 0, date);
        localeStream.format(Locale.US, "%d%n", 0);
        localeStream.flush();

        Stream stream = new Stream();
        stream.printf("%d%n", 1L);
        stream.printf("%tF%n", date);
        stream.format("%d%n", 2L);
        stream.printf(Locale.US, "%d%n", 3L);
        stream.flush();
        Writer writer = new Writer();
        writer.printf("%d%n", 4L);
        writer.format("%tF%n", date);
        writer.flush();

        Formattable inner = (formatter, flags, width, precision) -> formatter.format(runtime, date);
        System.out.println(String.format("<%s>", inner));

        System.setProperty("java.util.logging.SimpleFormatter.format", "%4$s %5$s %5$-6s|%n");
        LogRecord record = new LogRecord(Level.INFO, "text");
        System.out.print(new SimpleFormatter().format(record));
        // A date conversion of an argument that is no date makes the format invalid.
        System.setProperty("java.util.logging.SimpleFormatter.format", "%5$tF%n");
        String printed = new SimpleFormatter().format(record);
        System.out.println(printed.substring(printed.indexOf('\n') + 1).trim());
    }
}
