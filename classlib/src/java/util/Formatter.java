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
 *  Changed by the brolgac project: renamed from TeaVM's TFormatter to java.util.Formatter,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.Flushable;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.text.DecimalFormatSymbols;

// brolgac: TeaVM's constructors and life cycle are kept. The specifier parser and every
// conversion are written for this project, because TeaVM's lacked %e, %g, %a, BigInteger and
// BigDecimal, and checked flags in a different order from the JDK. The order of checks and the
// messages come from probes on the JDK. Date and time conversions are in DateConversions.
public final class Formatter implements Closeable, Flushable {
    public enum BigDecimalLayoutForm {
        SCIENTIFIC,
        DECIMAL_FLOAT
    }

    /** The date and time conversions, or null while only date-free formats have run. */
    private static DateConversions dates;

    private final Locale locale;
    private Appendable out;
    private IOException ioException;

    public Formatter() {
        this(new StringBuilder(), Locale.getDefault(Locale.Category.FORMAT));
    }

    public Formatter(Appendable a) {
        this(a, Locale.getDefault(Locale.Category.FORMAT));
    }

    public Formatter(Locale l) {
        this(new StringBuilder(), l);
    }

    public Formatter(Appendable a, Locale l) {
        out = a == null ? new StringBuilder() : a;
        locale = l;
    }

    public Formatter(PrintStream ps) {
        this((Appendable) Objects.requireNonNull(ps), Locale.getDefault(Locale.Category.FORMAT));
    }

    public Formatter(OutputStream os) {
        this(new BufferedWriter(new OutputStreamWriter(os)), Locale.getDefault(Locale.Category.FORMAT));
    }

    public Formatter(OutputStream os, String csn) throws UnsupportedEncodingException {
        this(os, csn, Locale.getDefault(Locale.Category.FORMAT));
    }

    public Formatter(OutputStream os, String csn, Locale l) throws UnsupportedEncodingException {
        this(new BufferedWriter(new OutputStreamWriter(os, csn)), l);
    }

    public Formatter(OutputStream os, Charset charset, Locale l) {
        this(new BufferedWriter(new OutputStreamWriter(os, Objects.requireNonNull(charset))), l);
    }

    public Locale locale() {
        requireOpen();
        return locale;
    }

    public Appendable out() {
        requireOpen();
        return out;
    }

    private void requireOpen() {
        if (out == null) {
            throw new FormatterClosedException();
        }
    }

    @Override
    public String toString() {
        requireOpen();
        return out.toString();
    }

    @Override
    public void flush() {
        requireOpen();
        if (out instanceof Flushable) {
            try {
                ((Flushable) out).flush();
            } catch (IOException e) {
                ioException = e;
            }
        }
    }

    @Override
    public void close() {
        if (out == null) {
            return;
        }
        try {
            if (out instanceof Closeable) {
                ((Closeable) out).close();
            }
        } catch (IOException e) {
            ioException = e;
        } finally {
            out = null;
        }
    }

    public IOException ioException() {
        return ioException;
    }

    /**
     * Installs the date and time conversions. Every JDK method that takes a format string calls it;
     * their {@code __jrt} twins, which the compiler picks for a constant format without {@code %t},
     * do not (frontend {@code format_calls}).
     */
    public static void __jrtDates() {
        if (dates == null) {
            dates = new CalendarConversions();
        }
    }

    public Formatter format(String format, Object... args) {
        __jrtDates();
        return __jrtFormat(locale, format, args);
    }

    public Formatter format(Locale l, String format, Object... args) {
        __jrtDates();
        return print(l, format, args);
    }

    public Formatter __jrtFormat(String format, Object... args) {
        return __jrtFormat(locale, format, args);
    }

    public Formatter __jrtFormat(Locale l, String format, Object... args) {
        return print(l, format, args);
    }

