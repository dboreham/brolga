import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Currency;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * What OpenJDK's DecimalFormat.hashCode answers to: each line says whether a change moves the hash
 * code. With the argument "numbers" it prints the codes of a few formats instead, to compare runs.
 */
public class DfHashProbe {
    static final String PATTERN = "#,##0.##";

    static DecimalFormatSymbols us() {
        return DecimalFormatSymbols.getInstance(Locale.US);
    }

    static DecimalFormat f(String p) {
        return new DecimalFormat(p, us());
    }

    static void compare(String name, DecimalFormat a, DecimalFormat b) {
        System.out.println(name + ": equals " + a.equals(b) + ", hash " + (a.hashCode() == b.hashCode() ? "same" : "moves"));
    }

    static void set(String name, String p, Consumer<DecimalFormat> change) {
        DecimalFormat b = f(p);
        change.accept(b);
        compare(name, f(p), b);
    }

    static void sym(String name, String p, Consumer<DecimalFormatSymbols> change) {
        DecimalFormatSymbols s = us();
        change.accept(s);
        compare("symbol " + name + " " + p, f(p), new DecimalFormat(p, s));
    }

    static class Named extends DecimalFormat {
        final String which;
        String text = "a";

        Named(String which) {
            super(PATTERN, us());
            this.which = which;
        }

        @Override
        public String getPositivePrefix() {
            return "prefix".equals(which) ? text : super.getPositivePrefix();
        }

        @Override
        public String getPositiveSuffix() {
            return "suffix".equals(which) ? text : super.getPositiveSuffix();
        }

        @Override
        public String getNegativePrefix() {
            return "negative".equals(which) ? text : super.getNegativePrefix();
        }

        @Override
        public int getMaximumIntegerDigits() {
            return "maxint".equals(which) ? text.charAt(0) : super.getMaximumIntegerDigits();
        }

        @Override
        public int getMaximumFractionDigits() {
            return "maxfrac".equals(which) ? text.charAt(0) : super.getMaximumFractionDigits();
        }

        @Override
        public int getMinimumFractionDigits() {
            return "minfrac".equals(which) ? text.charAt(0) : super.getMinimumFractionDigits();
        }
    }

    public static void main(String[] args) {
        if (args.length > 0) {
            for (String p : new String[] {"#", PATTERN, "¤#,##0.00", "x#;(#)", "0.##E0"}) {
                System.out.println(f(p).hashCode());
            }
            return;
        }
        System.out.println("== settings");
        set("nothing", PATTERN, y -> {});
        set("positive prefix", PATTERN, y -> y.setPositivePrefix("q"));
        set("positive suffix", PATTERN, y -> y.setPositiveSuffix("q"));
        set("negative prefix", PATTERN, y -> y.setNegativePrefix("q"));
        set("negative suffix", PATTERN, y -> y.setNegativeSuffix("q"));
        set("prefix literal same text", "x#", y -> y.setPositivePrefix("x"));
        set("multiplier", PATTERN, y -> y.setMultiplier(7));
        set("grouping size", PATTERN, y -> y.setGroupingSize(4));
        set("grouping used", PATTERN, y -> y.setGroupingUsed(false));
        set("separator shown", PATTERN, y -> y.setDecimalSeparatorAlwaysShown(true));
        set("parse big decimal", PATTERN, y -> y.setParseBigDecimal(true));
        set("parse integer only", PATTERN, y -> y.setParseIntegerOnly(true));
        set("rounding mode", PATTERN, y -> y.setRoundingMode(RoundingMode.UP));
        set("min integer", PATTERN, y -> y.setMinimumIntegerDigits(3));
        set("max integer", PATTERN, y -> y.setMaximumIntegerDigits(9));
        set("min fraction", PATTERN, y -> y.setMinimumFractionDigits(1));
        set("max fraction", PATTERN, y -> y.setMaximumFractionDigits(5));
        set("currency, sign in prefix", "¤#", y -> y.setCurrency(Currency.getInstance("XXX")));
        set("currency, sign in suffix", "# ¤", y -> y.setCurrency(Currency.getInstance("XXX")));
        set("currency, no sign", "#", y -> y.setCurrency(Currency.getInstance("XXX")));

        System.out.println("== pattern pairs");
        String[][] pairs = {
            {"0.00", "0.000"}, {"0.00", "0.0##"}, {"#%", "#"}, {"#", "#;(#)"}, {"#,##0", "#,###0"},
            {"0E0", "0E00"}, {"0E0", "0"}, {"#.", "#"}, {"x#", "y#"}, {"#x", "#y"},
        };
        for (String[] pair : pairs) {
            compare("pattern " + pair[0] + " " + pair[1], f(pair[0]), f(pair[1]));
        }
        DecimalFormat three = f("0E000");
        three.applyPattern("");
        DecimalFormat one = f("0E0");
        one.applyPattern("");
        compare("empty after three exponent digits, after one", three, one);

        System.out.println("== symbols");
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
            sym("international symbol", p, s -> s.setInternationalCurrencySymbol("EUR"));
        }
        DecimalFormatSymbols euro = us();
        euro.setInternationalCurrencySymbol("EUR");
        DecimalFormatSymbols pound = us();
        pound.setInternationalCurrencySymbol("GBP");
        compare("codes EUR GBP", new DecimalFormat("¤¤#", euro), new DecimalFormat("¤¤#", pound));
        compare("locale root", new DecimalFormat("#", DecimalFormatSymbols.getInstance(Locale.ROOT)), f("#"));

        System.out.println("== overridden getters");
        for (String which : new String[] {"prefix", "suffix", "negative", "maxint", "maxfrac", "minfrac"}) {
            Named x = new Named(which);
            int before = x.hashCode();
            x.text = "b";
            System.out.println("override " + which + ": hash " + (x.hashCode() == before ? "same" : "moves"));
        }

        System.out.println("== use");
        DecimalFormat used = f("¤#,##0.00");
        int before = used.hashCode();
        used.format(-1234.5);
        used.toPattern();
        used.getPositivePrefix();
        System.out.println("after use: " + (used.hashCode() == before ? "same" : "moves"));
        System.out.println("clone: " + (used.hashCode() == ((DecimalFormat) used.clone()).hashCode() ? "same" : "moves"));
        DecimalFormatSymbols coded = us();
        coded.setInternationalCurrencySymbol("EUR");
        new DecimalFormat("¤#", coded).hashCode();
        new DecimalFormat("¤#", DecimalFormatSymbols.getInstance(Locale.forLanguageTag("en-US-u-cu-eur"))).hashCode();
        System.out.println("codes without a symbol here: answered");
        DecimalFormatSymbols region = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("en-US-u-rg-gbzzzz"));
        compare("region override, twice", new DecimalFormat("¤¤#", region), new DecimalFormat("¤¤#", region));
    }
}
