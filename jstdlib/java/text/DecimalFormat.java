package java.text;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Decimal number formatting and parsing from a pattern. The pattern rules, the rounding of doubles
 * and the messages follow the JDK documentation and probes on OpenJDK 25.
 *
 * <p>A double is shown with the digits described at {@code Decimal.of(double)} when they fit. When
 * they do not, the exact binary value is rounded with the rounding mode, so 1.005 rounds down
 * under HALF_UP.
 *
 * <p>Strict parsing (isStrict and setStrict) is not provided.
 */
public class DecimalFormat extends NumberFormat {
    private static final int LIMITED_INTEGER_PLACES = 309;
    private static final int LIMITED_FRACTION_PLACES = 340;
    private static final String UNNECESSARY_MESSAGE =
            "Rounding needed with the rounding mode being set to RoundingMode.UNNECESSARY";

    private DecimalFormatSymbols symbols;
    private Affix positivePrefix;
    private Affix positiveSuffix;
    private Affix negativePrefix;
    private Affix negativeSuffix;
    private int multiplier = 1;
    private int groupingSize = 3;
    private boolean decimalSeparatorAlwaysShown;
    private boolean parseBigDecimal;
    private boolean useExponent;
    private int exponentWidth;

    public DecimalFormat() {
        this("#,##0.###", DecimalFormatSymbols.getInstance(Locale.getDefault(Locale.Category.FORMAT)));
    }

    public DecimalFormat(String pattern) {
        this(pattern, DecimalFormatSymbols.getInstance(Locale.getDefault(Locale.Category.FORMAT)));
    }

    // By probe the constructor calls the digit, grouping and separator setters, which a subclass
    // can override, and not applyPattern (fixture DecimalFormatCalls).
    @SuppressWarnings("this-escape")
    public DecimalFormat(String pattern, DecimalFormatSymbols symbols) {
        this.symbols = (DecimalFormatSymbols) symbols.clone();
        new PatternReader(pattern).read();
    }

    /**
     * A prefix or suffix: either pattern text or literal text. Pattern text is kept in an unambiguous
     * form, unlike pattern syntax. An apostrophe followed by any character is that character as a
     * literal, and {@code '%}, {@code '‰}, {@code '-} and {@code '¤} are literal specials. An apostrophe
     * followed by {@link #BREAK} separates two currency signs that pattern syntax would join. Every
     * other character is itself, with {@code %}, {@code ‰}, {@code -} and {@code ¤} acting as specials.
     */
    private record Affix(String pattern, String literal) {
        /** Separates two single currency signs, which a suffix gets when it resumes the number between them. */
        static final char BREAK = '\uFFFF';

        static Affix ofPattern(String pattern) {
            return new Affix(pattern, null);
        }

        static Affix ofLiteral(String text) {
            return new Affix(null, Objects.requireNonNull(text));
        }

        String expand(DecimalFormatSymbols symbols) {
            StringBuilder text = new StringBuilder();
            append(text, symbols, null, 0);
            return text.toString();
        }

        /** Appends the expanded text, reporting the spans of special characters to `fields`. */
        void append(StringBuilder out, DecimalFormatSymbols symbols, Fields fields, int base) {
            if (literal != null) {
                out.append(literal);
                return;
            }
            for (int at = 0; at < pattern.length(); at++) {
                char special = pattern.charAt(at);
                int start = out.length();
                NumberFormat.Field field = null;
                switch (special) {
                    case '\'' -> {
                        char quoted = pattern.charAt(++at);
                        if (quoted != BREAK) {
                            out.append(quoted);
                        }
                    }
                    case '%' -> {
                        out.append(symbols.getPercent());
                        field = NumberFormat.Field.PERCENT;
                    }
                    case '‰' -> {
                        out.append(symbols.getPerMill());
                        field = NumberFormat.Field.PERMILLE;
                    }
                    case '-' -> {
                        out.append(symbols.getMinusSign());
                        field = NumberFormat.Field.SIGN;
                    }
                    case '¤' -> {
                        // A doubled sign asks for the currency's three-letter code.
                        if (pattern.startsWith("¤", at + 1)) {
                            at++;
                            out.append(symbols.getInternationalCurrencySymbol());
                        } else {
                            out.append(symbols.getCurrencySymbol());
                        }
                        field = NumberFormat.Field.CURRENCY;
                    }
                    default -> out.append(special);
                }
                if (field != null && fields != null && out.length() > start) {
                    fields.add(field, base + start, base + out.length());
                }
            }
        }

