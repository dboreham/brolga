import java.time.LocalDate;
import java.time.DayOfWeek;
import java.time.Month;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.time.temporal.WeekFields;
import java.util.Date;
import java.util.Currency;
import java.util.Locale;
import java.util.Scanner;
import java.util.TimeZone;
import java.text.DateFormat;
import java.text.DateFormatSymbols;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.function.Function;

public class ScriptDateData {
    private static final LocalDate DATE = LocalDate.of(2024, 3, 11);
    private static final ZonedDateTime ZONED = DATE.atTime(15, 4, 5).atZone(ZoneId.of("America/Los_Angeles"));

    private static void differentOrRefused(String label, Locale script, Locale base,
            Function<Locale, String> operation) {
        try {
            String value = operation.apply(script);
            String plain = operation.apply(base);
            System.out.println(label + ":" + (value.equals(plain) ? "bad" : "ok"));
        } catch (UnsupportedOperationException e) {
            System.out.println(label + ":ok");
        }
    }

    private static void pattern(String tag, String pattern, Locale script, Locale base) {
        try {
            DateTimeFormatter scripted = DateTimeFormatter.ofPattern(pattern, script);
            String text = scripted.format(ZONED);
            String plain = DateTimeFormatter.ofPattern(pattern, base).format(ZONED);
            scripted.parse(text);
            System.out.println(tag + ":" + pattern + ":" + (text.equals(plain) ? "bad" : "ok"));
        } catch (UnsupportedOperationException e) {
            System.out.println(tag + ":" + pattern + ":ok");
        }
    }

    private static void style(String tag, Locale script, Locale base) {
        for (FormatStyle style : FormatStyle.values()) {
            if (tag.equals("und-Dsrt") && (style == FormatStyle.MEDIUM || style == FormatStyle.SHORT)) {
                continue;
            }
            try {
                String text = DateTimeFormatter.ofLocalizedDate(style).withLocale(script).format(DATE);
                String plain = DateTimeFormatter.ofLocalizedDate(style).withLocale(base).format(DATE);
                System.out.println(tag + ":date:" + style + ":" + (text.equals(plain) ? "bad" : "ok"));
            } catch (UnsupportedOperationException e) {
                System.out.println(tag + ":date:" + style + ":ok");
            }
        }
    }

    private static void run(String tag, Locale base, String[] patterns) {
        Locale script = Locale.forLanguageTag(tag);
        style(tag, script, base);
        for (String pattern : patterns) {
            pattern(tag, pattern, script, base);
        }
    }