    // The body under a name of its own, so a trace has as many "format" frames as the JVM's (fixture WrittenNames).
    private Formatter print(Locale l, String format, Object[] args) {
        requireOpen();
        List<Object> pieces = directives(format);
        Printer printer = new Printer(this, l, args);
        try {
            // By probe, a target gets literal text as a range of the format string (fixture IoText). No
            // program can tell at a StringBuilder or a plain PrintStream, which get the piece cut already.
            boolean ranged = !(out instanceof StringBuilder) && out.getClass() != java.io.PrintStream.class;
            // Where the literal text that comes next starts in the format string.
            int at = 0;
            for (Object piece : pieces) {
                if (piece instanceof Directive directive) {
                    printer.emit(directive);
                    at = directive.end;
                } else if (ranged) {
                    out.append(format, at, at + ((String) piece).length());
                } else {
                    out.append((String) piece);
                }
            }
        } catch (IOException e) {
            ioException = e;
        }
        return this;
    }

    private static final int LEFT = 1;
    private static final int ALTERNATE = 2;
    private static final int PLUS = 4;
    private static final int SPACE = 8;
    private static final int ZERO = 16;
    private static final int GROUP = 32;
    private static final int PAREN = 64;
    private static final int PREVIOUS = 128;

    /** Flag characters, in the order the JDK lists them in messages; bit i is character i. */
    private static final String FLAG_CHARS = "-#+ 0,(<";

    private static final String CONVERSIONS = "bBhHsScCdoxXeEfgGaA%n";
    private static final String TIME_FIELDS = "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc";

