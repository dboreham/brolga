package java.util;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Converts bytes and primitive values to and from hexadecimal text. A formatted byte is the
 * prefix, two digits and the suffix, and the delimiter separates one byte from the next.
 */
public final class HexFormat {
    private static final HexFormat PLAIN = new HexFormat("", "", "", false);

    private static final String LOWER = "0123456789abcdef";
    private static final String UPPER = "0123456789ABCDEF";

    private final String delimiter;
    private final String prefix;
    private final String suffix;
    private final boolean upperCase;

    private HexFormat(String delimiter, String prefix, String suffix, boolean upperCase) {
        this.delimiter = Objects.requireNonNull(delimiter, "delimiter");
        this.prefix = Objects.requireNonNull(prefix, "prefix");
        this.suffix = Objects.requireNonNull(suffix, "suffix");
        this.upperCase = upperCase;
    }

    public static HexFormat of() {
        return PLAIN;
    }

    public static HexFormat ofDelimiter(String delimiter) {
        return new HexFormat(delimiter, "", "", false);
    }

    public HexFormat withDelimiter(String delimiter) {
        return new HexFormat(delimiter, prefix, suffix, upperCase);
    }

    public HexFormat withPrefix(String prefix) {
        return new HexFormat(delimiter, prefix, suffix, upperCase);
    }

    public HexFormat withSuffix(String suffix) {
        return new HexFormat(delimiter, prefix, suffix, upperCase);
    }

    public HexFormat withUpperCase() {
        return new HexFormat(delimiter, prefix, suffix, true);
    }

    public HexFormat withLowerCase() {
        return new HexFormat(delimiter, prefix, suffix, false);
    }

    public String delimiter() {
        return delimiter;
    }

    public String prefix() {
        return prefix;
    }

    public String suffix() {
        return suffix;
    }

    public boolean isUpperCase() {
        return upperCase;
    }

    public String formatHex(byte[] bytes) {
        return formatHex(bytes, 0, bytes.length);
    }

    public String formatHex(byte[] bytes, int fromIndex, int toIndex) {
        return formatHex(new StringBuilder(), bytes, fromIndex, toIndex).toString();
    }

    public <A extends Appendable> A formatHex(A out, byte[] bytes) {
        return formatHex(out, bytes, 0, bytes.length);
    }

    public <A extends Appendable> A formatHex(A out, byte[] bytes, int fromIndex, int toIndex) {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(bytes, "bytes");
        Objects.checkFromToIndex(fromIndex, toIndex, bytes.length);
        if (fromIndex == toIndex) {
            return out;
        }
        try {
            if (prefix.isEmpty() && suffix.isEmpty()) {
                // The whole text reaches the target in one append, as it does on a JVM.
                StringBuilder text = out instanceof StringBuilder own ? own : new StringBuilder();
                toHexDigits(text, bytes[fromIndex]);
                for (int i = fromIndex + 1; i < toIndex; i++) {
                    toHexDigits(text.append(delimiter), bytes[i]);
                }
                if (text != out) {
                    out.append(text.toString());
                }
            } else {
                for (int i = fromIndex; i < toIndex; i++) {
                    if (i > fromIndex) {
                        out.append(delimiter);
                    }
                    out.append(prefix);
                    toHexDigits(out, bytes[i]);
                    out.append(suffix);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e.getMessage(), e);
        }
        return out;
    }

    public byte[] parseHex(CharSequence string) {
        return parseHex(string, 0, string.length());
    }

    public byte[] parseHex(CharSequence string, int fromIndex, int toIndex) {
        Objects.requireNonNull(string, "string");
        Objects.checkFromToIndex(fromIndex, toIndex, string.length());
        return parse(string.subSequence(fromIndex, toIndex).toString());
    }

    public byte[] parseHex(char[] chars, int fromIndex, int toIndex) {
        Objects.requireNonNull(chars, "chars");
        Objects.checkFromToIndex(fromIndex, toIndex, chars.length);
        return parse(new String(chars, fromIndex, toIndex - fromIndex));
    }

    /** Parses the whole of {@code text}. Positions in messages count from its start. */
    private byte[] parse(String text) {
        int length = text.length();
        if (length == 0) {
            return new byte[0];
        }
        int value = prefix.length() + 2 + suffix.length();
        int stride = value + delimiter.length();
        if (value == 2 && stride == 2) {
            if ((length & 1) != 0) {
                throw new IllegalArgumentException("string length not even: " + length);
            }
        } else if (length < value || (length - value) % stride != 0) {
            throw new IllegalArgumentException(
                    "extra or missing delimiters or values consisting of prefix, two hexadecimal digits, and suffix");
        }
        byte[] bytes = new byte[(length - value) / stride + 1];
        String between = suffix + delimiter + prefix;
        expect(text, 0, prefix);
        int at = prefix.length();
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (fromHexDigit(text.charAt(at)) << 4 | fromHexDigit(text.charAt(at + 1)));
            at += 2;
            String literal = i + 1 < bytes.length ? between : suffix;
            expect(text, at, literal);
            at += literal.length();
        }
        return bytes;
    }