        boolean contains(char special) {
            if (literal != null) {
                return false;
            }
            for (int i = 0; i < pattern.length(); i++) {
                char c = pattern.charAt(i);
                if (c == '\'') {
                    i++;
                } else if (c == special) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The text this affix takes in a pattern, with the special characters localized when asked.
         * An apostrophe is written as two, and a run that holds another special character stands in
         * quotes as a whole.
         */
        String toPattern(DecimalFormatSymbols symbols, boolean localized, boolean suffix, boolean exponent) {
            if (literal != null) {
                // A suffix that starts with a bare E reads as an exponent (fixture MessageUnwritable).
                boolean quote = suffix && literal.startsWith("E");
                for (int i = 0; i < literal.length(); i++) {
                    char c = literal.charAt(i);
                    quote |= c != '\'' && AFFIX_SPECIALS.indexOf(c) >= 0;
                }
                String doubled = literal.replace("'", "''");
                return quote ? "'" + doubled + "'" : doubled;
            }
            StringBuilder text = new StringBuilder();
            StringBuilder run = new StringBuilder();
            // Outside an exponent format an E that starts a suffix was quoted, and stays so.
            if (suffix && !exponent && pattern.startsWith("E")) {
                text.append("'E'");
            }
            for (int i = text.isEmpty() ? 0 : 1; i < pattern.length(); i++) {
                char c = pattern.charAt(i);
                if (c == '\'') {
                    char escaped = pattern.charAt(++i);
                    if (escaped == '\'') {
                        flushRun(text, run);
                        text.append("''");
                    } else if (escaped != BREAK) {
                        run.append(escaped);
                    }
                    continue;
                }
                if (c == '%' || c == '‰' || c == '-' || c == '¤') {
                    flushRun(text, run);
                    text.append(!localized ? c : switch (c) {
                        case '%' -> symbols.getPercent();
                        case '‰' -> symbols.getPerMill();
                        case '-' -> symbols.getMinusSign();
                        default -> c;
                    });
                } else {
                    run.append(c);
                }
            }
            flushRun(text, run);
            return text.toString();
        }

        private static void flushRun(StringBuilder text, StringBuilder run) {
            boolean special = false;
            for (int i = 0; i < run.length(); i++) {
                special |= AFFIX_SPECIALS.indexOf(run.charAt(i)) >= 0;
            }
            if (special) {
                // Only apostrophes since a closing quote: that quotation goes on, since a new one would
                // make the two quotes read as an apostrophe (fixture MessageUnwritable).
                int end = text.length();
                while (end >= 2 && text.charAt(end - 1) == '\'' && text.charAt(end - 2) == '\'') {
                    end -= 2;
                }
                if (end > 0 && text.charAt(end - 1) == '\'') {
                    text.deleteCharAt(end - 1);
                } else {
                    text.append('\'');
                }
                text.append(run).append('\'');
            } else {
                text.append(run);
            }
            run.setLength(0);
        }
    }

    /** Characters that a literal affix must quote in a pattern. */
    private static final String AFFIX_SPECIALS = "0#,.;%‰¤'-";

    // ---- Patterns ----

    public void applyPattern(String pattern) {
        new PatternReader(pattern).read();
    }

    public void applyLocalizedPattern(String pattern) {
        String standard = "#0,.;%‰-E";
        String local = new String(new char[] {symbols.getDigit(), symbols.getZeroDigit(),
            symbols.getGroupingSeparator(), symbols.getDecimalSeparator(), symbols.getPatternSeparator(),
            symbols.getPercent(), symbols.getPerMill(), symbols.getMinusSign(),
            symbols.getExponentSeparator().charAt(0)});
        StringBuilder translated = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            int index = local.indexOf(c);
            if (c == '\'') {
                quoted = !quoted;
                translated.append(c);
            } else if (quoted) {
                translated.append(c);
            } else if (index >= 0) {
                translated.append(standard.charAt(index));
            } else if (standard.indexOf(c) >= 0) {
                translated.append('\'').append(c).append('\'');
            } else {
                translated.append(c);
            }
        }
        // As on the JVM, an override of applyPattern is not called.
        new PatternReader(translated.toString()).read();
    }

    /** Reads one pattern into this format's settings. */
    private final class PatternReader {
        private final String pattern;
        private int i;
        private int multiplierFound = 1;
        private boolean negativePart;
        /** Percent and per-mille signs seen in the current subpattern. */
        private int percents;
        /** Where the positive suffix's run of 'E's after the exponent digits starts, and its length. */
        private int exponentRunStart;
        private int exponentRunLength;

        PatternReader(String pattern) {
            this.pattern = pattern;
        }

        void read() {
            if (pattern.isEmpty()) {
                readEmpty();
                return;
            }
            Affix prefix = readAffix(null);
            NumberPart number = new NumberPart();
            readNumber(number);
            Affix suffix = readAffix(number);
            // A suffix can go back to the number, so the last grouping digits are known only now.
            if (number.misplaced || number.grouped && number.groupDigits == 0) {
                throw malformed("Malformed pattern");
            }
            Affix negPrefix = null;
            Affix negSuffix = null;
            if (i < pattern.length()) {
                i++;
                negativePart = true;
                percents = 0;
                if (i < pattern.length()) {
                    // The JDK takes only the affixes from a negative subpattern and skips its number unread.
                    negPrefix = readAffix(null);
                    skipNegativeNumber();
                    negSuffix = readAffix(number);
                    if (i < pattern.length()) {
                        throw new IllegalArgumentException("Unquoted special character '" + pattern.charAt(i)
                                + "' in pattern \"" + pattern + "\"");
                    }
                }
            }

            // A negative subpattern with the positive affixes is dropped, as if it were absent.
            if (negPrefix != null && negPrefix.pattern().equals(prefix.pattern())
                    && negSuffix.pattern().equals(suffix.pattern())) {
                negPrefix = null;
                negSuffix = null;
            }
            positivePrefix = prefix;
            positiveSuffix = suffix;
            if (negPrefix != null) {
                negativePrefix = negPrefix;
                negativeSuffix = negSuffix;
            } else if (exponentRunLength > 0 && !negativePart) {
                // Unquoted 'E's right after the exponent digits belong to the suffix. In a pattern with no
                // ';' the JDK leaves them out of the negative suffix, and its prefix gets no minus sign.
                String text = suffix.pattern();
                negativePrefix = prefix;
                negativeSuffix = Affix.ofPattern(text.substring(0, exponentRunStart)
                        + text.substring(exponentRunStart + exponentRunLength));
            } else {
                negativePrefix = Affix.ofPattern("-" + prefix.pattern());
                negativeSuffix = suffix;
            }
            multiplier = multiplierFound;
            number.apply();
        }

        /** Records the run of unquoted 'E's at the reading position when it follows exponent digits. */
        private void noteExponentRun(NumberPart number, int at) {
            int end = i;
            while (number.exponentDigits > 0 && end < pattern.length() && pattern.charAt(end) == 'E') {
                end++;
            }
            if (end > i) {
                exponentRunStart = at;
                exponentRunLength = end - i;
            }
        }

        private void skipNegativeNumber() {
            while (i < pattern.length() && "#0,.E".indexOf(pattern.charAt(i)) >= 0) {
                i++;
            }
        }

        /**
         * The empty pattern leaves the multiplier and both grouping settings as they are, so a new
         * format has grouping by threes (fixture DecimalFormatEquals).
         */
        private void readEmpty() {
            positivePrefix = Affix.ofPattern("");
            positiveSuffix = Affix.ofPattern("");
            negativePrefix = Affix.ofPattern("-");
            negativeSuffix = Affix.ofPattern("");
            useExponent = false;
            decimalSeparatorAlwaysShown = false;
            setMinimumIntegerDigits(0);
            setMaximumIntegerDigits(Integer.MAX_VALUE);
            setMinimumFractionDigits(0);
            setMaximumFractionDigits(LIMITED_FRACTION_PLACES);
        }

        private IllegalArgumentException malformed(String what) {
            return new IllegalArgumentException(what + " \"" + pattern + "\"");
        }