    private static String flagText(int flags) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < FLAG_CHARS.length(); i++) {
            if ((flags & (1 << i)) != 0) {
                text.append(FLAG_CHARS.charAt(i));
            }
        }
        return text.toString();
    }

    /** Splits a format string into literal strings and directives, checking every directive. */
    private static List<Object> directives(String format) {
        List<Object> pieces = new ArrayList<>();
        int length = format.length();
        int i = 0;
        while (i < length) {
            int percent = format.indexOf('%', i);
            if (percent < 0) {
                pieces.add(format.substring(i));
                break;
            }
            if (percent > i) {
                pieces.add(format.substring(i, percent));
            }
            Directive directive = new Directive();
            i = directive.read(format, percent + 1);
            directive.end = i;
            pieces.add(directive);
        }
        return pieces;
    }

    /** One parsed format specifier. */
    private static final class Directive {
        /** The 1-based explicit argument index, or 0 when the specifier has none. */
        int argument;
        int flags;
        int width = -1;
        int precision = -1;
        /** The conversion in lower case. */
        char conversion;
        boolean upper;
        /** The suffix of a date and time conversion, or 0. */
        char timeField;
        /** The index in the format string just past this directive. */
        int end;

        /**
         * Reads one directive. A bad index, flag, width or precision is reported only once the
         * directive is known to end in a conversion; an incomplete directive is an unknown conversion.
         */
        int read(String format, int start) {
            int length = format.length();
            int i = start;
            IllegalFormatException pending = null;
            int digitsEnd = skipDigits(format, i);
            if (digitsEnd > i && digitsEnd < length && format.charAt(digitsEnd) == '$') {
                argument = count(format, i, digitsEnd);
                if (argument <= 0) {
                    pending = new IllegalFormatArgumentIndexException(argument);
                }
                i = digitsEnd + 1;
            }
            while (i < length) {
                char c = format.charAt(i);
                int index = FLAG_CHARS.indexOf(c);
                if (index < 0) {
                    break;
                }
                if ((flags & (1 << index)) != 0 && pending == null) {
                    pending = new DuplicateFormatFlagsException(String.valueOf(c));
                }
                flags |= 1 << index;
                i++;
            }
            int widthEnd = skipDigits(format, i);
            if (widthEnd > i) {
                width = count(format, i, widthEnd);
                if (width < 0 && pending == null) {
                    pending = new IllegalFormatWidthException(width);
                }
                i = widthEnd;
            }
            if (i < length && format.charAt(i) == '.') {
                int precisionEnd = skipDigits(format, i + 1);
                if (precisionEnd == i + 1) {
                    throw unknown(format, start);
                }
                precision = count(format, i + 1, precisionEnd);
                if (precision < 0 && pending == null) {
                    pending = new IllegalFormatPrecisionException(precision);
                }
                i = precisionEnd;
            }
            if (i >= length) {
                throw unknown(format, start);
            }
            char c = format.charAt(i++);
            boolean time = c == 't' || c == 'T';
            if (time) {
                if (i >= length || !isAsciiLetter(format.charAt(i)) && format.charAt(i) != '%') {
                    throw new UnknownFormatConversionException(String.valueOf(c));
                }
                timeField = format.charAt(i++);
            } else if (!isAsciiLetter(c) && c != '%') {
                throw unknown(format, start);
            }
            if (pending != null) {
                throw pending;
            }
            if (time) {
                // By probe, a precision is reported before an unknown suffix, and flags after it.
                if (precision >= 0) {
                    throw new IllegalFormatPrecisionException(precision);
                }
                if (TIME_FIELDS.indexOf(timeField) < 0) {
                    throw new UnknownFormatConversionException(String.valueOf(c) + timeField);
                }
            } else if (CONVERSIONS.indexOf(c) < 0) {
                throw new UnknownFormatConversionException(String.valueOf(c));
            }
            upper = c >= 'A' && c <= 'Z';
            conversion = Character.toLowerCase(c);
            check();
            return i;
        }

        private static UnknownFormatConversionException unknown(String format, int start) {
            char c = start < format.length() ? format.charAt(start) : '%';
            return new UnknownFormatConversionException(String.valueOf(c));
        }

        private static boolean isAsciiLetter(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
        }

        private static int skipDigits(String format, int i) {
            while (i < format.length() && format.charAt(i) >= '0' && format.charAt(i) <= '9') {
                i++;
            }
            return i;
        }

        /** The decimal number in format[from, to), or Integer.MIN_VALUE when it does not fit an int. */
        private static int count(String format, int from, int to) {
            long value = 0;
            for (int i = from; i < to; i++) {
                value = value * 10 + (format.charAt(i) - '0');
                if (value > Integer.MAX_VALUE) {
                    return Integer.MIN_VALUE;
                }
            }
            return (int) value;
        }

        private void check() {
            switch (conversion) {
                case '%' -> {
                    rejectPrecision();
                    if ((flags & ~LEFT) != 0) {
                        throw new IllegalFormatFlagsException(flagText(flags));
                    }
                    requireWidth(LEFT);
                }
                case 'n' -> {
                    rejectPrecision();
                    if (width >= 0) {
                        throw new IllegalFormatWidthException(width);
                    }
                    if (flags != 0) {
                        throw new IllegalFormatFlagsException(flagText(flags));
                    }
                }
                case 'b', 'h' -> {
                    mismatch(flags & ALTERNATE);
                    requireWidth(LEFT);
                    mismatch(flags & ~(LEFT | PREVIOUS));
                }
                case 's' -> {
                    requireWidth(LEFT);
                    mismatch(flags & ~(LEFT | PREVIOUS | ALTERNATE));
                }
                case 'c', 't' -> {
                    rejectPrecision();
                    mismatch(flags & ~(LEFT | PREVIOUS));
                    requireWidth(LEFT);
                }
                case 'd', 'o', 'x' -> {
                    requireWidth(LEFT | ZERO);
                    rejectConflicts();
                    rejectPrecision();
                    mismatch(flags & (conversion == 'd' ? ALTERNATE : GROUP));
                }
                case 'e', 'f', 'g', 'a' -> {
                    requireWidth(LEFT | ZERO);
                    rejectConflicts();
                    mismatch(flags & switch (conversion) {
                        case 'e' -> GROUP;
                        case 'g' -> ALTERNATE;
                        case 'a' -> GROUP | PAREN;
                        default -> 0;
                    });
                }
                default -> throw new IllegalStateException("conversion " + conversion);
            }
        }

        private void rejectPrecision() {
            if (precision >= 0) {
                throw new IllegalFormatPrecisionException(precision);
            }
        }

        private void requireWidth(int needing) {
            if ((flags & needing) != 0 && width < 0) {
                throw new MissingFormatWidthException(toString());
            }
        }

        /** Rejects '+' with ' ' and '-' with '0'. The message lists an uppercase conversion's '^' after '-'. */
        private void rejectConflicts() {
            if ((flags & (PLUS | SPACE)) == (PLUS | SPACE) || (flags & (LEFT | ZERO)) == (LEFT | ZERO)) {
                String text = flagText(flags);
                if (upper) {
                    int at = has(LEFT) ? 1 : 0;
                    text = text.substring(0, at) + '^' + text.substring(at);
                }
                throw new IllegalFormatFlagsException(text);
            }
        }

        /**
         * The message names the conversion in lower case, even for an uppercase one, and a date and
         * time conversion by its suffix.
         */
        void mismatch(int bad) {
            if (bad != 0) {
                throw new FormatFlagsConversionMismatchException(flagText(bad), timeField != 0 ? timeField : conversion);
            }
        }

        boolean has(int flag) {
            return (flags & flag) != 0;
        }

        /** The directive as messages show it. A literal percent takes no argument, so it shows no index. */
        @Override
        public String toString() {
            StringBuilder text = new StringBuilder("%").append(flagText(flags));
            if (argument > 0 && !has(PREVIOUS) && conversion != '%') {
                text.append(argument).append('$');
            }
            if (width >= 0) {
                text.append(width);
            }
            if (precision >= 0) {
                text.append('.').append(precision);
            }
            if (timeField != 0) {
                text.append(upper ? 'T' : 't').append(timeField);
            } else {
                text.append(upper ? Character.toUpperCase(conversion) : conversion);
            }
            return text.toString();
        }
    }

    /** Prints directives for one call to format, tracking which argument comes next. */
    private static final class Printer {
        private final Formatter formatter;
        private final Locale locale;
        private final Object[] args;
        private int ordinary;
        private int last = -1;
        private DecimalFormatSymbols symbols;

        Printer(Formatter formatter, Locale locale, Object[] args) {
            this.formatter = formatter;
            this.locale = locale;
            this.args = args;
        }

        void emit(Directive d) throws IOException {
            switch (d.conversion) {
                case '%' -> pad(d, "%");
                case 'n' -> formatter.out.append(System.lineSeparator());
                default -> writeArgument(d, argument(d));
            }
        }

        /** The formatter a Formattable writes through, reporting this call's locale. */
        private Formatter callbackFormatter() {
            return Objects.equals(locale, formatter.locale) ? formatter : new Formatter(formatter.out, locale);
        }

        private Object argument(Directive d) {
            int index;
            if (d.has(PREVIOUS)) {
                if (last < 0) {
                    throw new MissingFormatArgumentException(d.toString());
                }
                index = last;
            } else if (d.argument > 0) {
                index = d.argument - 1;
            } else {
                index = ordinary++;
            }
            if (args != null && index >= args.length) {
                throw new MissingFormatArgumentException(d.toString());
            }
            last = index;
            return args == null ? null : args[index];
        }

        private void writeArgument(Directive d, Object arg) throws IOException {
            if (d.timeField != 0) {
                writeTime(d, arg);
                return;
            }
            switch (d.conversion) {
                case 'b' -> text(d, arg == null ? "false" : arg instanceof Boolean b ? b.toString() : "true");
                case 'h' -> text(d, arg == null ? "null" : Integer.toHexString(arg.hashCode()));
                case 's' -> {
                    if (arg instanceof Formattable formattable) {
                        int flags = (d.has(LEFT) ? FormattableFlags.LEFT_JUSTIFY : 0)
                                | (d.upper ? FormattableFlags.UPPERCASE : 0)
                                | (d.has(ALTERNATE) ? FormattableFlags.ALTERNATE : 0);
                        formattable.formatTo(callbackFormatter(), flags, d.width, d.precision);
                    } else {
                        d.mismatch(d.flags & ALTERNATE);
                        String s = String.valueOf(arg);

                        // brolgac: a toString() that returns null goes straight to the Appendable
                        // when nothing is applied to it, and throws NullPointerException otherwise.
                        if (s == null && d.width < 0 && d.precision < 0 && !d.upper) {
                            formatter.out.append(s);
                        } else {
                            text(d, s);
                        }
                    }
                }
                case 'c' -> text(d, character(d, arg));
                case 'd' -> writeInteger(d, arg);
                case 'o', 'x' -> writeRadix(d, arg);
                default -> writeFloating(d, arg);
            }
        }

        private void writeTime(Directive d, Object arg) throws IOException {
            if (arg == null) {
                text(d, "null");
            } else if (dates == null) {
                // Only the library's own date-free calls get here, with arguments that are no dates.
                throw new IllegalFormatConversionException(d.timeField, arg.getClass());
            } else {
                text(d, dates.convert(d.timeField, arg, locale));
            }
        }

        private static String character(Directive d, Object arg) {
            if (arg == null) {
                return "null";
            }
            if (arg instanceof Character c) {
                return c.toString();
            }
            if (arg instanceof Integer || arg instanceof Byte || arg instanceof Short) {
                int codePoint = ((Number) arg).intValue();
                if (!Character.isValidCodePoint(codePoint)) {
                    throw new IllegalFormatCodePointException(codePoint);
                }
                return Character.toString(codePoint);
            }
            throw conversionMismatch(d, arg);
        }

        private static IllegalFormatConversionException conversionMismatch(Directive d, Object arg) {
            return new IllegalFormatConversionException(d.conversion, arg.getClass());
        }

        /**
         * Prints text cut to the precision, in upper case when asked, and padded to the width. Text is
         * upper-cased in the active locale, or the default locale when there is none.
         */
        private void text(Directive d, String s) throws IOException {
            if (d.precision >= 0 && d.precision < s.length()) {
                s = s.substring(0, d.precision);
            }
            pad(d, d.upper ? s.toUpperCase(locale == null ? Locale.getDefault(Locale.Category.FORMAT) : locale) : s);
        }

        private void pad(Directive d, String s) throws IOException {
            Appendable out = formatter.out;
            int padding = d.width - s.length();
            if (padding <= 0) {
                out.append(s);
                return;
            }
            if (d.has(LEFT)) {
                out.append(s);
            }
            for (int i = 0; i < padding; i++) {
                out.append(' ');
            }
            if (!d.has(LEFT)) {
                out.append(s);
            }
        }

        private void writeInteger(Directive d, Object arg) throws IOException {
            String digits;
            if (arg == null) {
                text(d, "null");
                return;
            } else if (arg instanceof Integer || arg instanceof Long || arg instanceof Short
                    || arg instanceof Byte) {
                digits = Long.toString(((Number) arg).longValue());
            } else if (arg instanceof BigInteger big) {
                digits = big.toString();
            } else {
                throw conversionMismatch(d, arg);
            }
            boolean negative = digits.charAt(0) == '-';
            if (negative) {
                digits = digits.substring(1);
            }
            String body = d.has(GROUP) ? group(digits) : digits;
            signed(d, negative, "", localize(body));
        }

        private void writeRadix(Directive d, Object arg) throws IOException {
            if (arg == null) {
                text(d, "null");
                return;
            }
            boolean octal = d.conversion == 'o';
            boolean negative = false;
            String digits;
            if (arg instanceof BigInteger big) {
                negative = big.signum() < 0;
                digits = big.abs().toString(octal ? 8 : 16);
            } else {
                // A negative value prints with 2 to the power of its type's width added.
                long bits;
                if (arg instanceof Integer v) {
                    bits = Integer.toUnsignedLong(v);
                } else if (arg instanceof Long v) {
                    bits = v;
                } else if (arg instanceof Byte v) {
                    bits = Byte.toUnsignedLong(v);
                } else if (arg instanceof Short v) {
                    bits = Short.toUnsignedLong(v);
                } else {
                    throw conversionMismatch(d, arg);
                }
                // The sign flags are for BigInteger only.
                d.mismatch(d.flags & (PLUS | SPACE | PAREN));
                digits = octal ? Long.toOctalString(bits) : Long.toHexString(bits);
            }
            String prefix = !d.has(ALTERNATE) ? "" : octal ? "0" : "0x";
            String text = signedText(d, negative, prefix, digits);
            pad(d, d.upper ? text.toUpperCase(Locale.ROOT) : text);
        }

        /** Prints a sign, then a prefix, then zero padding when asked, then the body. */
        private void signed(Directive d, boolean negative, String prefix, String body) throws IOException {
            pad(d, signedText(d, negative, prefix, body));
        }

        private String signedText(Directive d, boolean negative, String prefix, String body) {
            return signedText(d, negative, prefix, body, body.length());
        }

        /** As above, with zero padding sized as if the body were {@code bodyLength} characters long. */
        private String signedText(Directive d, boolean negative, String prefix, String body, int bodyLength) {
            String sign;
            if (negative) {
                sign = d.has(PAREN) ? "(" : "-";
            } else {
                sign = d.has(PLUS) ? "+" : d.has(SPACE) ? " " : "";
            }
            String close = negative && d.has(PAREN) ? ")" : "";
            StringBuilder text = new StringBuilder(sign).append(prefix);
            if (d.has(ZERO)) {
                char zero = d.conversion == 'x' || d.conversion == 'o' || d.conversion == 'a' ? '0' : zeroDigit();
                for (int n = sign.length() + prefix.length() + bodyLength + close.length(); n < d.width; n++) {
                    text.append(zero);
                }
            }
            return text.append(body).append(close).toString();
        }

        private void writeFloating(Directive d, Object arg) throws IOException {
            if (arg == null) {
                text(d, "null");
                return;
            }
            if (arg instanceof BigDecimal decimal) {
                if (d.conversion == 'a') {
                    throw conversionMismatch(d, arg);
                }
                writeDecimal(d, decimal.signum() < 0, Digits.of(decimal));
                return;
            }
            double value;
            if (arg instanceof Double v) {
                value = v;
            } else if (arg instanceof Float v) {
                value = v;
            } else {
                throw conversionMismatch(d, arg);
            }
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                String text;
                if (Double.isNaN(value)) {
                    text = "NaN";
                } else if (value < 0) {
                    text = d.has(PAREN) ? "(Infinity)" : "-Infinity";
                } else {
                    text = d.has(PLUS) ? "+Infinity" : d.has(SPACE) ? " Infinity" : "Infinity";
                }
                pad(d, d.upper ? text.toUpperCase(Locale.ROOT) : text);
                return;
            }
            boolean negative = Double.doubleToRawLongBits(value) < 0;
            if (d.conversion == 'a') {
                // The JDK sizes the zero padding from the shortest form of the rounded value, so the
                // trailing zeros a precision adds push the output past the width.
                requireRepresentable(d.precision);
                String body = hexSignificand(Math.abs(value), d.precision);
                String text = signedText(d, negative, "0x", body, shortestHex(body).length());
                pad(d, d.upper ? text.toUpperCase(Locale.ROOT) : text);
                return;
            }
            writeDecimal(d, negative, Digits.of(Math.abs(value)));
        }

        private void writeDecimal(Directive d, boolean negative, Digits digits) throws IOException {
            int precision = d.precision;
            requireRepresentable(precision);
            String body;
            switch (d.conversion) {
                case 'f' -> {
                    int fraction = precision < 0 ? 6 : precision;
                    body = fixed(digits.round(digits.point + fraction), fraction, d.has(ALTERNATE), d.has(GROUP));
                }
                case 'e' -> {
                    int fraction = precision < 0 ? 6 : precision;
                    body = scientific(digits.round(fraction + 1), fraction, d.has(ALTERNATE));
                }
                default -> {
                    int significant = precision < 0 ? 6 : precision == 0 ? 1 : precision;
                    Digits rounded = digits.round(significant);
                    long exponent = rounded.isZero() ? 0 : rounded.point - 1;
                    boolean scaledZero = rounded.isZero() && rounded.zeroExponent != 0;
                    if (exponent >= -4 && exponent < significant && !scaledZero) {
                        body = fixed(rounded, significant - 1 - (int) exponent, false, d.has(GROUP));
                    } else {
                        body = scientific(rounded, significant - 1, false);
                    }
                }
            }
            String text = signedText(d, negative, "", body);
            pad(d, d.upper ? text.toUpperCase(Locale.ROOT) : text);
        }

        // brolgac: this many digits beside the rest of a number exceed the longest String, and the int
        // arithmetic that lays them out would wrap.
        // The refusal is an Error as on the JVM, so a handler for IllegalFormatException misses it.
        private static void requireRepresentable(int precision) {
            if (precision >= Integer.MAX_VALUE - 400) {
                throw new OutOfMemoryError("Required length exceeds implementation limit");
            }
        }

        /** Digits already rounded to `fraction` places, laid out without an exponent. */
        private String fixed(Digits digits, int fraction, boolean alwaysPoint, boolean grouped) {
            StringBuilder whole = new StringBuilder();
            if (digits.point <= 0) {
                whole.append('0');
            } else {
                for (int i = 0; i < digits.point; i++) {
                    whole.append(digits.at(i));
                }
            }
            StringBuilder text = new StringBuilder(grouped ? group(whole.toString()) : whole.toString());
            if (fraction > 0 || alwaysPoint) {
                text.append('.');
            }
            for (int i = 0; i < fraction; i++) {
                text.append(digits.at(digits.point + i));
            }
            return localize(text.toString());
        }

        /** Digits already rounded to `fraction` + 1 significant digits, laid out as d.ddde+xx. */
        private String scientific(Digits digits, int fraction, boolean alwaysPoint) {
            long exponent = digits.isZero() ? digits.zeroExponent : digits.point - 1;
            StringBuilder text = new StringBuilder().append(digits.at(0));
            if (fraction > 0 || alwaysPoint) {
                text.append('.');
            }
            for (int i = 1; i <= fraction; i++) {
                text.append(digits.at(i));
            }
            String mantissa = localize(text.toString());
            String power = Long.toString(Math.abs(exponent));
            return mantissa + (exponent < 0 ? "e-" : "e+") + (power.length() < 2 ? "0" : "") + power;
        }

        /** The hexadecimal significand and binary exponent of a non-negative finite value. */
        private static String hexSignificand(double value, int precision) {
            if (precision < 0) {
                return Double.toHexString(value).substring(2);
            }
            int places = Math.max(precision, 1);
            if (value == 0) {
                return "0." + "0".repeat(places) + "p0";
            }
            if (places >= 13) {
                // Every fraction digit fits, so nothing rounds, and a subnormal keeps its 0x0. form.
                String hex = Double.toHexString(value).substring(2);
                int p = hex.indexOf('p');
                return hex.substring(0, p) + "0".repeat(places - (p - hex.indexOf('.') - 1)) + hex.substring(p);
            }
            long bits = Double.doubleToRawLongBits(value);
            long fraction = bits & ((1L << 52) - 1);
            int biased = (int) (bits >>> 52);
            int exponent;
            if (biased == 0) {
                int shift = Long.numberOfLeadingZeros(fraction) - 11;
                fraction = (fraction << shift) & ((1L << 52) - 1);
                exponent = -1022 - shift;
            } else {
                exponent = biased - 1023;
            }
            int dropped = 52 - 4 * places;
            long kept = fraction >>> dropped;
            long rest = fraction & ((1L << dropped) - 1);
            long half = 1L << (dropped - 1);
            if (rest > half || (rest == half && (kept & 1) != 0)) {
                kept++;
            }
            if (kept == 1L << (4 * places)) {
                kept = 0;
                exponent++;
            }
            return "1." + hexDigits(kept, places) + "p" + exponent;
        }

        /** A hexSignificand result with trailing fraction zeros removed, keeping one digit. */
        private static String shortestHex(String body) {
            int p = body.indexOf('p');
            int end = p;
            while (end > body.indexOf('.') + 2 && body.charAt(end - 1) == '0') {
                end--;
            }
            return body.substring(0, end) + body.substring(p);
        }

        private static String hexDigits(long value, int places) {
            String digits = Long.toHexString(value);
            return "0".repeat(places - digits.length()) + digits;
        }

        private String group(String digits) {
            char separator = locale == null ? ',' : symbols().getGroupingSeparator();
            StringBuilder text = new StringBuilder();
            int lead = digits.length() % 3 == 0 ? 3 : digits.length() % 3;
            text.append(digits, 0, Math.min(lead, digits.length()));
            for (int i = lead; i < digits.length(); i += 3) {
                text.append(separator).append(digits, i, i + 3);
            }
            return text.toString();
        }

        /** Replaces ASCII digits and the decimal point with the locale's. */
        private String localize(String text) {
            if (locale == null) {
                return text;
            }
            char zero = symbols().getZeroDigit();
            char point = symbols().getDecimalSeparator();
            if (zero == '0' && point == '.') {
                return text;
            }
            StringBuilder localized = new StringBuilder(text.length());
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                localized.append(c >= '0' && c <= '9' ? (char) (zero + (c - '0')) : c == '.' ? point : c);
            }
            return localized.toString();
        }

        private char zeroDigit() {
            return locale == null ? '0' : symbols().getZeroDigit();
        }

        private DecimalFormatSymbols symbols() {
            if (symbols == null) {
                symbols = DecimalFormatSymbols.getInstance(locale);
            }
            return symbols;
        }
    }

    /**
     * A non-negative decimal 0.digits * 10^point, with no leading or trailing zeros in `digits`.
     * Zero has no digits. The point and exponents are longs because a BigDecimal's scale can put
     * them just outside the int range.
     */
    private static final class Digits {
        final String digits;
        final long point;
        /** The exponent scientific notation shows for zero: minus the scale of a zero BigDecimal. */
        long zeroExponent;

        Digits(String digits, long point) {
            int start = 0;
            while (start < digits.length() && digits.charAt(start) == '0') {
                start++;
            }
            int end = digits.length();
            while (end > start && digits.charAt(end - 1) == '0') {
                end--;
            }
            this.digits = digits.substring(start, end);
            this.point = this.digits.isEmpty() ? 0 : point - start;
        }

        /** The shortest decimal that names the value, which is what Double.toString prints. */
        static Digits of(double value) {
            String text = Double.toString(value);
            int e = text.indexOf('E');
            int exponent = e < 0 ? 0 : Integer.parseInt(text.substring(e + 1));
            String mantissa = e < 0 ? text : text.substring(0, e);
            int dot = mantissa.indexOf('.');
            return new Digits(mantissa.substring(0, dot) + mantissa.substring(dot + 1), dot + exponent);
        }

        static Digits of(BigDecimal value) {
            String unscaled = value.unscaledValue().abs().toString();
            Digits digits = new Digits(unscaled, unscaled.length() - (long) value.scale());
            digits.zeroExponent = -(long) value.scale();
            return digits;
        }

        boolean isZero() {
            return digits.isEmpty();
        }

        char at(long index) {
            return index >= 0 && index < digits.length() ? digits.charAt((int) index) : '0';
        }

        /** Keeps the first `count` digits, rounding half up. */
        Digits round(long count) {
            if (count >= digits.length()) {
                return this;
            }
            if (count < 0) {
                return new Digits("", 0);
            }
            boolean up = digits.charAt((int) count) >= '5';
            char[] kept = digits.substring(0, (int) count).toCharArray();
            if (!up) {
                return new Digits(new String(kept), point);
            }
            int i = kept.length - 1;
            while (i >= 0 && kept[i] == '9') {
                kept[i] = '0';
                i--;
            }
            if (i < 0) {
                return new Digits("1" + new String(kept), point + 1);
            }
            kept[i]++;
            return new Digits(new String(kept), point);
        }
    }
}
