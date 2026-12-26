import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Currency;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Which settings, pattern parts and symbols make two DecimalFormats unequal. */
public class DecimalFormatEquals {
    static DecimalFormatSymbols us() {
        return DecimalFormatSymbols.getInstance(Locale.US);
    }

    static DecimalFormat f(String p) {
        return new DecimalFormat(p, us());
    }

    /** Equals both ways, and for equal formats whether the hash codes agree. */
    static void eq(String name, DecimalFormat a, DecimalFormat b) {
        boolean equal = a.equals(b);
        System.out.println(name + " " + equal + " " + b.equals(a)
                + (equal ? " hash " + (a.hashCode() == b.hashCode()) : ""));
    }

    static void with(String name, String p, Consumer<DecimalFormat> x, Consumer<DecimalFormat> y) {
        DecimalFormat a = f(p);
        DecimalFormat b = f(p);
        x.accept(a);
        y.accept(b);
        eq(name, a, b);
    }

    static void one(String name, String p, Consumer<DecimalFormat> y) {
        with(name, p, x -> {}, y);
    }

    static void both(String name, String p, Consumer<DecimalFormat> y) {
        with(name, p, y, y);
    }

    static void pat(String a, String b) {
        eq("pattern " + a + " vs " + b, f(a), f(b));
    }

    static void sym(String name, String p, Consumer<DecimalFormatSymbols> change) {
        DecimalFormatSymbols s = us();
        change.accept(s);
        DecimalFormat changed = new DecimalFormat(p, s);
        System.out.println("symbols " + p + " " + name + " " + f(p).equals(changed));
        eq("symbols " + p + " " + name + " twice", changed, new DecimalFormat(p, s));
    }

    /** Equal formats whose currency code this library has no symbol for. */
    static void coded(String name, DecimalFormatSymbols symbols) {
        for (String p : new String[] {"#", "¤#", "#¤", "¤¤#;(¤#)"}) {
            eq(name + " " + p, new DecimalFormat(p, symbols), new DecimalFormat(p, symbols));
        }
    }

    static class Sub extends DecimalFormat {
        Sub() {
            super("#", us());
        }
    }

    static class Renamed extends DecimalFormat {
        String shownPrefix = "a";

        Renamed() {
            super("#", us());
        }

        @Override
        public String getPositivePrefix() {
            return shownPrefix;
        }
    }

    /** What the empty pattern keeps of the settings before it: grouping and the multiplier. */
    static void emptyAfter() {
        for (String pattern : new String[] {"", "0", "#,##0", "#,#0.00", "0E000", "0%", "x0y", "#,##0E0"}) {
            DecimalFormat format = f(pattern);
            format.applyPattern("");
            kept("empty after '" + pattern + "'", format);
        }
        DecimalFormat set = f("0");
        set.setGroupingSize(5);
        set.setMultiplier(7);
        set.setNegativePrefix("N");
        set.setDecimalSeparatorAlwaysShown(true);
        set.setMaximumIntegerDigits(3);
        set.setMinimumFractionDigits(4);
        set.applyPattern("");
        kept("empty after setters", set);
        DecimalFormat off = f("#,##0");
        off.setGroupingUsed(false);
        off.applyLocalizedPattern("");
        kept("empty localized after grouping off", off);
    }

    static void kept(String label, DecimalFormat format) {
        System.out.println(label + ": " + format.isGroupingUsed() + " " + format.getGroupingSize() + " "
                + format.getMultiplier() + " " + format.format(1234567.25) + " " + format.format(-0.5)
                + " equals new " + format.equals(f("")));
    }

