package java.lang;

/**
 * The digits and radix of a string in the syntax {@code decode} accepts: an optional sign, then
 * {@code 0x}, {@code 0X} or {@code #} for hexadecimal, a leading {@code 0} for octal, or
 * nothing for decimal. A minus sign stays on the digits, so parsing them reaches the most
 * negative value.
 */
final class DecodedNumber {
    final String digits;
    final int radix;

    private DecodedNumber(String digits, int radix) {
        this.digits = digits;
        this.radix = radix;
    }

    static DecodedNumber of(String nm) {
        if (nm.isEmpty()) {
            throw new NumberFormatException("Zero length string");
        }
        boolean negative = nm.charAt(0) == '-';
        String unsigned = negative || nm.charAt(0) == '+' ? nm.substring(1) : nm;
        int radix = 16;
        int prefix;
        if (unsigned.startsWith("0x") || unsigned.startsWith("0X")) {
            prefix = 2;
        } else if (unsigned.startsWith("#")) {
            prefix = 1;
        } else if (unsigned.length() > 1 && unsigned.charAt(0) == '0') {
            prefix = 1;
            radix = 8;
        } else {
            prefix = 0;
            radix = 10;
        }
        String digits = unsigned.substring(prefix);
        if (digits.startsWith("-") || digits.startsWith("+")) {
            throw new NumberFormatException("Sign character in wrong position");
        }
        return new DecodedNumber(negative ? "-" + digits : digits, radix);
    }
}