        /**
         * Reads a prefix (up to the number part) when {@code number} is null, or a suffix (up to the
         * pattern separator). An unquoted digit, grouping or decimal character in a suffix goes on
         * reading the number part, as the JDK does.
         */
        private Affix readAffix(NumberPart number) {
            StringBuilder text = new StringBuilder();
            // Whether the text ends in a currency sign that a second one would make international.
            boolean loneSign = false;
            if (number != null && !negativePart) {
                noteExponentRun(number, 0);
            }
            while (i < pattern.length()) {
                char c = pattern.charAt(i);
                if (c == ';') {
                    if (number == null) {
                        throw malformed("Unquoted special character ';' in pattern");
                    }
                    break;
                }
                if ("#0,.".indexOf(c) >= 0) {
                    if (number == null) {
                        break;
                    }
                    if (negativePart) {
                        skipNegativeNumber();
                    } else {
                        readNumber(number);
                        noteExponentRun(number, text.length());
                    }
                    // Currency signs on both sides of number characters stay two signs.
                    if (loneSign && pattern.startsWith("¤", i)) {
                        text.append('\'').append(Affix.BREAK);
                        loneSign = false;
                    }
                    continue;
                }
                i++;
                if (c == '\'') {
                    if (pattern.startsWith("'", i)) {
                        i++;
                        appendLiteral(text, c);
                        loneSign = false;
                    } else {
                        loneSign = readQuoted(text, loneSign);
                    }
                    continue;
                }
                if (c == '%' || c == '‰') {
                    if (++percents > 1) {
                        throw malformed("Too many percent/per mille characters in pattern");
                    }
                    if (!negativePart) {
                        multiplierFound = c == '%' ? 100 : 1000;
                    }
                }
                text.append(c);
                loneSign = c == '¤' && !loneSign;
            }
            return Affix.ofPattern(text.toString());
        }

        /**
         * Appends the quoted characters from the reading position to the closing quote, and returns
         * whether the text still ends in a single currency sign.
         */
        private boolean readQuoted(StringBuilder text, boolean loneSign) {
            while (i < pattern.length()) {
                char c = pattern.charAt(i++);
                if (c == '\'') {
                    if (!pattern.startsWith("'", i)) {
                        return loneSign;
                    }
                    i++;
                }
                // As on the JVM, a quoted currency sign still completes a single one before it.
                if (c == '¤' && loneSign) {
                    text.append(c);
                } else {
                    appendLiteral(text, c);
                }
                loneSign = false;
            }
            throw malformed("Malformed pattern");
        }

        /** Appends a character as a literal: special characters and apostrophes take an apostrophe first. */
        private static void appendLiteral(StringBuilder text, char c) {
            if (AFFIX_SPECIALS.indexOf(c) >= 0) {
                text.append('\'');
            }
            text.append(c);
        }

        /**
         * Reads number characters into {@code part}, at the start or when a suffix goes back to the number.
         * A '0' after a '#' that followed a '0' is refused at once. Other misplaced characters are refused
         * after the suffix, so a later error is the one reported (fixture DecimalFormatEquals).
         */
        private void readNumber(NumberPart part) {
            // A second 'E' ends an exponent read by this call, but an exponent read before the suffix
            // cannot be followed by another one.
            boolean hadExponent = part.exponentDigits > 0;
            while (i < pattern.length()) {
                char c = pattern.charAt(i);
                if (c == '#') {
                    part.hashAfterZero |= part.integerZeros + part.fractionZeros > 0;
                    if (part.decimal) {
                        part.fractionOptional++;
                    } else {
                        part.misplaced |= part.integerZeros > 0;
                        part.integerOptional++;
                        part.groupDigits++;
                    }
                } else if (c == '0') {
                    if (part.hashAfterZero) {
                        throw malformed("Unexpected '0' in pattern");
                    }
                    if (part.decimal) {
                        part.misplaced |= part.fractionOptional > 0;
                        part.fractionZeros++;
                    } else {
                        part.integerZeros++;
                        part.groupDigits++;
                    }
                } else if (c == ',') {
                    if (part.decimal) {
                        part.misplaced = true;
                    } else {
                        part.grouped = true;
                        part.groupDigits = 0;
                    }
                } else if (c == '.') {
                    if (part.decimal) {
                        throw malformed("Multiple decimal separators in pattern");
                    }
                    part.decimal = true;
                } else if (c == 'E') {
                    if (part.exponentDigits > 0) {
                        if (hadExponent) {
                            throw malformed("Multiple exponential symbols in pattern");
                        }
                        break;
                    }
                    if (part.integerOptional + part.integerZeros + part.fractionOptional + part.fractionZeros == 0) {
                        throw malformed("Malformed exponential pattern");
                    }
                    int start = ++i;
                    while (i < pattern.length() && pattern.charAt(i) == '0') {
                        i++;
                    }
                    part.exponentDigits = i - start;
                    if (part.exponentDigits == 0) {
                        throw malformed("Malformed exponential pattern");
                    }
                    continue;
                } else {
                    break;
                }
                i++;
            }
        }
    }

    /** The digit counts of a pattern's number part. */
    private final class NumberPart {
        int integerOptional;
        int integerZeros;
        int fractionZeros;
        int fractionOptional;
        int groupDigits;
        int exponentDigits;
        boolean grouped;
        boolean decimal;
        boolean hashAfterZero;
        boolean misplaced;

        void apply() {
            int integerDigits = integerOptional + integerZeros;
            int fractionDigits = fractionZeros + fractionOptional;
            int minInteger = integerZeros;
            int minFraction = fractionZeros;
            if (integerZeros == 0 && fractionZeros == 0 && decimal) {
                if (integerOptional > 0) {
                    minInteger = 1;
                } else if (fractionOptional > 0) {
                    minFraction = 1;
                }
            }
            useExponent = exponentDigits > 0;
            exponentWidth = exponentDigits;
            groupingSize = grouped ? groupDigits : 0;
            // The order and the getter's part in the maximum were found by probe.
            setMinimumIntegerDigits(minInteger);
            setMaximumIntegerDigits(useExponent
                    ? getMinimumIntegerDigits() + (integerDigits - minInteger) : Integer.MAX_VALUE);
            setMaximumFractionDigits(fractionDigits);
            setMinimumFractionDigits(minFraction);
            setGroupingUsed(grouped);
            setDecimalSeparatorAlwaysShown(decimal && (integerDigits == 0 || fractionDigits == 0));
        }
    }

    public String toPattern() {
        return pattern(false);
    }

    public String toLocalizedPattern() {
        return pattern(true);
    }