    public static void main(String[] args) {
        DecimalFormat plain = f("#");
        System.out.println("self " + plain.equals(plain) + " null " + plain.equals(null) + " string "
                + plain.equals("x") + " other format " + plain.equals(new java.text.ChoiceFormat("0#a")));
        eq("same subclass", new Sub(), new Sub());
        eq("subclass vs base", new Sub(), f("#"));
        eq("clone", f("x#"), (DecimalFormat) f("x#").clone());

        Renamed renamed = new Renamed();
        int before = renamed.hashCode();
        renamed.shownPrefix = "b";
        System.out.println("overridden prefix getter leaves the hash " + (renamed.hashCode() == before));
        eq("overridden prefix getter", new Renamed(), renamed);

        DecimalFormatSymbols code = us();
        code.setInternationalCurrencySymbol("EUR");
        coded("code set on symbols", code);
        coded("code from the locale",
                DecimalFormatSymbols.getInstance(Locale.forLanguageTag("en-US-u-cu-eur")));

        coded("region without the dollar",
                DecimalFormatSymbols.getInstance(Locale.forLanguageTag("en-US-u-rg-gbzzzz")));

        DecimalFormatSymbols pound = us();
        pound.setInternationalCurrencySymbol("GBP");
        DecimalFormat euros = new DecimalFormat("¤¤#", code);
        DecimalFormat pounds = new DecimalFormat("¤¤#", pound);
        eq("codes EUR and GBP", euros, pounds);
        System.out.println("codes EUR and GBP hash apart " + (euros.hashCode() != pounds.hashCode()));

        Map<DecimalFormat, String> names = new HashMap<>();
        names.put(f("#,##0.00"), "money");
        names.put(f("0.###E0"), "science");
        names.put(f("#%"), "share");
        for (String p : new String[] {"#,##0.00", "0.###E0", "#%", "0.0##"}) {
            System.out.println("lookup " + p + " " + names.get(f(p)));
        }

        String[][] patterns = {
            {"#,#0", "##,#0"}, {"x#", "y#"}, {"#x", "#y"}, {"#;a#", "#;b#"}, {"#;#a", "#;#b"}, {"#;(#)", "#;(0.00)"},
            {"#", "#;-#"}, {"x#y", "x#y;-x#y"}, {"0", "00"}, {"#.0", "#.00"}, {"#.#", "#.##"}, {"#,##0", "#,###0"},
            {"#.", "#"}, {"0.", "0"}, {"#%", "#"}, {"#%", "#‰"}, {"#0E0", "##0E0"}, {"0E0", "0E00"}, {"0.#E0", "0.#"},
            {".#", "#.0"}, {"#E0", "0E0"}, {"'E'#", "E#"}, {"'+'#", "+#"}, {"'x'#'y'", "x#y"}, {"'‰'#", "‰#"},
            {"'%'#", "%#"}, {"'.'#", "#"}, {"''#", "#"}, {"¤#", "$#"}, {"¤#", "'$'#"}, {"¤¤#", "USD#"},
            {"¤'¤'#", "¤¤#"}, {"#;-#", "#;'-'#"}, {"#¤0¤", "#¤¤"}, {"#¤0¤", "0¤¤"}, {"#¤0'¤'", "0¤¤"},
            {"#¤0x", "#0¤x"}, {"#0x0", "#00x"}, {"0E0E", "0E0'E'"}, {"0E0E", "0E0"}, {"", "#"}, {"", "#,###.###"},
        };
        for (String[] pair : patterns) {
            pat(pair[0], pair[1]);
        }

        DecimalFormat three = f("0E000");
        three.applyPattern("");
        DecimalFormat oneDigit = f("0E0");
        oneDigit.applyPattern("");
        eq("empty after three exponent digits vs after one", three, oneDigit);
        emptyAfter();
        DecimalFormat again = f("0E00");
        again.applyPattern("#");
        eq("# after an exponent", again, f("#"));
        DecimalFormat built = f("#,###");
        built.setMaximumFractionDigits(340);
        built.setMinimumIntegerDigits(0);
        eq("empty vs built by setters", f(""), built);
        DecimalFormat minus = f("");
        minus.setNegativePrefix("-");
        eq("empty vs empty with literal minus", f(""), minus);

        one("multiplier", "#", y -> y.setMultiplier(2));
        one("multiplier 0", "#", y -> y.setMultiplier(0));
        one("multiplier -1", "#", y -> y.setMultiplier(-1));
        one("multiplier back", "#", y -> { y.setMultiplier(7); y.setMultiplier(1); });
        one("grouping size", "#,##0", y -> y.setGroupingSize(4));
        with("grouping size unused", "0", x -> x.setGroupingSize(3), y -> y.setGroupingSize(4));
        one("grouping used", "#,##0", y -> y.setGroupingUsed(false));
        with("grouping used, size 0", "#", x -> x.setGroupingUsed(true), y -> y.setGroupingUsed(false));
        one("separator shown", "#", y -> y.setDecimalSeparatorAlwaysShown(true));
        one("separator shown in exponent", "0E0", y -> y.setDecimalSeparatorAlwaysShown(true));
        one("parse big decimal", "#", y -> y.setParseBigDecimal(true));
        one("parse integer only", "#", y -> y.setParseIntegerOnly(true));
        one("rounding", "#", y -> y.setRoundingMode(RoundingMode.UP));
        one("min integer", "#", y -> y.setMinimumIntegerDigits(3));
        one("max integer", "#", y -> y.setMaximumIntegerDigits(5));
        one("min fraction", "#.##", y -> y.setMinimumFractionDigits(1));
        one("max fraction", "#", y -> y.setMaximumFractionDigits(1));
        with("max integer above 309", "#", x -> x.setMaximumIntegerDigits(400), y -> y.setMaximumIntegerDigits(500));
        with("max fraction above 340", "#", x -> x.setMaximumFractionDigits(400), y -> y.setMaximumFractionDigits(500));

        one("positive prefix same text", "x#", y -> y.setPositivePrefix("x"));
        one("positive suffix same text", "#x", y -> y.setPositiveSuffix("x"));
        one("negative prefix same text", "#;x#", y -> y.setNegativePrefix("x"));
        one("negative suffix same text", "#;#x", y -> y.setNegativeSuffix("x"));
        one("empty suffix", "#", y -> y.setPositiveSuffix(""));
        one("percent literal", "#%", y -> y.setPositiveSuffix("%"));
        both("positive prefix both", "x#", y -> y.setPositivePrefix("q"));
        both("positive suffix both", "#x", y -> y.setPositiveSuffix("q"));
        both("negative prefix both", "#;x#", y -> y.setNegativePrefix("q"));
        both("negative suffix both", "#;#x", y -> y.setNegativeSuffix("q"));
        with("prefix differs", "#", x -> x.setPositivePrefix("a"), y -> y.setPositivePrefix("b"));
        with("prefix after two patterns", "#", x -> { x.applyPattern("a#;-#"); x.setPositivePrefix("q"); },
                y -> { y.applyPattern("b#;-#"); y.setPositivePrefix("q"); });
        one("pattern drops a literal", "x#;y#", y -> { y.setNegativePrefix("q"); y.applyPattern("x#;y#"); });
        one("localized pattern", "x#", y -> y.applyLocalizedPattern("x#"));
        one("own pattern", "x#,##0.0#;(x#)", y -> y.applyPattern(y.toPattern()));

        one("same currency", "¤#", y -> y.setCurrency(Currency.getInstance("USD")));
        both("currency both", "¤#", y -> y.setCurrency(Currency.getInstance("XXX")));
        with("currency there and back", "¤#", x -> {}, y -> {
            y.setCurrency(Currency.getInstance("XXX"));
            y.setCurrency(Currency.getInstance("USD"));
        });
        one("same symbols", "¤#", y -> y.setDecimalFormatSymbols(us()));
        with("literal then symbols", "#", x -> x.setPositivePrefix("a"),
                y -> { y.setPositivePrefix("a"); y.setDecimalFormatSymbols(us()); });
        with("literal then currency", "¤#",
                x -> { x.setCurrency(Currency.getInstance("XXX")); x.setPositivePrefix("a"); },
                y -> { y.setPositivePrefix("a"); y.setCurrency(Currency.getInstance("XXX")); });

        for (String p : new String[] {"#", "¤#"}) {
            sym("zero", p, s -> s.setZeroDigit('a'));
            sym("grouping", p, s -> s.setGroupingSeparator('a'));
            sym("decimal", p, s -> s.setDecimalSeparator('a'));
            sym("per mille", p, s -> s.setPerMill('a'));
            sym("percent", p, s -> s.setPercent('a'));
            sym("digit", p, s -> s.setDigit('a'));
            sym("pattern separator", p, s -> s.setPatternSeparator('a'));
            sym("infinity", p, s -> s.setInfinity("a"));
            sym("nan", p, s -> s.setNaN("a"));
            sym("minus", p, s -> s.setMinusSign('a'));
            sym("monetary decimal", p, s -> s.setMonetaryDecimalSeparator('a'));
            sym("monetary grouping", p, s -> s.setMonetaryGroupingSeparator('a'));
            sym("exponent", p, s -> s.setExponentSeparator("a"));
            sym("currency symbol", p, s -> s.setCurrencySymbol("a"));
            sym("international symbol", p, s -> s.setInternationalCurrencySymbol("XXX"));
            sym("bad international symbol", p, s -> s.setInternationalCurrencySymbol("a"));
            sym("currency", p, s -> s.setCurrency(Currency.getInstance("XXX")));
        }
        eq("root vs us", new DecimalFormat("#", DecimalFormatSymbols.getInstance(Locale.ROOT)), f("#"));
    }
}