    public static void main(String[] args) {
        String[] english = {"EEEE", "cccc", "MMMM", "LLLL", "G", "GGGG", "GGGGG", "QQQQ", "zzzz", "vvvv"};
        run("en-Dsrt-US", Locale.US, english);
        run("en-Cyrl-US", Locale.US, english);
        run("en-Dsrt-GB", Locale.UK, new String[] {"EEEE", "cccc", "MMMM", "LLLL", "G", "GGGG", "GGGGG", "a", "QQQQ"});
        run("und-Dsrt", Locale.ROOT, new String[] {"EEEE", "cccc", "MMMM", "LLLL", "G", "BBBBB"});
        Locale script = Locale.forLanguageTag("en-Dsrt-US");
        try {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(script)
                    .parse("March 11, 2024", LocalDate::from);
            System.out.println("script-long-parse:bad");
        } catch (DateTimeParseException | UnsupportedOperationException e) {
            System.out.println("script-long-parse:ok");
        }
        System.out.println("short-month:" + DateTimeFormatter.ofPattern("d MMM yyyy", script).format(DATE));
        System.out.println("numeric:" + DateTimeFormatter.ofPattern("yyyy-MM-dd", script).format(DATE));
        System.out.println("iso:" + DateTimeFormatter.ISO_LOCAL_DATE.withLocale(script).format(DATE));
        System.out.println("template-Hm:" + DateTimeFormatter.ofLocalizedPattern("Hm").withLocale(script).format(ZONED));
        System.out.println("localizedBy:" + DateTimeFormatter.ofPattern("d MMM yyyy").localizedBy(script).format(DATE));
        System.out.println("weekfields:" + WeekFields.of(script).getFirstDayOfWeek());
        System.out.println("calendar:" + java.util.Calendar.getInstance(script).getCalendarType());
        differentOrRefused("time-full", script, Locale.US,
                l -> DateTimeFormatter.ofLocalizedTime(FormatStyle.FULL).withLocale(l).format(ZONED));
        differentOrRefused("time-long", script, Locale.US,
                l -> DateTimeFormatter.ofLocalizedTime(FormatStyle.LONG).withLocale(l).format(ZONED));
        differentOrRefused("datetime-medium", script, Locale.US,
                l -> DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(l).format(ZONED));
        differentOrRefused("full-month", script, Locale.US,
                l -> Month.MARCH.getDisplayName(java.time.format.TextStyle.FULL, l));
        differentOrRefused("standalone-day", script, Locale.US,
                l -> DayOfWeek.MONDAY.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, l));
        differentOrRefused("day-period", script, Locale.US,
                l -> DateTimeFormatter.ofPattern("B", l).format(ZONED));
        differentOrRefused("zone-name", script, Locale.US,
                l -> TimeZone.getTimeZone("America/Los_Angeles").getDisplayName(false, TimeZone.LONG, l));
        differentOrRefused("calendar-month", script, Locale.US, l -> {
            java.util.Calendar calendar = java.util.Calendar.getInstance(l);
            calendar.setTime(Date.from(ZONED.toInstant()));
            return calendar.getDisplayName(java.util.Calendar.MONTH, java.util.Calendar.LONG_STANDALONE, l);
        });
        differentOrRefused("legacy-symbol", script, Locale.US,
                l -> DateFormatSymbols.getInstance(l).getMonths()[2]);
        differentOrRefused("legacy-date", script, Locale.US, l -> {
            DateFormat format = DateFormat.getDateInstance(DateFormat.LONG, l);
            format.setTimeZone(TimeZone.getTimeZone("America/Los_Angeles"));
            return format.format(Date.from(ZONED.toInstant()));
        });
        differentOrRefused("legacy-pattern", script, Locale.US, l -> {
            SimpleDateFormat format = new SimpleDateFormat("EEEE MMMM d, yyyy", l);
            format.setTimeZone(TimeZone.getTimeZone("America/Los_Angeles"));
            return format.format(Date.from(ZONED.toInstant()));
        });
        differentOrRefused("template-yMd", script, Locale.US,
                l -> DateTimeFormatter.ofLocalizedPattern("yMd").withLocale(l).format(ZONED));
        try {
            DateTimeFormatter.ofPattern("B", script).parse("in the afternoon");
            System.out.println("bad-day-period-parse:bad");
        } catch (DateTimeParseException | UnsupportedOperationException e) {
            System.out.println("bad-day-period-parse:ok");
        }
        System.out.println("shared-day-period-parse:" + DateTimeFormatter.ofPattern("B", script).parse("PM"));
        System.out.println("number:" + NumberFormat.getNumberInstance(script).format(12345.5));
        Locale previous = Locale.getDefault();
        Locale.setDefault(script);
        System.out.println("scanner:" + new Scanner("12,345").nextInt());
        Locale.setDefault(previous);
        try {
            Currency.getInstance("USD").getSymbol(script);
            System.out.println("currency:working");
        } catch (UnsupportedOperationException e) {
            System.out.println("currency:bad");
        }
        try {
            String.format(script, "%tB %tA %tD", Date.from(ZONED.toInstant()),
                    Date.from(ZONED.toInstant()), Date.from(ZONED.toInstant()));
            System.out.println("formatter-t:known-gap");
        } catch (UnsupportedOperationException e) {
            System.out.println("formatter-t:known-gap");
        }
        Locale rootScript = Locale.forLanguageTag("und-Dsrt");
        DateFormat legacy = DateFormat.getDateInstance(DateFormat.LONG, rootScript);
        legacy.setTimeZone(TimeZone.getTimeZone("America/Los_Angeles"));
        System.out.println("legacy-root:" + legacy.format(Date.from(ZONED.toInstant())));
    }
}