    private String pattern(boolean localized) {
        char digit = localized ? symbols.getDigit() : '#';
        char zero = localized ? symbols.getZeroDigit() : '0';
        char group = localized ? symbols.getGroupingSeparator() : ',';
        StringBuilder number = new StringBuilder();
        int minInteger = getMinimumIntegerDigits();
        boolean grouped = isGroupingUsed() && groupingSize > 0;
        int count;
        if (useExponent) {
            count = getMaximumIntegerDigits();
        } else {
            // By probe, the grouping size widens the number even when grouping is off.
            count = Math.max(groupingSize, minInteger) + 1;
        }
        for (int position = count; position > 0; position--) {
            number.append(position <= minInteger ? zero : digit);
            if (grouped && position > 1 && (position - 1) % groupingSize == 0) {
                number.append(group);
            }
        }
        int maxFraction = getMaximumFractionDigits();
        if (maxFraction > 0 || decimalSeparatorAlwaysShown) {
            number.append(localized ? symbols.getDecimalSeparator() : '.');
            for (int n = 0; n < maxFraction; n++) {
                number.append(n < getMinimumFractionDigits() ? zero : digit);
            }
        }
        if (useExponent) {
            number.append(localized ? symbols.getExponentSeparator() : "E");
            for (int n = 0; n < exponentWidth; n++) {
                number.append(zero);
            }
        }
        StringBuilder text = new StringBuilder();
        text.append(positivePrefix.toPattern(symbols, localized, false, useExponent)).append(number)
                .append(positiveSuffix.toPattern(symbols, localized, true, useExponent));
        String defaultNegative = symbols.getMinusSign() + positivePrefix.expand(symbols);
        if (!negativePrefix.expand(symbols).equals(defaultNegative)
                || !negativeSuffix.expand(symbols).equals(positiveSuffix.expand(symbols))) {
            text.append(localized ? symbols.getPatternSeparator() : ';')
                    .append(negativePrefix.toPattern(symbols, localized, false, useExponent)).append(number)
                    .append(negativeSuffix.toPattern(symbols, localized, true, useExponent));
        }
        return text.toString();
    }

    // ---- Settings ----

    public DecimalFormatSymbols getDecimalFormatSymbols() {
        return (DecimalFormatSymbols) symbols.clone();
    }

    // A null changes nothing, by probe (fixture FormatNulls).
    public void setDecimalFormatSymbols(DecimalFormatSymbols newSymbols) {
        if (newSymbols != null) {
            symbols = (DecimalFormatSymbols) newSymbols.clone();
        }
    }

    public String getPositivePrefix() {
        return positivePrefix.expand(symbols);
    }

    public void setPositivePrefix(String newValue) {
        positivePrefix = Affix.ofLiteral(newValue);
    }

    public String getNegativePrefix() {
        return negativePrefix.expand(symbols);
    }

    public void setNegativePrefix(String newValue) {
        negativePrefix = Affix.ofLiteral(newValue);
    }

    public String getPositiveSuffix() {
        return positiveSuffix.expand(symbols);
    }

    public void setPositiveSuffix(String newValue) {
        positiveSuffix = Affix.ofLiteral(newValue);
    }

    public String getNegativeSuffix() {
        return negativeSuffix.expand(symbols);
    }

    public void setNegativeSuffix(String newValue) {
        negativeSuffix = Affix.ofLiteral(newValue);
    }

    public int getMultiplier() {
        return multiplier;
    }

    public void setMultiplier(int newValue) {
        multiplier = newValue;
    }

    public int getGroupingSize() {
        return groupingSize;
    }

    public void setGroupingSize(int newValue) {
        if (newValue < 0 || newValue > Byte.MAX_VALUE) {
            throw new IllegalArgumentException("newValue is out of valid range. value: " + newValue);
        }
        groupingSize = newValue;
    }

    public boolean isDecimalSeparatorAlwaysShown() {
        return decimalSeparatorAlwaysShown;
    }

    public void setDecimalSeparatorAlwaysShown(boolean newValue) {
        decimalSeparatorAlwaysShown = newValue;
    }

    public boolean isParseBigDecimal() {
        return parseBigDecimal;
    }

    public void setParseBigDecimal(boolean newValue) {
        parseBigDecimal = newValue;
    }

    @Override
    public Currency getCurrency() {
        return symbols.getCurrency();
    }

    @Override
    public void setCurrency(Currency currency) {
        if (!symbols.hasCurrency(currency)) {
            symbols.setCurrency(currency);
        }
    }

    @Override
    public Object clone() {
        DecimalFormat copy = (DecimalFormat) super.clone();
        copy.symbols = (DecimalFormatSymbols) symbols.clone();
        return copy;
    }

    /**
     * Equal for the same class and the same settings, including one that prints nothing now, such
     * as the grouping size of a format that does not group. Text from an affix setter differs from
     * the same text out of a pattern (DfEqualsProbe "groupingSize unused", "posPrefix literal
     * same"). Every symbol counts, used by the pattern or not (DfEqualsProbe2 "symbols"). The
     * exponent's width counts only in exponent notation: the empty pattern leaves the old width
     * behind (DfEqualsProbe2 "empty after three exponent digits vs after one").
     */
    @Override
    public boolean equals(Object obj) {
        return obj instanceof DecimalFormat that
                && getClass() == that.getClass()
                && super.equals(that)
                && useExponent == that.useExponent
                && (!useExponent || exponentWidth == that.exponentWidth)
                && multiplier == that.multiplier
                && groupingSize == that.groupingSize
                && decimalSeparatorAlwaysShown == that.decimalSeparatorAlwaysShown
                && parseBigDecimal == that.parseBigDecimal
                && positivePrefix.equals(that.positivePrefix)
                && positiveSuffix.equals(that.positiveSuffix)
                && negativePrefix.equals(that.negativePrefix)
                && negativeSuffix.equals(that.negativeSuffix)
                && symbols.equals(that.symbols);
    }

    /**
     * Takes in what a pattern, the digit setters and the symbols choose, so that formats which
     * differ in them seldom collide. The positive prefix, which the documentation names, goes in as
     * its stored form beside the symbols: making its text throws for a currency code without a
     * symbol here, where the JVM still answers, and the JVM's hash code does not call an
     * overridden getter (DfHashProbe "codes without a symbol here", "override prefix").
     */
    @Override
    public int hashCode() {
        return Objects.hash(
                super.hashCode(),
                positivePrefix, positiveSuffix, negativePrefix, negativeSuffix,
                multiplier, groupingSize, decimalSeparatorAlwaysShown,
                // As in equals, a width left over outside exponent notation does not count.
                useExponent ? exponentWidth : 0,
                // NumberFormat adds the digit counts up, so "0.00" and "0.0##" meet there.
                super.getMinimumIntegerDigits(), super.getMaximumIntegerDigits(),
                super.getMinimumFractionDigits(), super.getMaximumFractionDigits(),
                // The symbols' hash code leaves out the monetary separators and the currency code.
                symbols, symbols.getMonetaryDecimalSeparator(), symbols.getMonetaryGroupingSeparator(),
                currencyCodeIfKnown());
    }

