package java.util.logging;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Locale;
import java.util.UnknownFormatConversionException;
import brolga.internal.LogZone;

/**
 * Formats a record with the format the system property
 * {@code java.util.logging.SimpleFormatter.format} names when the formatter is created, or with
 * the JDK's default two-line format. The arguments are those the JDK documents: the time, the
 * source, the logger's name, the level, the message and the thrown exception.
 *
 * <p>The time supports the {@code %t} and {@code %T} conversions of {@link CivilTime}, and under
 * any other conversion it is the {@code ZonedDateTime} in the default zone. {@code %tZ},
 * {@code %tc} and the {@code ZonedDateTime} need {@code java.time}'s zones, which a program links
 * only when it calls {@code System.setProperty} with the format's name as a constant key, or calls
 * {@code TimeZone.setDefault} ({@link LogZone}). When a format needs them and they are not linked,
 * because it reached the program in another way such as a {@code -D} option in
 * {@code JAVA_TOOL_OPTIONS}, or the format locale has no zone names, the record is printed in the
 * default format, and the first such record prints a two-line notice on standard error that says
 * what is missing and how to get it. No record is lost, even when printing the notice fails.
 * The source is the logger's name unless the record names a source class. A record from a
 * {@code System.Logger} names its caller, and a {@code Logger} call's caller is never inferred.
 * The thrown exception prints as {@code printStackTrace} prints it.
 */
public class SimpleFormatter extends Formatter {
    private static final String FORMAT_PROPERTY = "java.util.logging.SimpleFormatter.format";
    private static final String DEFAULT_FORMAT =
            "%1$tb %1$td, %1$tY %1$tl:%1$tM:%1$tS %1$Tp %2$s%n%4$s: %5$s%6$s%n";

    /** Whether a record has fallen back to the default format, which says so once. */
    private static boolean noticed;

    private final String format;

    public SimpleFormatter() {
        format = configuredFormat();
    }

    private static String configuredFormat() {
        String configured = System.getProperty(FORMAT_PROPERTY);
        if (configured == null) {
            return DEFAULT_FORMAT;
        }
        try {
            long millis = System.currentTimeMillis();
            render(configured, Math.floorDiv(millis, 1000L), Math.floorMod(millis, 1000) * 1_000_000, true,
                    "", "", "", "", "");
            return configured;
        } catch (IllegalArgumentException e) {
            return DEFAULT_FORMAT;
        }
    }

    @Override
    public String format(LogRecord record) {
        long epochSecond = record.__jrtEpochSecond();
        int nano = record.__jrtNano();
        // A record's class sees its getters called in the order of these statements.
        String source = source(record);
        String message = formatMessage(record);
        String trace = backtrace(record);
        Object[] rest = { source, record.getLoggerName(), record.getLevel().toString(), message, trace };
        try {
            return render(format, epochSecond, nano, false, rest);
        } catch (LogZone.Unavailable e) {
            notice(e.getMessage());
            return render(DEFAULT_FORMAT, epochSecond, nano, false, rest);
        }
    }

    /** The record's source class, with its method when it has one, or else the logger's name. */
    private static String source(LogRecord record) {
        String type = record.getSourceClassName();
        if (type == null) {
            return record.getLoggerName();
        }
        String method = record.getSourceMethodName();
        return method == null ? type : type + " " + method;
    }

    /** The thrown exception as {@code printStackTrace} prints it, on a new line, or nothing. */
    private static String backtrace(LogRecord record) {
        if (record.getThrown() == null) {
            return "";
        }
        StringWriter text = new StringWriter();
        text.write(System.lineSeparator());
        PrintWriter writer = new PrintWriter(text);
        record.getThrown().printStackTrace(writer);
        // As on the JVM, a printStackTrace that keeps the writer finds it closed, unless it threw.
        writer.close();
        return text.toString();
    }

    /**
     * Prints {@code text} on standard error the first time a record falls back. Nothing it does
     * can lose the record: a null {@code System.err} is skipped, and what the print throws is
     * dropped.
     */
    private static void notice(String text) {
        if (noticed) {
            return;
        }
        noticed = true;
        try {
            PrintStream err = System.err;
            if (err != null) {
                err.println("SimpleFormatter: " + text);
            }
        } catch (Throwable ignored) {
            // The record matters more than the notice.
        }
    }

    /**
     * Expands {@code format}: date and time conversions of argument 1 become text, and every
     * other specifier gets an explicit argument index so that {@link String#format} still
     * numbers them as written. With {@code checkOnly} the result only shows whether the format
     * is valid: the zone's name is empty, and the time under another conversion is a plain
     * object, which every conversion checks as it checks a {@code ZonedDateTime}.
     */
    private static String render(String format, long epochSecond, int nano, boolean checkOnly,
            Object... rest) {
        LogZone zone = LogZone.current();
        CivilTime civil = null;
        boolean timeObject = false;
        StringBuilder out = new StringBuilder();
        int ordinary = 0;
        int last = 0;
        int i = 0;
        while (i < format.length()) {
            char c = format.charAt(i);
            if (c != '%') {
                out.append(c);
                i++;
                continue;
            }
            int start = i++;
            int index = 0;
            boolean relative = false;
            int digits = i;
            while (digits < format.length() && Character.isDigit(format.charAt(digits))) {
                digits++;
            }
            if (digits > i && digits < format.length() && format.charAt(digits) == '$') {
                index = Integer.parseInt(format.substring(i, digits));
                i = digits + 1;
                if (index == 0) {
                    throw new UnknownFormatConversionException(format.substring(start, i));
                }
            } else if (i < format.length() && format.charAt(i) == '<') {
                relative = true;
                i++;
            }
            int body = i;
            while (i < format.length() && "-#+ 0,(.0123456789".indexOf(format.charAt(i)) >= 0) {
                i++;
            }
            if (i >= format.length()) {
                throw new UnknownFormatConversionException("%");
            }
            char conversion = format.charAt(i);
            boolean dated = conversion == 't' || conversion == 'T';
            if (dated) {
                i++;
                if (i >= format.length()) {
                    throw new UnknownFormatConversionException(String.valueOf(conversion));
                }
            }
            i++;
            if (!dated && (conversion == '%' || conversion == 'n')) {
                out.append(format, start, i);
                continue;
            }
            int arg = index > 0 ? index : relative ? last : ++ordinary;
            last = arg;
            if (dated && arg == 1) {
                // A time takes the '-' flag and a width, which %s checks and applies.
                String layout = format.substring(body, i - 2);
                if (layout.indexOf('.') >= 0) {
                    throw new UnknownFormatConversionException(format.substring(start, i));
                }
                if (civil == null) {
                    civil = new CivilTime(epochSecond, nano, zone, checkOnly);
                }
                String text = civil.format(format.charAt(i - 1));
                if (conversion == 'T') {
                    text = text.toUpperCase(Locale.ROOT);
                }
                if (!layout.isEmpty()) {
                    text = String.__jrtFormat("%" + layout + "s", text);
                }
                out.append(text.replace("%", "%%"));
            } else {
                timeObject |= arg == 1;
                out.append('%').append(arg).append('$').append(format, body, i);
            }
        }
        Object[] args = new Object[rest.length + 1];
        System.arraycopy(rest, 0, args, 1, rest.length);
        if (timeObject) {
            args[0] = checkOnly ? new Object() : zone.dateTime(epochSecond, nano);
        }
        // Date-free: the arguments here are text, or the time under a conversion other than %t.
        return String.__jrtFormat(out.toString(), args);
    }
}
