import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Currency;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Which settings, pattern parts and symbols make two DecimalFormats unequal. Each line prints
 * equals both ways and whether the two formats print four values alike.
 */
public class DfEqualsProbe2 {
    static DecimalFormatSymbols us() {
        return DecimalFormatSymbols.getInstance(Locale.US);
    }

    static DecimalFormat f(String p) {
        return new DecimalFormat(p, us());
    }

    static String shown(DecimalFormat x) {
        try {
            return x.format(1234567.0625) + "|" + x.format(-0.5) + "|" + x.format(0L) + "|" + x.format(-42L);
        } catch (RuntimeException e) {
            return e.toString();
        }
    }

    static void eq(String name, DecimalFormat a, DecimalFormat b) {
        System.out.println(name + " " + a.equals(b) + " " + b.equals(a) + " alike " + shown(a).equals(shown(b)));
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
        DecimalFormat a = f(p);
        DecimalFormat b = new DecimalFormat(p, s);
        eq("symbols " + name, a, b);
        DecimalFormat c = new DecimalFormat(p, s);
        eq("symbols " + name + " both", b, c);
    }

    static class Sub extends DecimalFormat {
        Sub() {
            super("#", us());
        }
    }

    public static void main(String[] args) {
        System.out.println("== classes");
        eq("same subclass", new Sub(), new Sub());
        eq("subclass vs base", new Sub(), f("#"));
        System.out.println("null " + new Sub().equals(null) + " " + f("#").equals(null));
        System.out.println("number format " + f("#").equals(new java.text.ChoiceFormat("0#a")));

        System.out.println("== pattern parts");
        pat("x#", "y#");
        pat("#x", "#y");
        pat("#;a#", "#;b#");
        pat("#;#a", "#;#b");
        pat("#;(#)", "#;(0.00)");
        pat("0", "00");
        pat("#.0", "#.00");
        pat("#.#", "#.##");
        pat("#,##0", "#,###0");
        pat("#.", "#");
        pat("0.", "0");
        pat("#%", "#");
        pat("#%", "#‰");
        pat("#0E0", "##0E0");
        pat("0E0", "0E00");
        pat("0.#", "0.0");
        pat("0.###E0", "0.###");
        pat(".#", "#.0");
        pat("#E0", "0E0");
        pat("'E'#", "E#");
        pat("'+'#", "+#");
        pat("'x'#'y'", "x#y");
        pat("'‰'#", "‰#");
        pat("'%'#", "%#");
        pat("'.'#", "#");
        pat("''#", "#");
        pat("¤'¤'#", "¤¤#");
        pat("#¤0¤", "#¤¤");
        pat("#¤0'¤'", "#¤¤");
        pat("#¤0x", "#0¤x");
        pat("#0x0", "#00x");
        pat("0E0E", "0E0'E'");
        pat("0E0E", "0E0");
        pat("", "#");
        pat("", "#,###.###");

        System.out.println("== empty pattern");
        one("empty after exponent", "#", x -> x.applyPattern(""));
        DecimalFormat stale = f("0E000");
        stale.applyPattern("");
        eq("empty after 0E000 vs empty", stale, f(""));
        DecimalFormat fresh = f("0E00");
        fresh.applyPattern("#");
        eq("# after 0E00 vs #", fresh, f("#"));
        DecimalFormat built = f("#,###");
        built.setMaximumFractionDigits(340);
        built.setMinimumIntegerDigits(0);
        eq("empty vs built by setters", f(""), built);
        DecimalFormat neg = f("");
        neg.setNegativePrefix("-");
        eq("empty vs empty with literal minus", f(""), neg);

        System.out.println("== the empty pattern after an exponent");
        for (String before : new String[] {"0E000", "0E0", "##0E00", "0.00E0"}) {
            DecimalFormat x = f(before);
            x.applyPattern("");
            System.out.println(before + " then empty: " + shown(x) + " pattern " + x.toPattern());
            eq(before + " then empty vs empty", x, f(""));
            x.applyPattern("#");
            eq(before + " then empty then # vs #", x, f("#"));
        }
        DecimalFormat three = f("0E000");
        three.applyPattern("");
        DecimalFormat one = f("0E0");
        one.applyPattern("");
        eq("empty after three exponent digits vs after one", three, one);
        System.out.println("fresh empty: " + shown(f("")) + " pattern " + f("").toPattern());
        pat("#¤0'¤'", "0¤¤");
        pat("#¤0¤", "0¤¤");

        System.out.println("== setters");
        one("minInt", "#", y -> y.setMinimumIntegerDigits(3));
        one("minFrac", "#.##", y -> y.setMinimumFractionDigits(1));
        one("maxFrac", "#", y -> y.setMaximumFractionDigits(1));
        one("maxInt same", "#", y -> y.setMaximumIntegerDigits(y.getMaximumIntegerDigits()));
        one("groupingSize 0 vs grouped off", "#,##0", y -> y.setGroupingSize(0));
        with("groupingSize 0 both, used differs", "#", x -> x.setGroupingUsed(true), y -> y.setGroupingUsed(false));
        one("multiplier 0", "#", y -> y.setMultiplier(0));
        with("multiplier 1 vs -1", "#", x -> {}, y -> y.setMultiplier(-1));
        one("multiplier back", "#", y -> { y.setMultiplier(7); y.setMultiplier(1); });
        one("sepShown in exponent", "0E0", y -> y.setDecimalSeparatorAlwaysShown(true));
        one("sepShown with fraction", "0.0", y -> y.setDecimalSeparatorAlwaysShown(true));
        one("rounding same", "#", y -> y.setRoundingMode(RoundingMode.HALF_EVEN));
        one("currency same", "#", y -> y.setCurrency(Currency.getInstance("USD")));
        one("currency same, sign pattern", "¤#", y -> y.setCurrency(Currency.getInstance("USD")));
        both("currency both", "¤#", y -> y.setCurrency(Currency.getInstance("EUR")));
        with("currency there and back", "¤#", x -> {}, y -> { y.setCurrency(Currency.getInstance("EUR")); y.setCurrency(Currency.getInstance("USD")); });
        one("symbols same", "¤#", y -> y.setDecimalFormatSymbols(us()));
        with("literal then symbols", "#", x -> x.setPositivePrefix("a"), y -> { y.setPositivePrefix("a"); y.setDecimalFormatSymbols(us()); });
        with("literal then currency", "¤#", x -> { x.setCurrency(Currency.getInstance("EUR")); x.setPositivePrefix("a"); }, y -> { y.setPositivePrefix("a"); y.setCurrency(Currency.getInstance("EUR")); });
        both("positivePrefix both", "x#", y -> y.setPositivePrefix("q"));
        both("positiveSuffix both", "#x", y -> y.setPositiveSuffix("q"));
        both("negativePrefix both", "#;x#", y -> y.setNegativePrefix("q"));
        both("negativeSuffix both", "#;#x", y -> y.setNegativeSuffix("q"));
        with("positivePrefix from two patterns", "#", x -> { x.applyPattern("a#;-#"); x.setPositivePrefix("q"); }, y -> { y.applyPattern("b#;-#"); y.setPositivePrefix("q"); });
        one("positivePrefix same text", "x#", y -> y.setPositivePrefix("x"));
        one("positiveSuffix same text", "#x", y -> y.setPositiveSuffix("x"));
        one("negativePrefix same text", "#;x#", y -> y.setNegativePrefix("x"));
        one("negativeSuffix same text", "#;#x", y -> y.setNegativeSuffix("x"));
        one("negativeSuffix after literal pattern again", "#;#x", y -> { y.setNegativeSuffix("q"); y.applyPattern("#;#x"); });
        one("applyPattern drops literal prefix", "x#;y#", y -> { y.setNegativePrefix("q"); y.applyPattern("x#;y#"); });
        one("applyLocalizedPattern", "x#", y -> y.applyLocalizedPattern("x#"));
        one("own toPattern", "x#,##0.0#;(x#)", y -> y.applyPattern(y.toPattern()));
        System.out.println("clone " + f("x#").equals(f("x#").clone()));

        System.out.println("== symbols");
        for (String p : new String[] {"#", "¤#"}) {
            System.out.println("-- " + p);
            sym("zero", p, s -> s.setZeroDigit('a'));
            sym("grouping", p, s -> s.setGroupingSeparator('a'));
            sym("decimal", p, s -> s.setDecimalSeparator('a'));
            sym("perMill", p, s -> s.setPerMill('a'));
            sym("percent", p, s -> s.setPercent('a'));
            sym("digit", p, s -> s.setDigit('a'));
            sym("patternSeparator", p, s -> s.setPatternSeparator('a'));
            sym("infinity", p, s -> s.setInfinity("a"));
            sym("nan", p, s -> s.setNaN("a"));
            sym("minus", p, s -> s.setMinusSign('a'));
            sym("monetaryDecimal", p, s -> s.setMonetaryDecimalSeparator('a'));
            sym("monetaryGrouping", p, s -> s.setMonetaryGroupingSeparator('a'));
            sym("exponent", p, s -> s.setExponentSeparator("a"));
            sym("currencySymbol", p, s -> s.setCurrencySymbol("a"));
            sym("internationalSymbol", p, s -> s.setInternationalCurrencySymbol("EUR"));
            sym("bad internationalSymbol", p, s -> s.setInternationalCurrencySymbol("a"));
            sym("currency", p, s -> s.setCurrency(Currency.getInstance("EUR")));
        }
        eq("ROOT vs US", new DecimalFormat("#", DecimalFormatSymbols.getInstance(Locale.ROOT)), f("#"));
    }
}