    /**
     * The symbols' international currency symbol, or null where this library does not know it: a US
     * locale whose region override names a region without the dollar. Equal symbols agree on which.
     */
    private String currencyCodeIfKnown() {
        try {
            return symbols.getInternationalCurrencySymbol();
        } catch (UnsupportedOperationException e) {
            return null;
        }
    }

    /** The JDK's layout, a line ending included. */
    @Override
    public String toString() {
        return "DecimalFormat [locale: \"" + symbols.getLocale().getDisplayName() + "\", pattern: \""
                + toPattern() + "\"]\n";
    }

    // ---- Formatting ----

    /** Spans of number fields in formatted text, in the order they were written. */
    private static final class Fields {
        final List<Format.Field> fields = new ArrayList<>();
        final List<int[]> spans = new ArrayList<>();

        void add(Format.Field field, int begin, int end) {
            fields.add(field);
            spans.add(new int[] {begin, end});
        }

        /** By probe, a position is zeroed through its setters before any formatting (fixture FieldPositions). */
        static void reset(FieldPosition position) {
            position.setBeginIndex(0);
            position.setEndIndex(0);
        }

        /** Sets the position to the first span it asks for. */
        void locate(FieldPosition position) {
            Format.Field wanted = position.getFieldAttribute();
            if (wanted == null) {
                wanted = switch (position.getField()) {
                    case INTEGER_FIELD -> NumberFormat.Field.INTEGER;
                    case FRACTION_FIELD -> NumberFormat.Field.FRACTION;
                    default -> null;
                };
            }
            for (int n = 0; n < fields.size(); n++) {
                if (fields.get(n) == wanted) {
                    position.setBeginIndex(spans.get(n)[0]);
                    position.setEndIndex(spans.get(n)[1]);
                    return;
                }
            }
        }
    }

    @Override
    public final StringBuffer format(Object number, StringBuffer toAppendTo, FieldPosition pos) {
        // By probe, only a big value stays here. NumberFormat gives any other to format(long, ...)
        // or format(double, ...), which a subclass can override (fixture DecimalFormatCalls).
        if (number instanceof BigDecimal || number instanceof BigInteger big && big.bitLength() >= 64) {
            Fields.reset(pos);
            Fields fields = new Fields();
            String text = formatObject(number, fields, toAppendTo.length());
            fields.locate(pos);
            return toAppendTo.append(text);
        }
        return super.format(number, toAppendTo, pos);
    }

    private String formatObject(Object number, Fields fields, int base) {
        if (holdsLong(number)) {
            return formatLong(((Number) number).longValue(), fields, base);
        } else if (number instanceof BigDecimal decimal) {
            BigDecimal product = decimal.multiply(BigDecimal.valueOf(multiplier));
            return formatExact(product.signum() < 0, product.abs(), false, fields, base);
        } else if (number instanceof BigInteger integer) {
            BigInteger product = integer.multiply(BigInteger.valueOf(multiplier));
            return formatExact(product.signum() < 0, new BigDecimal(product.abs()), false, fields, base);
        } else if (number instanceof Number other) {
            return formatDouble(other.doubleValue(), fields, base);
        }
        throw new IllegalArgumentException("Cannot format given Object as a Number");
    }

    @Override
    public StringBuffer format(double number, StringBuffer result, FieldPosition fieldPosition) {
        Fields.reset(fieldPosition);
        Fields fields = new Fields();
        String text = formatDouble(number, fields, result.length());
        fields.locate(fieldPosition);
        return result.append(text);
    }

    @Override
    public StringBuffer format(long number, StringBuffer result, FieldPosition fieldPosition) {
        Fields.reset(fieldPosition);
        Fields fields = new Fields();
        String text = formatLong(number, fields, result.length());
        fields.locate(fieldPosition);
        return result.append(text);
    }

    @Override
    public AttributedCharacterIterator formatToCharacterIterator(Object obj) {
        Objects.requireNonNull(obj, "formatToCharacterIterator must be passed non-null object");
        // By probe, the iterator takes these classes only: format(Object) takes any other Number by its
        // doubleValue(), and here it is refused unasked (the fixture TextFormats).
        if (!(holdsLong(obj) || obj instanceof Double || obj instanceof Float || obj instanceof BigDecimal
                || obj instanceof BigInteger)) {
            throw new IllegalArgumentException("Cannot format given Object as a Number");
        }
        Fields fields = new Fields();
        AttributedString text = new AttributedString(formatObject(obj, fields, 0));
        for (int n = 0; n < fields.fields.size(); n++) {
            int[] span = fields.spans.get(n);
            if (span[0] < span[1]) {
                text.addAttribute(fields.fields.get(n), fields.fields.get(n), span[0], span[1]);
            }
        }
        return text.getIterator();
    }

    private String formatLong(long number, Fields fields, int base) {
        BigInteger product = BigInteger.valueOf(number).multiply(BigInteger.valueOf(multiplier));
        return formatExact(product.signum() < 0, new BigDecimal(product.abs()), true, fields, base);
    }

    private String formatDouble(double number, Fields fields, int base) {
        if (Double.isNaN(number)) {
            // By probe, the NaN symbol counts as the integer field (fixture FieldPositions).
            String text = symbols.getNaN();
            fields.add(NumberFormat.Field.INTEGER, base, base + text.length());
            return text;
        }
        // A call to C can have made arithmetic take a subnormal as zero, which the text must not.
        double product = multiplier == 1 ? number : number * multiplier;
        boolean negative = Double.doubleToRawLongBits(product) < 0;
        double magnitude = Math.abs(product);
        StringBuilder out = new StringBuilder();
        (negative ? negativePrefix : positivePrefix).append(out, symbols, fields, base);
        if (Double.isInfinite(magnitude)) {
            int start = out.length();
            out.append(symbols.getInfinity());
            fields.add(NumberFormat.Field.INTEGER, base + start, base + out.length());
        } else {
            Decimal shortest = Decimal.of(magnitude);
            appendNumber(out, shortest, () -> new BigDecimal(magnitude), negative, true, fields, base);
        }
        (negative ? negativeSuffix : positiveSuffix).append(out, symbols, fields, base);
        return out.toString();
    }

