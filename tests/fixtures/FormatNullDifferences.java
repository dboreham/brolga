import java.text.*;
import java.util.*;

// What stays different after a null in java.text (FormatNulls has what matches).
public class FormatNullDifferences {
    interface Call {
        Object run() throws Exception;
    }

    static void p(String name, Call call) {
        try {
            System.out.println(name + " = " + call.run());
        } catch (Exception e) {
            System.out.println(name + " ! " + e.getClass().getSimpleName());
        }
    }

    static SimpleDateFormat format(String pattern) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f;
    }

    static void fields(String kind, DateFormatSymbols symbols, String... patterns) {
        for (String pattern : patterns) {
            SimpleDateFormat f = format(pattern);
            Date date = new Date(5_000_000_000L);
            String english = f.format(date);
            f.setDateFormatSymbols(symbols);
            p(kind + " " + pattern + " format", () -> "[" + f.format(date) + "]");
            p(kind + " " + pattern + " readEnglish", () -> f.parse(english).getTime());
            p(kind + " " + pattern + " readOwn", () -> f.parse(f.format(date)).getTime());
        }
    }

    static DateFormatSymbols symbols(String kind) {
        DateFormatSymbols y = new DateFormatSymbols(Locale.US);
        switch (kind) {
            case "ampm" -> y.setAmPmStrings(new String[2]);
            case "eras" -> y.setEras(new String[2]);
            case "months" -> y.setMonths(new String[13]);
            case "shortMonths" -> y.setShortMonths(new String[13]);
            case "weekdays" -> y.setWeekdays(new String[8]);
            case "shortWeekdays" -> y.setShortWeekdays(new String[8]);
            case "zones" -> y.setZoneStrings(new String[][] {new String[5]});
            default -> y.setZoneStrings(new String[][] {{"UTC", null, null, null, null}});
        }
        return y;
    }

    public static void main(String[] args) {
        fields("ampm", symbols("ampm"), "a");
        fields("eras", symbols("eras"), "G", "GGGG");
        SimpleDateFormat eras = format("G MMMM");
        eras.setDateFormatSymbols(symbols("eras"));
        p("eras unreadable", () -> eras.parseObject("x"));
        fields("months", symbols("months"), "MMM", "MMMM", "LLL", "LLLL");
        fields("shortMonths", symbols("shortMonths"), "MMM", "LLL");
        fields("weekdays", symbols("weekdays"), "E", "EEEE");
        fields("shortWeekdays", symbols("shortWeekdays"), "E");
        fields("zones", symbols("zones"), "z");
        fields("zoneNames", symbols("zoneNames"), "z");

        MessageFormat choice = new MessageFormat("{0,choice,0#x}", Locale.US);
        choice.setLocale(null);
        p("choice without locale toPattern", () -> choice.toPattern());
        ChoiceFormat texts = new ChoiceFormat("0#a|1#b");
        texts.setChoices(new double[] {0, 1}, new String[] {null, "b"});
        MessageFormat holding = new MessageFormat("{0}", Locale.US);
        holding.setFormat(0, texts);
        p("choice with a null text in a message, hash", () -> holding.hashCode() == holding.clone().hashCode());
        texts.setChoices(new double[] {0}, new String[] {null});
        p("choice whose last text is null, hash", () -> texts.hashCode() == texts.clone().hashCode());

        SimpleDateFormat number = format("yyyy");
        p("setNumberFormat null", () -> {
            number.setNumberFormat(null);
            return "taken";
        });
        DecimalFormatSymbols decimal = new DecimalFormatSymbols(Locale.US);
        p("setNaN null", () -> {
            decimal.setNaN(null);
            return "taken";
        });
        p("setInfinity null", () -> {
            decimal.setInfinity(null);
            return "taken";
        });
    }
}