    /** Requires {@code literal} at {@code at}, which the caller has checked is long enough. */
    private static void expect(String text, int at, String literal) {
        if (text.startsWith(literal, at)) {
            return;
        }
        int differs = 0;
        while (text.charAt(at + differs) == literal.charAt(differs)) {
            differs++;
        }
        throw new IllegalArgumentException("found: \"" + onOneLine(text.substring(at, at + literal.length()))
                + "\", expected: \"" + onOneLine(literal) + "\", index: " + at
                + " ch: " + (int) text.charAt(at + differs));
    }

    private static String onOneLine(String s) {
        return s.replace("\n", "\\n").replace("\r", "\\r");
    }

    public char toLowHexDigit(int value) {
        return (upperCase ? UPPER : LOWER).charAt(value & 0xf);
    }

    public char toHighHexDigit(int value) {
        return toLowHexDigit(value >> 4);
    }

    public <A extends Appendable> A toHexDigits(A out, byte value) {
        try {
            out.append(toHighHexDigit(value));
            out.append(toLowHexDigit(value));
        } catch (IOException e) {
            throw new UncheckedIOException(e.getMessage(), e);
        }
        return out;
    }

    public String toHexDigits(byte value) {
        return digits(value, 2);
    }

    public String toHexDigits(char value) {
        return digits(value, 4);
    }

    public String toHexDigits(short value) {
        return digits(value, 4);
    }

    public String toHexDigits(int value) {
        return digits(value, 8);
    }

    public String toHexDigits(long value) {
        return digits(value, 16);
    }

    /** The lowest {@code digits} hexadecimal digits of {@code value}. */
    public String toHexDigits(long value, int digits) {
        if (digits < 0 || digits > 16) {
            throw new IllegalArgumentException("number of digits: " + digits);
        }
        return digits(value, digits);
    }

    private String digits(long value, int count) {
        char[] out = new char[count];
        for (int i = count - 1; i >= 0; i--) {
            out[i] = toLowHexDigit((int) value);
            value >>>= 4;
        }
        return new String(out);
    }

    public static boolean isHexDigit(int ch) {
        return valueOf(ch) >= 0;
    }

    public static int fromHexDigit(int ch) {
        int value = valueOf(ch);
        if (value < 0) {
            throw new NumberFormatException("not a hexadecimal digit: \"" + (char) ch + "\" = " + ch);
        }
        return value;
    }

    /** The value of an ASCII hexadecimal digit, or -1. */
    private static int valueOf(int ch) {
        if (ch >= '0' && ch <= '9') {
            return ch - '0';
        }
        if (ch >= 'a' && ch <= 'f') {
            return ch - 'a' + 10;
        }
        if (ch >= 'A' && ch <= 'F') {
            return ch - 'A' + 10;
        }
        return -1;
    }

    public static int fromHexDigits(CharSequence string) {
        return fromHexDigits(string, 0, string.length());
    }

    public static int fromHexDigits(CharSequence string, int fromIndex, int toIndex) {
        return (int) read(string, fromIndex, toIndex, 8);
    }

    public static long fromHexDigitsToLong(CharSequence string) {
        return fromHexDigitsToLong(string, 0, string.length());
    }

    public static long fromHexDigitsToLong(CharSequence string, int fromIndex, int toIndex) {
        return read(string, fromIndex, toIndex, 16);
    }

    private static long read(CharSequence string, int fromIndex, int toIndex, int most) {
        Objects.requireNonNull(string, "string");
        Objects.checkFromToIndex(fromIndex, toIndex, string.length());
        int length = toIndex - fromIndex;
        if (length > most) {
            throw new IllegalArgumentException("string length greater than " + most + ": " + length);
        }
        long value = 0;
        for (int i = fromIndex; i < toIndex; i++) {
            value = value << 4 | fromHexDigit(string.charAt(i));
        }
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof HexFormat other && upperCase == other.upperCase
                && delimiter.equals(other.delimiter) && prefix.equals(other.prefix) && suffix.equals(other.suffix);
    }

    @Override
    public int hashCode() {
        return Objects.hash(delimiter, prefix, suffix, upperCase);
    }

    @Override
    public String toString() {
        return "uppercase: " + upperCase + ", delimiter: \"" + onOneLine(delimiter) + "\", prefix: \""
                + onOneLine(prefix) + "\", suffix: \"" + onOneLine(suffix) + "\"";
    }
}