    /** Formats an exact magnitude; `limited` applies the digit limits the JDK uses for long and double. */
    private String formatExact(boolean negative, BigDecimal magnitude, boolean limited, Fields fields, int base) {
        StringBuilder out = new StringBuilder();
        (negative ? negativePrefix : positivePrefix).append(out, symbols, fields, base);
        appendNumber(out, Decimal.of(magnitude), () -> magnitude, negative, limited, fields, base);
        (negative ? negativeSuffix : positiveSuffix).append(out, symbols, fields, base);
        return out.toString();
    }

    /** The rounding mode that rounds a magnitude the way the configured mode rounds the signed value. */
    private RoundingMode magnitudeMode(boolean negative) {
        // By probe, formatting does not ask a subclass for the mode.
        RoundingMode mode = super.getRoundingMode();
        if (negative && mode == RoundingMode.CEILING) {
            return RoundingMode.FLOOR;
        }
        if (negative && mode == RoundingMode.FLOOR) {
            return RoundingMode.CEILING;
        }
        return mode;
    }

    private interface ExactValue {
        BigDecimal get();
    }

    private void appendNumber(StringBuilder out, Decimal digits, ExactValue exact, boolean negative, boolean limited,
            Fields fields, int base) {
        RoundingMode mode = magnitudeMode(negative);
        // By probe, only a BigDecimal or BigInteger asks a subclass's digit getters
        // (fixture DecimalFormatCalls).
        int maxInteger = limited ? Math.min(super.getMaximumIntegerDigits(), LIMITED_INTEGER_PLACES)
                : getMaximumIntegerDigits();
        int minInteger = limited ? Math.min(super.getMinimumIntegerDigits(), LIMITED_INTEGER_PLACES)
                : getMinimumIntegerDigits();
        int maxFraction = limited ? Math.min(super.getMaximumFractionDigits(), LIMITED_FRACTION_PLACES)
                : getMaximumFractionDigits();
        int minFraction = limited ? Math.min(super.getMinimumFractionDigits(), LIMITED_FRACTION_PLACES)
                : getMinimumFractionDigits();
        if (useExponent) {
            appendScientific(out, digits, exact, mode, maxInteger, minInteger, maxFraction, minFraction, fields, base);
        } else {
            appendFixed(out, digits.round(digits.point + maxFraction, exact, mode), maxInteger,
                    minInteger, minFraction, fields, base);
        }
    }

    private boolean monetary() {
        return positivePrefix.contains('¤') || positiveSuffix.contains('¤')
                || negativePrefix.contains('¤') || negativeSuffix.contains('¤');
    }

    private void appendFixed(StringBuilder out, Decimal digits, int maxInteger, int minInteger, int minFraction,
            Fields fields, int base) {
        char zero = symbols.getZeroDigit();
        boolean monetary = monetary();
        char groupSeparator = monetary ? symbols.getMonetaryGroupingSeparator() : symbols.getGroupingSeparator();
        int integerCount = Math.max(digits.point, 0);
        int shown = Math.min(integerCount, maxInteger);
        int width = Math.max(shown, minInteger);
        int fractionCount = Math.max(digits.digits.length() - digits.point, 0);
        if (fractionCount < minFraction) {
            fractionCount = minFraction;
        }
        if (width == 0 && fractionCount == 0) {
            width = 1;
        }
        boolean grouped = isGroupingUsed() && groupingSize > 0;
        int integerStart = out.length();
        for (int position = width; position > 0; position--) {
            out.append((char) (zero + digits.at(digits.point - position)));
            if (grouped && position > 1 && (position - 1) % groupingSize == 0) {
                int start = out.length();
                out.append(groupSeparator);
                fields.add(NumberFormat.Field.GROUPING_SEPARATOR, base + start, base + out.length());
            }
        }
        fields.add(NumberFormat.Field.INTEGER, base + integerStart, base + out.length());
        if (fractionCount > 0 || decimalSeparatorAlwaysShown) {
            int start = out.length();
            out.append(monetary ? symbols.getMonetaryDecimalSeparator() : symbols.getDecimalSeparator());
            fields.add(NumberFormat.Field.DECIMAL_SEPARATOR, base + start, base + out.length());
        }
        int fractionStart = out.length();
        for (int n = 0; n < fractionCount; n++) {
            out.append((char) (zero + digits.at(digits.point + n)));
        }
        fields.add(NumberFormat.Field.FRACTION, base + fractionStart, base + out.length());
    }

    private void appendScientific(StringBuilder out, Decimal digits, ExactValue exact, RoundingMode mode, int maxInteger,
            int minInteger, int maxFraction, int minFraction, Fields fields, int base) {
        char zero = symbols.getZeroDigit();
        boolean engineering = maxInteger > minInteger && maxInteger > 1;
        int integerCount;
        int exponent;
        Decimal shown;
        int fractionCount;
        if (digits.isZero()) {
            // Engineering notation shows zero as one integer digit, with fraction zeros up to the
            // pattern's minimum significant digits.
            shown = digits;
            integerCount = engineering ? 1 : minInteger;
            exponent = 0;
            fractionCount = engineering ? Math.max(minInteger + minFraction - 1, 0) : minFraction;
        } else {
            shown = digits.round(maxInteger + maxFraction, exact, mode);
            int scientific = shown.point - 1;
            if (engineering) {
                exponent = Math.floorDiv(scientific, maxInteger) * maxInteger;
                integerCount = scientific - exponent + 1;
            } else {
                integerCount = minInteger;
                exponent = scientific - integerCount + 1;
            }
            fractionCount = Math.max(shown.digits.length() - integerCount, minInteger + minFraction - integerCount);
            fractionCount = Math.max(fractionCount, 0);
        }
        int integerStart = out.length();
        for (int n = 0; n < integerCount; n++) {
            out.append((char) (zero + shown.at(n)));
        }
        fields.add(NumberFormat.Field.INTEGER, base + integerStart, base + out.length());
        if (fractionCount > 0 || decimalSeparatorAlwaysShown) {
            int start = out.length();
            out.append(symbols.getDecimalSeparator());
            fields.add(NumberFormat.Field.DECIMAL_SEPARATOR, base + start, base + out.length());
        }
        int fractionStart = out.length();
        for (int n = 0; n < fractionCount; n++) {
            out.append((char) (zero + shown.at(integerCount + n)));
        }
        fields.add(NumberFormat.Field.FRACTION, base + fractionStart, base + out.length());
        int start = out.length();
        out.append(symbols.getExponentSeparator());
        fields.add(NumberFormat.Field.EXPONENT_SYMBOL, base + start, base + out.length());
        if (exponent < 0) {
            start = out.length();
            out.append(symbols.getMinusSign());
            fields.add(NumberFormat.Field.EXPONENT_SIGN, base + start, base + out.length());
        }
        String power = Integer.toString(Math.abs(exponent));
        start = out.length();
        for (int n = power.length(); n < exponentWidth; n++) {
            out.append(zero);
        }
        for (int n = 0; n < power.length(); n++) {
            out.append((char) (zero + power.charAt(n) - '0'));
        }
        fields.add(NumberFormat.Field.EXPONENT, base + start, base + out.length());
    }

