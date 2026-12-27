import java.io.PrintStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.Annotation;
import java.text.AttributedCharacterIterator;
import java.text.AttributedString;
import java.text.CharacterIterator;
import java.text.ChoiceFormat;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.FieldPosition;
import java.text.Format;
import java.text.MessageFormat;
import java.text.NumberFormat;
import java.text.ParseException;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.text.StringCharacterIterator;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;

/** java.text number, choice and message formats for the root and US locales. */
public class TextFormats {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            System.out.println(label + ": " + step.run());
        } catch (Exception e) {
            System.out.println(label + ": " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static final Locale[] LOCALES = {Locale.ROOT, Locale.US};

    static final double[] DOUBLES = {0.0, -0.0, 1.0, -1.5, 0.5, 2.5, 1234567.891, 0.125, 0.0001234, 1e-10, 1e21,
        123456789012345678.0, 0.1 + 0.2, 1.005, 2.675, 1.115, 0.045, 9.995, 99999.5, -0.0049, Double.MAX_VALUE,
        Double.MIN_VALUE, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 3.14159265358979};

    static FieldPosition argumentPosition() {
        FieldPosition position = new FieldPosition(MessageFormat.Field.ARGUMENT);
        position.setBeginIndex(30);
        position.setEndIndex(40);
        return position;
    }

    /** What a format element is handed, where fields land, and what null is told. */
    static void elementHandOver() {
        DecimalFormat plain = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        for (int size : new int[] {0, 3, 5}) {
            plain.setGroupingUsed(false);
            plain.setGroupingSize(size);
            MessageFormat message = new MessageFormat("{0}", Locale.US);
            message.setFormat(0, plain);
            System.out.println(plain.toPattern() + " " + plain.toLocalizedPattern() + " " + message.toPattern()
                    + " " + plain);
        }
        Format spy = new Format() {
            @Override
            public StringBuffer format(Object o, StringBuffer b, FieldPosition p) {
                b.append("<" + b.length() + " " + p.getField() + " " + p.getFieldAttribute() + " "
                        + p.getBeginIndex() + ".." + p.getEndIndex() + ">");
                p.setBeginIndex(7);
                p.setEndIndex(9);
                return o.equals(2) ? new StringBuffer("returned") : b;
            }

            @Override
            public Object parseObject(String s, ParsePosition p) {
                return null;
            }
        };
        MessageFormat message = new MessageFormat("a{0}b{1}c{0}", Locale.US);
        message.setFormats(new Format[] {spy, spy, spy});
        System.out.println(message.format(new Object[] {1, 2}, new StringBuffer("pre:"), argumentPosition()));
        String[] patterns = {"a{0}b{1}", "{0}{1}", "a{1}b{0}c{0}", "a{5}b{5}c{0}d{1}", "a{0}b{5}c{1}", "abc",
            "a{0,choice,0#'{3}'}b{1}", "{0,choice,0#|1#one}{1}", "a{0,number}b{1}"};
        Object[][] arguments = {null, {}, {0}, {0, "y"}, {null, "z"}, {"", "z"}, {"x", "yy"}};
        for (String pattern : patterns) {
            MessageFormat format = new MessageFormat(pattern, Locale.US);
            for (Object[] given : arguments) {
                if ((pattern.contains("number") || pattern.contains("choice")) && given != null && given.length > 0 && given[0] instanceof String) {
                    continue;
                }
                FieldPosition position = argumentPosition();
                String text = format.format(given, new StringBuffer(), position).toString();
                System.out.print(pattern + " " + Arrays.toString(given) + " [" + text + "] "
                        + position.getBeginIndex() + ".." + position.getEndIndex());
                if (given != null) {
                    AttributedCharacterIterator shown = format.formatToCharacterIterator(given);
                    for (char c = shown.first(); c != CharacterIterator.DONE; c = shown.setIndex(shown.getRunLimit())) {
                        System.out.print(" " + shown.getIndex() + "-" + shown.getRunLimit() + " "
                                + shown.getAttribute(MessageFormat.Field.ARGUMENT));
                    }
                }
                System.out.println();
            }
        }
        show("message iterator null", () -> new MessageFormat("a").formatToCharacterIterator(null));
        show("decimal iterator null", () -> new DecimalFormat("0").formatToCharacterIterator(null));
        show("integer iterator null", () -> NumberFormat.getIntegerInstance().formatToCharacterIterator(null));
        show("date iterator null", () -> new SimpleDateFormat("yyyy").formatToCharacterIterator(null));
    }

    public static void main(String[] args) {
        // UTF-8 whatever the JVM's stdout encoding, so non-ASCII results compare the same everywhere.
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        Locale.setDefault(Locale.US);
        symbols();
        instances();
        patterns();
        rounding();
        parsing();
        choices();
        choiceArrays();
        quotedChoices();
        attributedCopies();
        attributedSubRanges();
        attributedMergeOrder();
        choiceInfinities();
        messages();
        nullMessageArguments();
        iterators();
        choiceIterators();
        choiceSlices();
        elementFields();
        integralNumbers();
        positions();
        patternEdges();
        misplacedMarks();
        quotedLimits();
        affixEdges();
        quotes();
        currencyCodes();
        elementHandOver();
    }

    /**
     * Affixes the JDK reads past its grammar: quoted specials kept together, currency signs split by
     * the number, negative subpatterns whose number part is skipped, and affixes that leave the sign
     * of parsed text unknown. Each line shows the pattern, formatting, parsing and a round trip.
     */
    static void affixEdges() {
        String[] patterns = {"0'##'", "0'#''#'", "0'#'x'#'", "0'#'''", "0''''", "0'00'", "0'%%'", "0'\u00a4\u00a4'",
            "'#''#'0", "0'a'''", "0x'#'y", "0'#'%'#'", "0\u00a40\u00a4", "0\u00a4\u00a40\u00a4", "0\u00a4;0\u00a40\u00a4",
            "0\u00a40\u00a4\u00a4", "0\u00a40'\u00a4'", "0\u00a4'\u00a4'", "0\u00a4x0'\u00a4'", "0'\u00a4'0\u00a4",
            "0\u00a40\u00a40\u00a4", "0'%';0%", "0%;0'%'", "'-'0;-0", "0'%';'x'0%", "0x0E0E", "0x0E0Ey", "0x0E0EE",
            "0E0Ex0", "0x0E0Ex0", "0E0x0E", "0,'x'0", "0,%0", "0,x0,0", "0,x", "0;0.0,0", "0;0.0.0", "0;0#", "0;0E",
            "0;0,", "0;0Ex", "0;0x0E", "0;0%x0", "0E0;0E0EE", "0.0,0", "0;0%%", "%0;%%0", "0;%0%", "%0;\u20300", "%0;0%"};
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        for (String pattern : patterns) {
            show("affix " + pattern, () -> {
                DecimalFormat f = new DecimalFormat("0", us);
                f.applyPattern(pattern);
                String pos = f.format(12);
                String neg = f.format(-12);
                ParsePosition p = new ParsePosition(0);
                Number parsed = f.parse(neg, p);
                String common = pos + " | " + neg + " | " + parsed + "@" + p.getIndex() + "/" + p.getErrorIndex()
                        + " | " + f.getMultiplier() + " | " + f.getPositiveSuffix() + "/" + f.getNegativeSuffix();
                // The JVM's text for two quoted specials in a row reads back as another format, which
                // MessageUnwritable covers.
                if (pattern.contains("'#''#'")) {
                    return common;
                }
                DecimalFormat round = new DecimalFormat(f.toPattern(), us);
                return f.toPattern() + " | " + f.toLocalizedPattern() + " | " + round.format(-12) + " | " + common;
            });
        }
    }

    /**
     * Patterns where the JDK goes beyond its pattern grammar: digits after the suffix, 'E' after
     * the exponent, a negative subpattern with the positive affixes, and zero in engineering
     * notation.
     */
    static void patternEdges() {
        String[] patterns = {"0E0E0", "0E0E", "0E0E00", "#E0E0", "0.0E0E0", "0E00E0", "0E0E0E0", "0E0;0", "0E0E0;#",
            "0E0 E0", "0E0EE", "0E0E1", "0E0e0", "##0E0E0", "0E0E0.0", "0E0E0,0", "0E0E0E", "x0E0E0y", "0E0x0",
            "0x0", "0%0", "0E0x.", "0E0xE0", "0E0Ex", "0E0'E'", "0E0E;-0", "0E0E;(0)", "0x;0E0E", "0E0E%",
            "0.0E0x0.0", "#,##0E0E0", "#x#", "0x#", "0x,0", "0;0x0", "0E0x0E0", "0E0EEx", "0;0E0EEx", "x0E0E;y0E0Ez",
            "0E0E'E'", "0E0Ex0E", "#;#", "x#y;x#y", "x#y;x#", "-#;-#", "#%;#%", "#%;#'%'", "#,##0.00;#,##0.00",
            "(#,#00.);(#)", "#,##0.00####;#", "'x'#;x#", "##00E00", "######.0#E00", "###0000.##########E0",
            "######.##E0", "##0.00E0", "#00.0E00", "00.##E0"};
        Object[] values = {999999, -0.00123, 0, -0.0, new BigDecimal("0E-5"), BigInteger.ZERO, -12345.678};
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        for (String pattern : patterns) {
            show("pattern " + pattern, () -> {
                DecimalFormat f = new DecimalFormat(pattern, us);
                StringBuilder line = new StringBuilder(f.toPattern() + " pos=" + f.getPositivePrefix() + "/"
                        + f.getPositiveSuffix() + " neg=" + f.getNegativePrefix() + "/" + f.getNegativeSuffix()
                        + " int=" + f.getMinimumIntegerDigits() + "/" + f.getMaximumIntegerDigits() + " frac="
                        + f.getMinimumFractionDigits() + "/" + f.getMaximumFractionDigits() + " |");
                for (Object value : values) {
                    line.append(' ').append(f.format(value));
                }
                return line;
            });
        }
    }

    static void symbols() {
        for (Locale locale : LOCALES) {
            DecimalFormatSymbols s = DecimalFormatSymbols.getInstance(locale);
            System.out.println("symbols " + locale + ": zero=" + s.getZeroDigit() + " group=" + s.getGroupingSeparator()
                    + " decimal=" + s.getDecimalSeparator() + " permill=" + s.getPerMill() + " percent="
                    + s.getPercent() + " digit=" + s.getDigit() + " sep=" + s.getPatternSeparator() + " nan="
                    + s.getNaN() + " inf=" + s.getInfinity() + " minus=" + s.getMinusSign() + " currency="
                    + s.getCurrencySymbol() + " intl=" + s.getInternationalCurrencySymbol() + " monetary="
                    + s.getMonetaryDecimalSeparator() + " exp=" + s.getExponentSeparator() + " mgroup="
                    + s.getMonetaryGroupingSeparator() + " locale=" + s.getLocale());
            System.out.println("symbols equal " + s.equals(new DecimalFormatSymbols(locale)) + " hash "
                    + (s.hashCode() == new DecimalFormatSymbols(locale).hashCode()));
        }
    }

    static void instances() {
        for (Locale locale : LOCALES) {
            NumberFormat[] formats = {NumberFormat.getInstance(locale), NumberFormat.getNumberInstance(locale),
                NumberFormat.getIntegerInstance(locale), NumberFormat.getPercentInstance(locale),
                NumberFormat.getCurrencyInstance(locale)};
            String[] names = {"instance", "number", "integer", "percent", "currency"};
            for (int i = 0; i < formats.length; i++) {
                NumberFormat f = formats[i];
                String label = names[i] + " " + locale;
                System.out.println(label + " pattern=" + ((DecimalFormat) f).toPattern() + " localized="
                        + ((DecimalFormat) f).toLocalizedPattern() + " min/max int=" + f.getMinimumIntegerDigits()
                        + "/" + f.getMaximumIntegerDigits() + " frac=" + f.getMinimumFractionDigits() + "/"
                        + f.getMaximumFractionDigits() + " grouping=" + f.isGroupingUsed() + " intOnly="
                        + f.isParseIntegerOnly() + " mode=" + f.getRoundingMode());
                StringBuilder sb = new StringBuilder(label + ":");
                for (double d : DOUBLES) {
                    sb.append(" [").append(f.format(d)).append(']');
                }
                sb.append(" long [").append(f.format(-1234567890123L)).append(']');
                sb.append(" big [").append(f.format(new BigDecimal("-12345.6789"))).append(']');
                sb.append(" bigint [").append(f.format(new BigInteger("123456789012345678901234567890"))).append(']');
                System.out.println(sb);
            }
        }
        show("default instance", () -> NumberFormat.getInstance().format(1234.5));
        show("available", () -> NumberFormat.getAvailableLocales().length > 0);
    }

    static void patterns() {
        String[] patterns = {"#,##0.00", "0.###", "000.000", "#", "#.#", "##0.##E0", "0.0E00", "00.###E0", "##0.#####E0",
            "#,##0.00;(#,##0.00)", "0.00%", "‰#", "'#'#", "''0", "#,##,###", "0000", "#,##0.00 ¤",
            "¤¤ #,##0.00", "0.0;-0.0", ".00", "#.##%;#.##%-", "#,###", "0.000E0", "###,###.##E0", "@#",
            "0.0.0", "#,##0,", "0;0;0", "#E0.0", "0'"};
        double[] values = {0, 1, -1, 12.345, -1234.5678, 0.000123, 1234567.89, 1e-7, 1e15, 0.5, 1.5};
        for (String p : patterns) {
            show("pattern " + p, () -> {
                DecimalFormat f = new DecimalFormat(p, DecimalFormatSymbols.getInstance(Locale.US));
                StringBuilder sb = new StringBuilder(f.toPattern() + " |");
                for (double v : values) {
                    sb.append(" [").append(f.format(v)).append(']');
                }
                sb.append(" pos=").append(f.getPositivePrefix()).append('/').append(f.getPositiveSuffix());
                sb.append(" neg=").append(f.getNegativePrefix()).append('/').append(f.getNegativeSuffix());
                sb.append(" mult=").append(f.getMultiplier()).append(" group=").append(f.getGroupingSize());
                sb.append(" int=").append(f.getMinimumIntegerDigits()).append('/').append(f.getMaximumIntegerDigits());
                sb.append(" frac=").append(f.getMinimumFractionDigits()).append('/').append(f.getMaximumFractionDigits());
                return sb;
            });
        }
        DecimalFormat f = new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(Locale.US));
        f.setGroupingSize(4);
        f.setMultiplier(100);
        f.setPositivePrefix("+");
        f.setNegativeSuffix("-");
        f.setDecimalSeparatorAlwaysShown(true);
        f.setMinimumIntegerDigits(6);
        System.out.println("setters " + f.toPattern() + " " + f.format(12.3456) + " " + f.format(-7) + " " + f.format(0));
        f.applyPattern("0.00");
        System.out.println("applyPattern " + f.toPattern() + " " + f.format(3.14159));
        f.setMaximumFractionDigits(400);
        f.setMaximumIntegerDigits(400);
        System.out.println("caps " + f.getMaximumFractionDigits() + " " + f.getMaximumIntegerDigits() + " "
                + f.format(1.0 / 3));
        DecimalFormat big = new DecimalFormat("0.##############################");
        System.out.println("long fraction " + big.format(new BigDecimal("1.23456789012345678901234567890123")) + " "
                + big.format(0.1) + " " + big.format(1.0 / 3));
        DecimalFormat custom = new DecimalFormat("#,##0.00");
        DecimalFormatSymbols sym = DecimalFormatSymbols.getInstance(Locale.US);
        sym.setGroupingSeparator('.');
        sym.setDecimalSeparator(',');
        sym.setMinusSign('~');
        sym.setZeroDigit('٠');
        custom.setDecimalFormatSymbols(sym);
        System.out.println("custom symbols " + custom.format(-1234567.891) + " " + custom.toLocalizedPattern());
        show("clone equals", () -> custom.equals(custom.clone()) + " " + (custom.hashCode() == custom.clone().hashCode()));
        show("bad pattern", () -> new DecimalFormat("#,##0.0#0"));
        show("bad pattern 2", () -> new DecimalFormat("0.0E"));
        show("bad pattern 3", () -> new DecimalFormat("'abc"));
        show("format object", () -> NumberFormat.getInstance(Locale.US).format("x"));
        show("format null", () -> NumberFormat.getInstance(Locale.US).format(null));
        show("BigInteger exact", () -> new DecimalFormat("#,##0").format(new BigInteger("98765432109876543210")));
        show("long min", () -> new DecimalFormat("#,##0").format(Long.MIN_VALUE));
    }

    static void rounding() {
        double[] values = {0.5, 1.5, 2.5, -0.5, -2.5, 1.005, 2.675, 0.125, 0.135, 1.45, 8.345, 0.0005, 9.9999, 0.1 + 0.2};
        for (RoundingMode mode : RoundingMode.values()) {
            DecimalFormat f = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US));
            f.setRoundingMode(mode);
            DecimalFormat whole = new DecimalFormat("0", DecimalFormatSymbols.getInstance(Locale.US));
            whole.setRoundingMode(mode);
            StringBuilder sb = new StringBuilder("round " + mode + ":");
            for (double v : values) {
                try {
                    sb.append(" [").append(f.format(v)).append('|').append(whole.format(v)).append(']');
                } catch (ArithmeticException e) {
                    sb.append(" [").append(e.getMessage()).append(']');
                }
            }
            System.out.println(sb);
        }
        DecimalFormat f = new DecimalFormat("0.00");
        StringBuilder sb = new StringBuilder("floats:");
        float[] floats = {0.125f, 1.005f, 2.675f, 0.1f, 3.3333333f, 1e10f};
        for (float v : floats) {
            sb.append(" [").append(f.format(v)).append(']');
        }
        System.out.println(sb);
    }

    static void parsing() {
        NumberFormat f = NumberFormat.getInstance(Locale.US);
        String[] texts = {"1,234.5", "-1,234.5", "1234", "12abc", "abc", "", "1.2.3", "1,2,3", "-0", "0.0",
            "∞", "NaN", "1E5", "9223372036854775807", "9223372036854775808", "-9223372036854775808", "1,234.",
            ".5", "+5", "1 234", "00012"};
        for (String t : texts) {
            show("parse " + t, () -> {
                ParsePosition pos = new ParsePosition(0);
                Number n = f.parse(t, pos);
                return (n == null ? "null" : n + " " + n.getClass().getSimpleName()) + " index=" + pos.getIndex()
                        + " error=" + pos.getErrorIndex();
            });
        }
        show("parse throws", () -> f.parse("x1"));
        show("parse prefix", () -> f.parse("12x"));
        NumberFormat integerOnly = NumberFormat.getInstance(Locale.US);
        integerOnly.setParseIntegerOnly(true);
        show("parse integer only", () -> integerOnly.parse("12.75"));
        DecimalFormat big = new DecimalFormat("#,##0.###");
        big.setParseBigDecimal(true);
        show("parse BigDecimal", () -> big.parse("-1,234.5670"));
        show("parse BigDecimal huge", () -> big.parse("123456789012345678901234567890.5"));
        DecimalFormat percent = (DecimalFormat) NumberFormat.getPercentInstance(Locale.US);
        show("parse percent", () -> percent.parse("45%"));
        show("parse percent missing", () -> percent.parse("45"));
        DecimalFormat currency = (DecimalFormat) NumberFormat.getCurrencyInstance(Locale.US);
        show("parse currency", () -> currency.parse("-$1,234.56"));
        DecimalFormat paren = new DecimalFormat("#,##0.00;(#,##0.00)");
        show("parse negative pattern", () -> paren.parse("(12.50)"));
        show("parse exponent", () -> new DecimalFormat("0.###E0").parse("1.234E3"));
        show("parse object", () -> f.parseObject("42"));
        show("parse object error", () -> f.parseObject("x"));
    }

    static void choices() {
        ChoiceFormat c = new ChoiceFormat("0#none|1#one|1<many|10#lots");
        double[] values = {-1, 0, 0.5, 1, 1.5, 2, 10, 100, Double.NaN};
        StringBuilder sb = new StringBuilder("choice " + c.toPattern() + ":");
        for (double v : values) {
            sb.append(" [").append(c.format(v)).append(']');
        }
        System.out.println(sb);
        System.out.println("choice limits " + java.util.Arrays.toString(c.getLimits()) + " "
                + java.util.Arrays.toString(c.getFormats()));
        ChoiceFormat arrays = new ChoiceFormat(new double[] {0, 1, 2}, new String[] {"zero", "one", "two+"});
        System.out.println("choice arrays " + arrays.toPattern() + " " + arrays.format(5) + " " + arrays.format(1L));
        System.out.println("nextDouble " + ChoiceFormat.nextDouble(1.0) + " " + ChoiceFormat.previousDouble(1.0) + " "
                + ChoiceFormat.nextDouble(1.0, false));
        show("choice parse", () -> c.parse("many", new ParsePosition(0)));
        show("choice bad", () -> new ChoiceFormat("0#a|x#b"));
        show("choice quoted", () -> new ChoiceFormat("0#'|'pipe|1#it''s").format(0) + " "
                + new ChoiceFormat("0#'|'pipe|1#it''s").format(1));
        show("choice equals", () -> c.equals(c.clone()) + " " + (c.hashCode() == c.clone().hashCode()));
        show("choice empty", () -> new ChoiceFormat("").format(1));
    }

    /** Neither an array handed in nor one handed out writes through to the format. */
    static void choiceArrays() {
        double[] limits = {1, 2};
        String[] formats = {"one", "two"};
        ChoiceFormat built = new ChoiceFormat(limits, formats);
        ChoiceFormat set = new ChoiceFormat("0#x");
        set.setChoices(limits, formats);
        limits[0] = 9;
        formats[1] = "changed";
        System.out.println("choice kept " + built.toPattern() + " " + set.toPattern());
        built.getLimits()[0] = 9;
        ((String[]) built.getFormats())[1] = "changed";
        System.out.println("choice handed out " + built.toPattern() + " " + (built.getLimits() == built.getLimits())
                + " " + (built.getFormats() == built.getFormats()) + " " + built.getFormats().getClass().getSimpleName());
        show("choice lengths", () -> {
            set.setChoices(new double[] {1}, new String[0]);
            return "set";
        });
        System.out.println("choice after refusal " + set.toPattern());
    }

    /** A null argument prints as null under every format type, and the caller's array keeps it. */
    static void nullMessageArguments() {
        String[] patterns = {"{0}", "{0,number}", "{0,number,integer}", "{0,number,percent}", "{0,number,#.##}",
            "{0,choice,0#none|1#one}"};
        for (String pattern : patterns) {
            show("null argument " + pattern, () -> {
                Object[] values = {null, "x"};
                String text = MessageFormat.format(pattern + " {1} {0}", values);
                return text + " kept " + (values[0] == null);
            });
        }
        show("null argument array", () -> MessageFormat.format("{0} {1}", (Object[]) null));
    }

    static void messages() {
        Object[] args = {"Ann", 3, 1234.5, -0.25, 1500000L, new BigDecimal("2.50")};
        String[] patterns = {"{0} has {1} items", "{1,number} and {2,number}", "{2,number,integer} {2,number,percent}",
            "{2,number,currency}", "{2,number,#.#}", "{1,choice,0#no files|1#one file|1<{1,number,integer} files}",
            "It''s {0}", "'{0}' is literal", "{0}{0}", "{5}", "{3,number,percent}", "{4}", "{9} missing",
            "{0,number}", "brace '{' and '}'", "{1,number,0000}"};
        for (String p : patterns) {
            show("message " + p, () -> MessageFormat.format(p, args));
        }
        MessageFormat m = new MessageFormat("{0} -> {1,number,#.##}", Locale.US);
        show("message object", () -> m.format(new Object[] {"x", 3.14159}) + " pattern=" + m.toPattern() + " locale="
                + m.getLocale());
        show("message parse", () -> java.util.Arrays.toString(m.parse("y -> 2.5")));
        show("message parse fail", () -> m.parse("nothing"));
        show("message bad", () -> new MessageFormat("{0"));
        show("message bad type", () -> new MessageFormat("{0,bogus}"));
        show("message bad index", () -> new MessageFormat("{x}"));
        for (String index : new String[] {"9999", "10000", "010000", "-1", "-01", "-0", "+1", "2147483648", "", " 1", "-1,bogus"}) {
            show("message index [" + index + "]", () -> {
                try {
                    return new MessageFormat("{" + index + "}").toPattern();
                } catch (IllegalArgumentException e) {
                    return e.getMessage() + " | " + e.getCause();
                }
            });
        }
        show("message null arg", () -> MessageFormat.format("{0} {1}", "a", null));
        show("message formats", () -> m.getFormats().length + " " + m.getFormatsByArgumentIndex().length);
        show("message set format", () -> {
            MessageFormat mf = new MessageFormat("{0}");
            mf.setFormat(0, NumberFormat.getPercentInstance(Locale.US));
            return mf.format(new Object[] {0.5}) + " " + mf.toPattern();
        });
        show("message equals", () -> m.equals(m.clone()) + " " + (m.hashCode() == m.clone().hashCode()));
        show("message string format", () -> m.format(new Object[] {"z", 1}, new StringBuffer("<"), null));
    }

    static void quotes() {
        for (String p : new String[] {"''", "'''", "''''", "''''''", "a''''b", "'''{0}'''", "''''{0}", "'{0}''' {0}",
                "{0,choice,0#''''|1#a''''b {0}}", "{0,number,''''#}", "{0,number,'#'''#}"}) {
            show("quoted " + p, () -> "[" + MessageFormat.format(p, 1) + "]");
        }
    }

    static void currencyCodes() {
        for (String code : new String[] {"", "U", "US", "USDD", "usd", "Usd", "U$D", "1SD", "US1", "USd", "USÉ", "USD"}) {
            show("currency [" + code + "]", () -> java.util.Currency.getInstance(code));
        }
    }

    /** A number that answers 0, then 1, and so on, so that each asking shows. */
    static final class Askings extends Number {
        int asked;

        @Override
        public int intValue() {
            return asked++;
        }

        @Override
        public long longValue() {
            return asked++;
        }

        @Override
        public float floatValue() {
            return asked++;
        }

        @Override
        public double doubleValue() {
            return asked++;
        }
    }

    static final class OwnIterator extends ChoiceFormat {
        OwnIterator() {
            super("0#zero|1#one");
        }

        @Override
        public AttributedCharacterIterator formatToCharacterIterator(Object object) {
            AttributedString text = new AttributedString("own");
            text.addAttribute(NumberFormat.Field.SIGN, "mine", 0, 1);
            return text.getIterator();
        }
    }

    /** A choice format whose iterator is the part [from, to) of a marked text, handed over at {@code at}. */
    static final class Sliced extends ChoiceFormat {
        private final String whole;
        private final int[] bounds;

        Sliced(String whole, int from, int to, int markFrom, int markTo, int at) {
            super("0#x");
            this.whole = whole;
            this.bounds = new int[] {from, to, markFrom, markTo, at};
        }

        @Override
        public AttributedCharacterIterator formatToCharacterIterator(Object object) {
            AttributedString text = new AttributedString(whole);
            text.addAttribute(NumberFormat.Field.SIGN, "mine", bounds[2], bounds[3]);
            text.addAttribute(MessageFormat.Field.ARGUMENT, 9, bounds[2], bounds[3]);
            AttributedCharacterIterator part = text.getIterator(null, bounds[0], bounds[1]);
            part.setIndex(bounds[4]);
            return part;
        }
    }

    static void slice(String label, String pattern, Sliced choice) {
        MessageFormat message = new MessageFormat(pattern);
        message.setFormat(0, choice);
        choiceElement(label, message, 1);
    }

    static void choiceSlices() {
        slice("slice", "ab{0}cd", new Sliced("Xyz", 1, 3, 1, 2, 1));
        slice("slice further right", "ab{0}cd", new Sliced("XYZvw", 3, 5, 4, 5, 3));
        slice("slice past the message", "{0}", new Sliced("012345vw", 6, 8, 0, 8, 6));
        slice("run across the slice's start", "ab{0}cd", new Sliced("Xyzw", 2, 4, 0, 3, 2));
        slice("empty slice", "ab{0}cd", new Sliced("Xyz", 1, 1, 0, 3, 1));
        slice("handed over at the end", "ab{0}cd", new Sliced("yz", 0, 2, 0, 1, 2));
        slice("handed over in the middle", "ab{0}cd", new Sliced("wxyz", 0, 4, 0, 1, 3));
        slice("starts with U+FFFF", "ab{0}cd", new Sliced("\uFFFFyz", 0, 3, 1, 2, 0));
        for (String text : new String[] {"a\uFFFFb", "xy\uFFFF", "\uFFFFxy", "\uFFFF"}) {
            choiceElement("U+FFFF in a choice", new MessageFormat("ab{0,choice,0#" + text + "}cd"), 1);
        }
    }

    /** The text of a choice element in an iterator, its attributed runs, and how often it asked. */
    static void choiceElement(String label, MessageFormat message, Object argument) {
        show(label, () -> {
            AttributedCharacterIterator it = message.formatToCharacterIterator(new Object[] {argument});
            StringBuilder out = new StringBuilder();
            for (int i = it.getBeginIndex(); i < it.getEndIndex(); i = it.getRunLimit()) {
                it.setIndex(i);
                out.append(' ').append(i).append("..").append(it.getRunLimit()).append(it.getAttributes().entrySet()
                        .stream().map(Object::toString).sorted().toList());
            }
            out.append(' ');
            // By index: U+FFFF in the text is the char that next() returns at the end.
            for (int i = it.getBeginIndex(); i < it.getEndIndex(); i++) {
                char c = it.setIndex(i);
                out.append(c == '\uFFFF' ? "<FFFF>" : String.valueOf(c));
            }
            if (argument instanceof Askings askings) {
                out.append(" asked ").append(askings.asked);
            }
            return out;
        });
    }

    static void choiceIterators() {
        MessageFormat plain = new MessageFormat("ab{0,choice,0#zero|1#one|2#two}cd");
        choiceElement("choice iterator", plain, new Askings());
        choiceElement("choice iterator of 1", plain, 1);
        choiceElement("choice iterator, empty text", new MessageFormat("ab{0,choice,0#|1#}cd"), new Askings());
        MessageFormat own = new MessageFormat("ab{0}cd");
        own.setFormat(0, new OwnIterator());
        choiceElement("choice subclass iterator", own, 1.0);
        choiceElement("choice subclass iterator, counted", own, new Askings());
    }

    /** What a message's own calls on a program's format, choice format and number add up to. */
    static final StringBuilder ASKED = new StringBuilder();

    /** Formats as {@code text}; its iterator is {@code shown}, or the inherited one when that is null. */
    static final class Logged extends Format {
        private final String text;
        private final String shown;

        Logged(String text, String shown) {
            this.text = text;
            this.shown = shown;
        }

        @Override
        public StringBuffer format(Object object, StringBuffer buffer, FieldPosition field) {
            ASKED.append("format ");
            return buffer.append(text);
        }

        @Override
        public AttributedCharacterIterator formatToCharacterIterator(Object object) {
            ASKED.append("iterator ");
            if (shown == null) {
                return super.formatToCharacterIterator(object);
            }
            AttributedString out = new AttributedString(shown);
            if (!shown.isEmpty()) {
                out.addAttribute(NumberFormat.Field.SIGN, "mine");
            }
            return out.getIterator();
        }

        @Override
        public Object parseObject(String source, ParsePosition position) {
            return null;
        }
    }

    static final class LoggedChoice extends ChoiceFormat {
        LoggedChoice(String pattern) {
            super(pattern);
        }

        @Override
        public StringBuffer format(double number, StringBuffer buffer, FieldPosition field) {
            ASKED.append("double ");
            return super.format(number, buffer, field);
        }

        @Override
        public AttributedCharacterIterator formatToCharacterIterator(Object object) {
            ASKED.append("iterator ");
            AttributedString out = new AttributedString("yy");
            out.addAttribute(NumberFormat.Field.SIGN, "mine", 0, 1);
            return out.getIterator();
        }
    }

    static final class LoggedNumber extends Number {
        @Override
        public int intValue() {
            ASKED.append("int ");
            return 1;
        }

        @Override
        public long longValue() {
            ASKED.append("long ");
            return 1;
        }

        @Override
        public float floatValue() {
            ASKED.append("float ");
            return 1;
        }

        @Override
        public double doubleValue() {
            ASKED.append("double-value ");
            return 1;
        }
    }

    /** The message as text with its argument's field, then as an iterator's runs, and what each asked. */
    static void elements(String label, String pattern, Format own, Object... arguments) {
        MessageFormat message = new MessageFormat(pattern, Locale.US);
        if (own != null) {
            message.setFormat(0, own);
        }
        ASKED.setLength(0);
        show(label + " text", () -> {
            FieldPosition argument = new FieldPosition(MessageFormat.Field.ARGUMENT);
            StringBuffer out = message.format(arguments, new StringBuffer("->"), argument);
            return out + " " + argument.getBeginIndex() + ".." + argument.getEndIndex() + " asked " + ASKED;
        });
        ASKED.setLength(0);
        show(label + " iterator", () -> {
            AttributedCharacterIterator it = message.formatToCharacterIterator(arguments);
            StringBuilder out = new StringBuilder("'");
            for (int i = it.getBeginIndex(); i < it.getEndIndex(); i++) {
                out.append(it.setIndex(i));
            }
            out.append('\'');
            for (int i = it.getBeginIndex(); i < it.getEndIndex(); i = it.getRunLimit()) {
                it.setIndex(i);
                out.append(' ').append(i).append("..").append(it.getRunLimit()).append(it.getAttributes().entrySet()
                        .stream().map(Object::toString).sorted().toList());
            }
            return out + " asked " + ASKED;
        });
    }

    /** Elements that show nothing, a choice's nested message, and what an iterator asks of a format. */
    static void elementFields() {
        elements("empty argument", "ab{0}cd", null, "");
        elements("empty argument alone", "{0}", null, "");
        elements("empty arguments", "{0}{1}", null, "", "");
        elements("empty between", "a{0}{1}{2}b", null, "q", "", "q");
        elements("one argument around an empty one", "{0}{1}{0}", null, "q", "");
        elements("empty choice text", "ab{0,choice,0#|1#}cd", null, 1);
        elements("nested", "ab{0,choice,0#x{0}y}cd", null, 1);
        elements("nested other argument", "ab{0,choice,0#x{1}y}cd", null, 1, 5);
        elements("nested two", "ab{0,choice,0#{1}-{0,number}}cd", null, 1.5, "s");
        elements("nested empty", "ab{0,choice,0#'{'1'}'}cd", null, 1, "");
        elements("nested missing", "ab{0,choice,0#'{'3'}'}cd", null, 1);
        elements("nested no field", "ab{0,choice,0#'''{'''}cd", null, 1);
        elements("nested twice", "ab{1,choice,0#'{'0,choice,0#y'{'2'}'z'}'}cd", null, 1, 1, "w");
        elements("own choice", "ab{0}cd", new LoggedChoice("0#zero|1#one"), 1.0);
        elements("own choice, nested", "ab{0}cd", new LoggedChoice("0#a{0}|1#b{0}"), 1.0);
        elements("own format", "a{0}b", new Logged("XY", "pqr"), 1);
        elements("own format, empty iterator", "a{0}b", new Logged("XY", ""), 1);
        elements("own format, empty text", "a{0}b", new Logged("", "pq"), 1);
        elements("own format, both empty", "a{0}b", new Logged("", ""), 1);
        elements("own format, inherited iterator", "a{0}b", new Logged("XY", null), 1);
        elements("own format, inherited empty", "a{0}b", new Logged("", null), 1);
        elements("own format, braces", "a{0}b", new Logged("{1}", "{1}"), 1, 2);
        elements("number element of an own number", "a{0,number}b", null, new LoggedNumber());
        elements("plain element of an own number", "a{0}b", null, new LoggedNumber());
    }

    /** Which arguments reach a choice format as a long, and which the number iterator accepts. */
    static void integralNumbers() {
        Object[] arguments = {(byte) 1, (short) 1, 1, 1L, BigInteger.ONE, BigInteger.ONE.shiftLeft(70),
            new BigDecimal("1.5"), 1.0f, 1.0, new AtomicInteger(1), new AtomicLong(1), new LongAdder(),
            new DoubleAdder(), new LoggedNumber()};
        LoggedChoice choice = new LoggedChoice("0#zero|1#one");
        DecimalFormat decimal = new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.US));
        for (Object argument : arguments) {
            String kind = argument.getClass().getSimpleName() + " " + (argument instanceof LoggedNumber ? "" : argument);
            ASKED.setLength(0);
            show(kind + " choice", () -> choice.format(argument) + " asked " + ASKED);
            ASKED.setLength(0);
            show(kind + " iterator", () -> {
                AttributedCharacterIterator it = decimal.formatToCharacterIterator(argument);
                StringBuilder out = new StringBuilder();
                for (char c = it.first(); c != CharacterIterator.DONE; c = it.next()) {
                    out.append(c);
                }
                return out + " asked " + ASKED;
            });
        }
        ASKED.setLength(0);
        show("choice of a long", () -> choice.format(5L) + " "
                + choice.format(5L, new StringBuffer(), new FieldPosition(0)) + " asked " + ASKED);
        DecimalFormat tripled = new DecimalFormat("0", DecimalFormatSymbols.getInstance(Locale.US));
        tripled.setMultiplier(3);
        show("large atomic", () -> {
            AtomicLong large = new AtomicLong(Long.MAX_VALUE);
            return tripled.format(large) + " " + NumberFormat.getInstance(Locale.US).format((Object) large) + " "
                    + new MessageFormat("{0,number}", Locale.US).format(new Object[] {large});
        });
    }

    static void iterators() {
        StringCharacterIterator it = new StringCharacterIterator("hello", 1, 4, 2);
        StringBuilder sb = new StringBuilder("iterator:");
        sb.append(' ').append(it.current()).append(' ').append(it.getBeginIndex()).append(' ').append(it.getEndIndex());
        for (char c = it.first(); c != CharacterIterator.DONE; c = it.next()) {
            sb.append(" ").append(c).append('@').append(it.getIndex());
        }
        sb.append(" next-at-end=").append((int) it.next()).append(" index=").append(it.getIndex());
        sb.append(" last=").append(it.last());
        for (char c = it.previous(); c != CharacterIterator.DONE; c = it.previous()) {
            sb.append(' ').append(c);
        }
        sb.append(" setIndex=").append(it.setIndex(3));
        System.out.println(sb);
        StringCharacterIterator plain = new StringCharacterIterator("ab");
        System.out.println("iterator plain " + plain.current() + plain.next() + (int) plain.next() + " "
                + plain.getIndex());
        show("iterator clone", () -> {
            StringCharacterIterator c = (StringCharacterIterator) it.clone();
            return c.equals(it) + " " + (c.hashCode() == it.hashCode()) + " " + c.current();
        });
        show("iterator setText", () -> {
            plain.setText("xyz");
            return plain.current() + " " + plain.getEndIndex();
        });
        show("iterator empty", () -> (int) new StringCharacterIterator("").current() + " "
                + (int) new StringCharacterIterator("").last());
        show("iterator bad range", () -> new StringCharacterIterator("abc", 2, 1, 2));
        show("iterator bad pos", () -> new StringCharacterIterator("abc", 0, 2, 3));
        show("iterator bad setIndex", () -> new StringCharacterIterator("abc").setIndex(4));
    }

    /** Which refusal a '0', '#', ',' or 'E' out of place gets, and the 'E's before a ';'. */
    static void misplacedMarks() {
        String[] patterns = {"0#", "0#0", "0#.0", "0.#0", ".#0", "#.#0", "0#..", ".,.", "0.,", "0#E0", "0#%0",
            "0#x.#0", "0#;0", "#0", "0.#", ".E0", ",E0", "#E0", "E0", ".E0.", "0E0E;", "0E0E", "0E0EE;", "'a'0E0E;",
            "0E0E;0"};
        for (String pattern : patterns) {
            show("marks " + pattern, () -> {
                DecimalFormat f = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US));
                return f.toPattern() + " " + f.format(-12.5) + " [" + f.getNegativePrefix() + "|"
                        + f.getNegativeSuffix() + "]";
            });
        }
    }

    /** Quotes are undone in a limit as in a format, and a quoted relation is part of the limit's text. */
    static void quotedLimits() {
        String[] patterns = {"'1'#a", "1'#'a", "'1#'a", "'-'1#a", "-'1'<a", "1' '#a", "'\u221E'#a", "-'\u221E'<a",
            "'1'0#a", "1#a|'2'#b", "1#a|2'<'b", "''1#a", "1''#a", "'#1#a", "1#a|'2#b", "1'|'2#a", "'|'1#a", "'<'#a",
            "' 1 '#a", "1e'1'#a", "'N'aN#a", " \u221E #a", " x #a", " #a", "1#a|  #b", "1#a| |2#b", "|1#a", "'", "#a"};
        for (String pattern : patterns) {
            show("limits " + pattern, () -> {
                ChoiceFormat f = new ChoiceFormat(pattern);
                return java.util.Arrays.toString(f.getLimits()) + java.util.Arrays.toString(f.getFormats());
            });
        }
    }

    static void quotedChoices() {
        String[] texts = {"it's", "'", "''", "a|b", "a#b", "a<b", "a≤b", "'|", "|'x", "a'b'c", "'a'", "", " "};
        for (String text : texts) {
            ChoiceFormat format = new ChoiceFormat(new double[] {1, 2}, new String[] {text, "z"});
            String pattern = format.toPattern();
            System.out.println("quoted choice [" + text + "]: " + pattern + " reads " + new ChoiceFormat(pattern).format(1));
        }
    }

    static class Mark extends AttributedCharacterIterator.Attribute {
        Mark() {
            super("mark");
        }
    }

    static String runs(AttributedString text) {
        AttributedCharacterIterator it = text.getIterator();
        StringBuilder out = new StringBuilder(it.getBeginIndex() + "-" + it.getEndIndex() + " ");
        for (char c = it.first(); c != CharacterIterator.DONE; c = it.next()) {
            out.append(c).append(it.getAttributes().values());
        }
        return out.toString();
    }

    static void attributedCopies() {
        Mark mark = new Mark();
        AttributedString full = new AttributedString("abcdef");
        full.addAttribute(mark, "x", 3, 6);
        full.addAttribute(mark, new Annotation("n"), 0, 2);
        AttributedCharacterIterator.Attribute[] keys = {mark};
        int[][] ranges = {{0, 6}, {2, 5}, {1, 6}, {4, 4}, {6, 6}};
        for (int[] r : ranges) {
            show("attributed copy " + r[0] + " " + r[1], () -> runs(new AttributedString(full.getIterator(keys, r[0], r[1]))));
        }
        show("attributed copy of all keys",
                () -> runs(new AttributedString(full.getIterator(), 1, 4, (AttributedCharacterIterator.Attribute[]) null)));
        show("attributed copy mid-way", () -> {
            AttributedCharacterIterator it = full.getIterator(keys, 2, 5);
            it.setIndex(4);
            return runs(new AttributedString(it));
        });
    }

    /** Touching ranges of one value are one run, whichever range was added first. */
    static void attributedMergeOrder() {
        Mark mark = new Mark();
        int[][][] orders = {{{2, 5}, {5, 8}}, {{5, 8}, {2, 5}}, {{0, 2}, {5, 8}, {2, 5}}, {{5, 8}, {0, 2}, {2, 5}},
            {{2, 4}, {6, 8}, {4, 6}}, {{6, 8}, {2, 4}, {4, 6}}, {{1, 3}, {5, 7}, {3, 5}, {0, 8}}, {{3, 5}, {0, 3}}};
        for (int[][] order : orders) {
            AttributedString text = new AttributedString("abcdefgh");
            StringBuilder label = new StringBuilder("merge order");
            for (int[] r : order) {
                text.addAttribute(mark, "x", r[0], r[1]);
                label.append(' ').append(r[0]).append('-').append(r[1]);
            }
            AttributedCharacterIterator it = text.getIterator();
            for (int index : new int[] {0, 3, 6}) {
                it.setIndex(index);
                label.append(" @").append(index).append('=').append(it.getRunStart(mark)).append('-')
                        .append(it.getRunLimit(mark));
            }
            show(label.toString(), () -> runs(text));
        }
    }

    /** An infinite limit stays infinite after '<', and prints with the infinity sign. */
    static void choiceInfinities() {
        String[] patterns = {"-\u221E<low|1.0<high", "-\u221E#low|0#zero", "-\u221E<a|0<b|\u221E<c", "-\u221E<a|\u221E#b",
            "0#zero|\u221E<top"};
        for (String pattern : patterns) {
            show("choice infinity " + pattern, () -> {
                ChoiceFormat f = new ChoiceFormat(pattern);
                StringBuilder out = new StringBuilder(java.util.Arrays.toString(f.getLimits()) + " " + f.toPattern());
                for (double v : new double[] {Double.NEGATIVE_INFINITY, -1e300, 0, 1, Double.POSITIVE_INFINITY}) {
                    out.append(" [").append(f.format(v)).append(']');
                }
                return out;
            });
        }
        System.out.println("choice nextDouble infinities " + ChoiceFormat.nextDouble(Double.NEGATIVE_INFINITY) + " "
                + ChoiceFormat.nextDouble(Double.POSITIVE_INFINITY) + " " + ChoiceFormat.previousDouble(Double.POSITIVE_INFINITY)
                + " " + ChoiceFormat.previousDouble(Double.NEGATIVE_INFINITY));
    }

    /** Values and runs at every position of every sub-range, including runs the sub-range cuts. */
    static void attributedSubRanges() {
        Mark mark = new Mark();
        String[] layouts = {"1-3p,5-7p", "0-8p", "2-6n", "0-2n,3-6p", "0-3p,3-6p,6-8n", "1-2p,2-3n,3-4p", ""};
        for (String layout : layouts) {
            AttributedString text = new AttributedString("abcdefgh");
            for (String run : layout.isEmpty() ? new String[0] : layout.split(",")) {
                int from = run.charAt(0) - '0';
                Object value = run.charAt(3) == 'n' ? new Annotation("n" + from) : "p" + from;
                text.addAttribute(mark, value, from, run.charAt(2) - '0');
            }
            for (int begin = 0; begin < 8; begin++) {
                for (int end = begin; end <= 8; end++) {
                    AttributedCharacterIterator it = text.getIterator(null, begin, end);
                    StringBuilder out = new StringBuilder("[" + layout + "] " + begin + "," + end + ": keys=" + it.getAllAttributeKeys().size());
                    for (int i = begin; i <= end; i++) {
                        it.setIndex(i);
                        Object value = it.getAttribute(mark);
                        out.append(' ').append(value instanceof Annotation a ? a.getValue() : value)
                                .append('@').append(it.getRunStart(mark)).append('-').append(it.getRunLimit(mark));
                    }
                    System.out.println(out);
                }
            }
        }
    }

    static void positions() {
        FieldPosition fp = new FieldPosition(NumberFormat.INTEGER_FIELD);
        StringBuffer out = NumberFormat.getInstance(Locale.US).format(-1234.56, new StringBuffer(), fp);
        System.out.println("field integer " + out + " " + fp.getBeginIndex() + "-" + fp.getEndIndex() + " " + fp);
        FieldPosition frac = new FieldPosition(NumberFormat.FRACTION_FIELD);
        NumberFormat.getInstance(Locale.US).format(-1234.56, new StringBuffer(), frac);
        System.out.println("field fraction " + frac.getBeginIndex() + "-" + frac.getEndIndex());
        FieldPosition attr = new FieldPosition(NumberFormat.Field.GROUPING_SEPARATOR);
        NumberFormat.getInstance(Locale.US).format(1234567, new StringBuffer(), attr);
        System.out.println("field attribute " + attr.getBeginIndex() + "-" + attr.getEndIndex() + " "
                + attr.getFieldAttribute() + " " + attr.getField());
        ParsePosition pp = new ParsePosition(3);
        pp.setErrorIndex(5);
        System.out.println("parse position " + pp + " " + pp.equals(new ParsePosition(3)) + " " + pp.hashCode());
        ParseException pe = new ParseException("bad", 7);
        System.out.println("parse exception " + pe.getMessage() + " " + pe.getErrorOffset());
        System.out.println("fields " + NumberFormat.Field.INTEGER + " " + NumberFormat.Field.PERCENT + " "
                + MessageFormat.Field.ARGUMENT + " " + Format.Field.class.getSimpleName());
    }
}