    /** A non-negative decimal 0.digits * 10^point with no leading or trailing zeros; zero has no digits. */
    private static final class Decimal {
        final String digits;
        final int point;

        Decimal(String digits, int point) {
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

        /**
         * The digits the JDK's DecimalFormat shows for a positive finite double. They differ from
         * Double.toString's, and these rules were found by comparing hundreds of thousands of
         * random doubles on OpenJDK 25:
         *
         * <ul>
         *   <li>An integer below 2^63 shows its exact digits, with the last k rounded half up, where
         *       k is (e - 52) / 3 - 1 for binary exponent e, and 0 when that is negative.
         *   <li>Any other value shows the shortest decimal of at least two digits that lies strictly
         *       inside its rounding interval, the closest such one when there are two. Double.toString
         *       also accepts a decimal on the interval's edge, which is why 1e23 shows as
         *       9.999999999999999E22 here.
         * </ul>
         *
         * <p>Two known differences remain: some subnormals below 1.6E-322, and about one double in a
         * hundred between 2^84 and 2^85, where the JDK's 17th digit is one lower.
         */
        static Decimal of(double value) {
            // Only zero and values from 1 up can be whole. A comparison alone takes a subnormal
            // for zero after a call to C that asks for that.
            boolean mayBeWhole = value >= 1 || Double.doubleToRawLongBits(value) == 0;
            if (mayBeWhole && value == Math.rint(value) && value < 0x1p63) {
                long whole = (long) value;
                int dropped = Math.max(0, (Math.getExponent(value) - 52) / 3 - 1);
                String digits = Long.toString(whole);
                BigDecimal rounded = new BigDecimal(whole).round(
                        new MathContext(digits.length() - dropped, RoundingMode.HALF_UP));
                return of(rounded);
            }
            BigDecimal exact = new BigDecimal(value);
            BigDecimal two = BigDecimal.valueOf(2);
            BigDecimal high = exact.add(new BigDecimal(Math.ulp(value)).divide(two));
            BigDecimal low = exact.add(new BigDecimal(Math.nextDown(value))).divide(two);
            int start = Math.max(2, digitCount(Double.toString(value)));
            for (int n = start; ; n++) {
                BigDecimal below = exact.round(new MathContext(n, RoundingMode.FLOOR));
                BigDecimal above = exact.round(new MathContext(n, RoundingMode.CEILING));
                boolean belowInside = below.compareTo(low) > 0 && below.compareTo(high) < 0;
                boolean aboveInside = above.compareTo(low) > 0 && above.compareTo(high) < 0;
                if (belowInside && aboveInside) {
                    int order = exact.subtract(below).compareTo(above.subtract(exact));
                    boolean useBelow = order < 0 || (order == 0 && !below.unscaledValue().testBit(0));
                    return of(useBelow ? below : above);
                } else if (belowInside) {
                    return of(below);
                } else if (aboveInside) {
                    return of(above);
                }
            }
        }

        /** The number of significant digits in Double.toString's text. */
        private static int digitCount(String text) {
            int e = text.indexOf('E');
            String mantissa = (e < 0 ? text : text.substring(0, e)).replace(".", "");
            int start = 0;
            while (start < mantissa.length() - 1 && mantissa.charAt(start) == '0') {
                start++;
            }
            int end = mantissa.length();
            while (end > start + 1 && mantissa.charAt(end - 1) == '0') {
                end--;
            }
            return end - start;
        }

        static Decimal of(BigDecimal value) {
            String unscaled = value.unscaledValue().toString();
            return new Decimal(unscaled, unscaled.length() - value.scale());
        }

        boolean isZero() {
            return digits.isEmpty();
        }

        /** The digit value at an index into the digits, which is 0 outside them. */
        int at(int index) {
            return index >= 0 && index < digits.length() ? digits.charAt(index) - '0' : 0;
        }

        /**
         * Keeps the first `count` digits, rounding the exact value with the mode when more remain. A
         * value whose first digit lies two or more places past the last kept one becomes zero in
         * every mode, UNNECESSARY included, as on the JDK.
         */
        Decimal round(int count, ExactValue exact, RoundingMode mode) {
            if (count >= digits.length()) {
                return this;
            }
            if (count < 0) {
                return new Decimal("", 0);
            }
            if (mode == RoundingMode.UNNECESSARY) {
                throw new ArithmeticException(UNNECESSARY_MESSAGE);
            }
            BigDecimal rounded = exact.get().setScale(count - point, mode);
            return of(rounded);
        }
    }

    // ---- Parsing ----

    @Override
    public Number parse(String text, ParsePosition pos) {
        int start = pos.getIndex();
        String nan = symbols.getNaN();
        if (text.startsWith(nan, start)) {
            pos.setIndex(start + nan.length());
            return Double.NaN;
        }
        // The longer of two matching prefixes wins. Equal ones leave the choice to the suffixes.
        int positiveLength = matched(text, positivePrefix.expand(symbols), start);
        int negativeLength = matched(text, negativePrefix.expand(symbols), start);
        int prefix = Math.max(positiveLength, negativeLength);
        Scanned number = null;
        if (prefix >= 0) {
            String infinity = symbols.getInfinity();
            if (text.startsWith(infinity, start + prefix)) {
                number = new Scanned();
                number.infinite = true;
                number.end = start + prefix + infinity.length();
            } else {
                number = scan(text, start + prefix);
            }
        }
        if (number == null) {
            pos.setErrorIndex(start);
            return null;
        }
        // The same choice again, among the signs whose prefix is still in the running.
        int positiveTail = positiveLength == prefix
                ? matched(text, positiveSuffix.expand(symbols), number.end) : -1;
        int negativeTail = negativeLength == prefix
                ? matched(text, negativeSuffix.expand(symbols), number.end) : -1;
        if (positiveTail == negativeTail) {
            pos.setErrorIndex(number.end);
            return null;
        }
        pos.setIndex(number.fraction >= 0 ? number.fraction : number.end + Math.max(positiveTail, negativeTail));
        return number.value(negativeTail > positiveTail);
    }

    /** The length of {@code affix} where it stands at {@code at}, and -1 where it does not. */
    private static int matched(String text, String affix, int at) {
        return text.startsWith(affix, at) ? affix.length() : -1;
    }

    /** The number part of parsed text. */
    private final class Scanned {
        boolean infinite;
        StringBuilder digits = new StringBuilder();
        /** The power of ten of the digits' last place. */
        long scale;
        int end;
        /** Where an integer parse met the decimal separator, which is where it leaves the position; -1 if nowhere. */
        int fraction = -1;

        /** Adds a digit on the right. Leading zeros are not kept. */
        void append(int digit) {
            if (digit != 0 || !digits.isEmpty()) {
                digits.append((char) ('0' + digit));
            }
        }

        Number value(boolean negative) {
            if (infinite || multiplier == 0) {
                if (!infinite && digits.isEmpty()) {
                    return Double.NaN;
                }
                return negative != multiplier < 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            }
            String text = digits.isEmpty() ? "0" : digits.toString();
            if (isParseBigDecimal()) {
                BigDecimal value = new BigDecimal(new BigInteger(text), (int) -scale);
                if (multiplier != 1) {
                    BigDecimal by = BigDecimal.valueOf(multiplier);
                    try {
                        value = value.divide(by);
                    } catch (ArithmeticException e) {
                        value = value.divide(by, getRoundingMode());
                    }
                }
                return negative ? value.negate() : value;
            }
            BigDecimal exact = new BigDecimal(new BigInteger(text), (int) Math.max(Math.min(-scale,
                    Integer.MAX_VALUE), Integer.MIN_VALUE));
            boolean zero = exact.signum() == 0;
            if (isParseIntegerOnly() || !(negative && zero)) {
                BigDecimal signed = negative ? exact.negate() : exact;
                BigInteger whole = null;
                if (signed.compareTo(BigDecimal.valueOf(Long.MIN_VALUE)) >= 0
                        && signed.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) <= 0) {
                    BigDecimal stripped = signed.stripTrailingZeros();
                    if (stripped.scale() <= 0) {
                        whole = stripped.toBigInteger();
                    }
                }
                if (whole != null) {
                    long value = whole.longValue();
                    if (multiplier == 1) {
                        return value;
                    }
                    if (value % multiplier == 0) {
                        return value / multiplier;
                    }
                    return divided(value);
                }
            }
            double value = Double.parseDouble(text + "E" + scale);
            if (negative) {
                value = -value;
            }
            return multiplier == 1 ? value : divided(value);
        }

        /**
         * The value over the multiplier, as a long when it is whole. An integer parse drops its
         * fraction.
         */
        private Number divided(double value) {
            double result = value / multiplier;
            long whole = (long) result;
            boolean negativeZero = result == 0 && 1 / result < 0;
            return isParseIntegerOnly() || result == whole && !negativeZero ? (Number) whole : (Number) result;
        }
    }

    /**
     * Reads digits, separators and an exponent from `start`; null when there are no digits. The
     * number ends at the last grouping separator when no digit follows it, even if a decimal
     * separator or an exponent does. An integer parse reads a fraction and the exponent after
     * it without using them, and fails on a number that starts with the decimal separator.
     */
    private Scanned scan(String text, int start) {
        boolean monetary = monetary();
        char point = monetary ? symbols.getMonetaryDecimalSeparator() : symbols.getDecimalSeparator();
        char comma = monetary ? symbols.getMonetaryGroupingSeparator() : symbols.getGroupingSeparator();
        Scanned number = new Scanned();
        boolean any = false;
        // The last grouping separator with no digit after it.
        int dangling = -1;
        int i = start;

        // The integer digits and their grouping separators.
        for (; i < text.length(); i++) {
            int digit = digitAt(text, i);
            if (digit >= 0) {
                number.append(digit);
                any = true;
                dangling = -1;
            } else if (text.charAt(i) == comma && comma != point && isGroupingUsed()) {
                // By probe, a subclass is asked about grouping only at a separator.
                dangling = i;
            } else {
                break;
            }
        }

        // The fraction.
        if (i < text.length() && text.charAt(i) == point) {
            if (isParseIntegerOnly()) {
                if (i == start) {
                    return null;
                }
                number.fraction = i;
            }
            for (int digit = digitAt(text, ++i); digit >= 0; digit = digitAt(text, ++i)) {
                if (number.fraction < 0) {
                    number.append(digit);
                    number.scale--;
                } else if (digit == 0 && number.digits.isEmpty()) {
                    // As on the JVM, a BigDecimal zero from an integer parse has one decimal
                    // place for each zero in the fraction.
                    number.scale--;
                }
                any = true;
                dangling = -1;
            }
        }
        if (!any) {
            return null;
        }

        // The exponent, which needs at least one digit. A second separator ends the number instead.
        String mark = symbols.getExponentSeparator();
        boolean separator = i < text.length()
                && (text.charAt(i) == point || text.charAt(i) == comma && isGroupingUsed());
        if (!separator && text.startsWith(mark, i)) {
            int at = i + mark.length();
            boolean minus = at < text.length() && text.charAt(at) == symbols.getMinusSign();
            if (minus) {
                at++;
            }
            int first = at;
            long power = 0;
            for (int digit = digitAt(text, at); digit >= 0; digit = digitAt(text, ++at)) {
                power = Math.min(power * 10 + digit, Integer.MAX_VALUE);
            }
            if (at > first) {
                if (number.fraction < 0) {
                    number.scale += minus ? -power : power;
                }
                i = at;
            }
        }

        // The place above the first digit fits an int, as a BigDecimal result on the JVM shows.
        number.scale = Math.min(number.scale, Integer.MAX_VALUE - number.digits.length());
        number.end = dangling >= 0 ? dangling : i;
        return number;
    }

    /** The value of the decimal digit at {@code i}, counted from the zero digit or Unicode's; -1 if none. */
    private int digitAt(String text, int i) {
        if (i >= text.length()) {
            return -1;
        }
        char c = text.charAt(i);
        int digit = c - symbols.getZeroDigit();
        return digit >= 0 && digit <= 9 ? digit : Character.digit(c, 10);
    }
}
