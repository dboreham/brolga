import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.chrono.ChronoLocalDate;
import java.time.chrono.ChronoPeriod;
import java.time.chrono.Chronology;
import java.time.chrono.IsoChronology;
import java.time.chrono.JapaneseDate;
import java.time.chrono.MinguoDate;
import java.time.chrono.ThaiBuddhistDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

// Dates: arithmetic, leap years, field ranges, ISO text both ways, exception messages, the
// chronology interfaces called through their interface types, and the English text tables.
public class TimeDates {
    static void show(String label, Supplier<Object> step) {
        try {
            System.out.println(label + ": " + step.get());
        } catch (RuntimeException e) {
            System.out.println(label + ": threw " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    /** The range of epoch seconds, and what a unit says of a null temporal. */
    static void instantRangeAndNullSupport() {
        show("instant seconds range", () -> ChronoField.INSTANT_SECONDS.range());
        for (long v : new long[] {Long.MIN_VALUE, -31557014167219201L, -31557014167219200L, 31556889864403199L, 31556889864403200L}) {
            show("instant seconds check " + v, () -> ChronoField.INSTANT_SECONDS.checkValidValue(v));
            show("instant with seconds " + v, () -> java.time.Instant.EPOCH.with(ChronoField.INSTANT_SECONDS, v));
        }
        for (java.time.temporal.TemporalUnit unit : ChronoUnit.values()) {
            nullSupport(unit);
        }
        nullSupport(IsoFields.WEEK_BASED_YEARS);
        nullSupport(IsoFields.QUARTER_YEARS);
    }

    static void nullSupport(java.time.temporal.TemporalUnit unit) {
        try {
            System.out.println(unit + " supports null: " + unit.isSupportedBy(null));
        } catch (NullPointerException e) {
            System.out.println(unit + " supports null: NullPointerException");
        }
    }

    /** A locale whose calendar key names iso8601 has the ISO chronology; the value's case and a repeat do not matter. */
    static void isoCalendarKey() {
        for (String tag : new String[] {"en-u-ca-iso8601", "en-US-u-ca-ISO8601", "und-u-ca-iso8601",
                "en-u-ca-iso8601-ca-japanese", "en-u-ca-iso8601-nu-latn", "en-u-ca-iso8601-x-foo"}) {
            Locale locale = Locale.forLanguageTag(tag);
            show(tag + " ofLocale", () -> Chronology.ofLocale(locale));
            show(tag + " localizedBy", () -> {
                DateTimeFormatter f = DateTimeFormatter.ISO_DATE.withZone(java.time.ZoneId.of("Europe/Paris"))
                        .localizedBy(locale);
                return f.getChronology() + " " + f.getZone() + " " + f.format(LocalDate.of(2024, 3, 5));
            });
            show(tag + " pattern", () -> DateTimeFormatter.ofPattern("G y-M-d").localizedBy(locale)
                    .format(LocalDate.of(2024, 3, 5)));
            show(tag + " ofLocalizedDate", () -> DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.SHORT)
                    .localizedBy(locale).format(LocalDate.of(2024, 3, 5)));
        }
        Locale built = new Locale.Builder().setLanguage("en").setUnicodeLocaleKeyword("CA", "ISO8601").build();
        show("built iso8601", () -> built + " " + Chronology.ofLocale(built));
    }

    public static void main(String[] args) {
        isoCalendarKey();
        instantRangeAndNullSupport();
        LocalDate d = LocalDate.of(2024, 2, 29);
        show("of", () -> d);
        show("plusYears", () -> d.plusYears(1));
        show("minusMonths", () -> d.minusMonths(12));
        show("plusDays", () -> d.plusDays(366));
        show("plusWeeks", () -> d.plusWeeks(-520));
        show("withDayOfYear", () -> d.withDayOfYear(1));
        show("epochDay", () -> d.toEpochDay());
        show("ofEpochDay", () -> LocalDate.ofEpochDay(-719528));
        show("EPOCH", () -> LocalDate.EPOCH + " " + LocalDate.EPOCH.toEpochDay() + " " + LocalDate.EPOCH.equals(LocalDate.ofEpochDay(0)));
        show("dayOfWeek", () -> d.getDayOfWeek());
        show("dayOfYear", () -> d.getDayOfYear());
        show("lengthOfMonth", () -> d.lengthOfMonth() + " " + d.withMonth(4).lengthOfMonth());
        show("isLeapYear", () -> d.isLeapYear() + " " + Year.isLeap(1900) + " " + Year.isLeap(2000));
        // tests/probes/DurationJdk9.java: Year.parse is lenient, so a sign may come before any
        // number of digits, up to nine.
        for (String text : new String[] {"-1", "+12345", "1", "-0", "00001", "123456789", "1234567890", "+1000000000", "+", "1a"}) {
            show("year parse " + text, () -> Year.parse(text));
        }
        show("min max", () -> LocalDate.MIN + " " + LocalDate.MAX);
        show("until", () -> d.until(LocalDate.of(2031, 1, 15)));
        show("until days", () -> d.until(LocalDate.of(2031, 1, 15), ChronoUnit.DAYS));
        show("between months", () -> ChronoUnit.MONTHS.between(d, LocalDate.of(2024, 3, 28)));
        show("adjusters", () -> d.with(TemporalAdjusters.lastDayOfYear()) + " "
                + d.with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY)) + " "
                + d.with(TemporalAdjusters.dayOfWeekInMonth(-1, DayOfWeek.FRIDAY)));
        show("adjuster far", () -> d.with(TemporalAdjusters.dayOfWeekInMonth(Integer.MAX_VALUE, DayOfWeek.MONDAY)));
        show("range", () -> d.range(ChronoField.DAY_OF_MONTH) + " " + LocalDate.of(2023, 2, 1).range(ChronoField.DAY_OF_MONTH)
                + " " + d.range(ChronoField.ALIGNED_WEEK_OF_MONTH) + " " + ChronoField.YEAR.range());
        show("quarter", () -> d.get(IsoFields.QUARTER_OF_YEAR) + " week " + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
        show("yearMonth", () -> YearMonth.of(2023, 2).atEndOfMonth());

        show("parse", () -> LocalDate.parse("+12345-06-07"));
        show("parse basic", () -> LocalDate.parse("20240229", DateTimeFormatter.BASIC_ISO_DATE));
        show("parse bad day", () -> LocalDate.parse("2023-02-29"));
        show("parse bad text", () -> LocalDate.parse("2023-2-1"));
        show("of bad", () -> LocalDate.of(2023, 13, 1));
        show("of feb 30", () -> LocalDate.of(2024, 2, 30));
        show("plus overflow", () -> LocalDate.MAX.plusDays(400));
        show("ordinal date", () -> d.format(DateTimeFormatter.ISO_ORDINAL_DATE) + " " + d.format(DateTimeFormatter.ISO_WEEK_DATE));

        Period p = Period.of(1, 14, -3);
        show("period", () -> p + " " + p.normalized() + " " + p.negated() + " " + p.toTotalMonths());
        show("period parse", () -> Period.parse("P1Y2M3W4D") + " " + Period.parse("-P2D"));
        show("period between", () -> Period.between(LocalDate.of(2020, 1, 31), d));
        show("period bad", () -> Period.parse("P1H"));
        show("period parse forms", () -> Period.parse("p9y19d") + " " + Period.parse("P+9Y-2M") + " " + Period.parse("-P1Y-2M")
                + " " + Period.parse("P3W-21D") + " " + Period.parse("P-2147483648D"));
        show("period parse overflow", () -> Period.parse("P2147483648D"));
        show("period weeks overflow", () -> Period.parse("P306783379W"));

        // Through the interface types, as code compiled against the JDK calls them.
        ChronoLocalDate cd = d;
        Chronology iso = cd.getChronology();
        show("chrono", () -> iso + " " + iso.getId() + " " + iso.getCalendarType() + " " + (iso == IsoChronology.INSTANCE));
        show("chrono of", () -> Chronology.of("ISO") + " " + Chronology.of("japanese"));
        show("chrono unknown", () -> Chronology.of("Mayan"));
        show("chrono ofLocale", () -> Chronology.ofLocale(Locale.US) + " " + Chronology.ofLocale(Locale.of("ja", "JP", "JP"))
                + " " + Chronology.ofLocale(Locale.of("th", "TH")));
        show("chronologies", () -> {
            List<String> ids = new ArrayList<>();
            for (Chronology c : Chronology.getAvailableChronologies()) {
                if (!c.getId().equals("Hijrah-umalqura")) {
                    ids.add(c.getId());
                }
            }
            ids.sort(null);
            return ids;
        });
        show("chrono names", () -> {
            StringBuilder sb = new StringBuilder();
            for (String id : new String[] {"ISO", "Japanese", "Minguo", "ThaiBuddhist"}) {
                Chronology c = Chronology.of(id);
                sb.append(c.getDisplayName(TextStyle.FULL, Locale.ROOT)).append(" / ")
                        .append(c.getDisplayName(TextStyle.SHORT, Locale.US)).append(" / ")
                        .append(c.getDisplayName(TextStyle.NARROW, Locale.UK)).append("; ");
            }
            return sb;
        });
        show("chrono compare", () -> iso.compareTo(MinguoDate.from(d).getChronology()) + " " + iso.equals(Chronology.of("ISO")));
        show("cld methods", () -> cd.isLeapYear() + " " + cd.lengthOfYear() + " " + cd.getEra() + " " + cd.toEpochDay()
                + " " + cd.isBefore(LocalDate.of(2025, 1, 1)) + " " + cd.compareTo(LocalDate.of(2024, 2, 28)));
        show("cld plus", () -> cd.plus(1, ChronoUnit.MONTHS) + " " + cd.minus(Period.ofDays(29)));
        show("cld atTime", () -> cd.atTime(java.time.LocalTime.NOON));
        show("timeLineOrder", () -> ChronoLocalDate.timeLineOrder().compare(d, MinguoDate.from(d)));
        ChronoPeriod cp = p;
        show("chrono period", () -> cp.getChronology() + " " + cp.isNegative() + " " + cp.getUnits() + " " + cp.multipliedBy(2));
        show("minguo", () -> MinguoDate.from(d) + " " + MinguoDate.from(d).plus(1, ChronoUnit.YEARS));
        show("thai", () -> ThaiBuddhistDate.from(d) + " " + ThaiBuddhistDate.from(d).lengthOfYear());
        show("japanese", () -> JapaneseDate.from(d) + " " + JapaneseDate.from(d).getEra());
        // Sampled from tests/probes/JapaneseDays.java: each era's first and last day, a day in each
        // partial year, August, December 31 and February in the current era, the earliest day,
        // and the last day OpenJDK computes by a rule. Later days show only the members that
        // still match; TimeGaps pins the refused ones. August 17 is left out, because OpenJDK's
        // year-of-era range on that day changes with the default zone.
        for (LocalDate j : new LocalDate[] {LocalDate.of(1873, 1, 1), LocalDate.of(1873, 6, 1),
                LocalDate.of(1912, 3, 1), LocalDate.of(1912, 7, 29), LocalDate.of(1912, 7, 30), LocalDate.of(1912, 10, 1),
                LocalDate.of(1926, 6, 1), LocalDate.of(1926, 12, 24), LocalDate.of(1926, 12, 25), LocalDate.of(1926, 12, 28),
                LocalDate.of(1989, 1, 3), LocalDate.of(1989, 1, 7), LocalDate.of(1989, 1, 8), LocalDate.of(1989, 6, 1),
                LocalDate.of(2019, 2, 1), LocalDate.of(2019, 4, 30), LocalDate.of(2019, 5, 1), LocalDate.of(2019, 8, 1),
                LocalDate.of(2019, 8, 16), LocalDate.of(2019, 8, 18), LocalDate.of(2019, 12, 31), LocalDate.of(2020, 6, 1),
                LocalDate.of(2023, 2, 10), LocalDate.of(2024, 2, 29), LocalDate.of(292278993, 8, 16),
                LocalDate.of(292278993, 12, 31)}) {
            JapaneseDate jd = JapaneseDate.from(j);
            show("japanese " + j, () -> jd + " length " + jd.lengthOfYear() + " yoe " + jd.range(ChronoField.YEAR_OF_ERA)
                    + " doy " + jd.range(ChronoField.DAY_OF_YEAR) + " month " + jd.range(ChronoField.MONTH_OF_YEAR)
                    + " dom " + jd.range(ChronoField.DAY_OF_MONTH) + " at " + jd.get(ChronoField.DAY_OF_YEAR)
                    + "/" + jd.get(ChronoField.YEAR_OF_ERA));
        }
        for (LocalDate j : new LocalDate[] {LocalDate.of(292278994, 1, 1), LocalDate.MAX}) {
            JapaneseDate jd = JapaneseDate.from(j);
            show("japanese " + j, () -> jd + " " + jd.getEra() + " month " + jd.range(ChronoField.MONTH_OF_YEAR)
                    + " dom " + jd.range(ChronoField.DAY_OF_MONTH) + " yoe " + jd.getLong(ChronoField.YEAR_OF_ERA)
                    + " leap " + jd.isLeapYear());
        }
        show("japanese before meiji 6", () -> JapaneseDate.from(LocalDate.of(1872, 12, 31)));
        show("japanese of before meiji 6", () -> JapaneseDate.of(java.time.chrono.JapaneseEra.MEIJI, 5, 12, 31));
        show("japanese chronology ranges", () -> java.time.chrono.JapaneseChronology.INSTANCE.range(ChronoField.YEAR_OF_ERA)
                + " " + java.time.chrono.JapaneseChronology.INSTANCE.range(ChronoField.YEAR));

        // with(DAY_OF_YEAR) sets the ISO day of year, even in a partial era-year
        // (tests/probes/JapaneseWithDayOfYear.java).
        for (LocalDate j : new LocalDate[] {LocalDate.of(1912, 7, 30), LocalDate.of(1926, 12, 26),
                LocalDate.of(1989, 1, 7), LocalDate.of(1989, 1, 8), LocalDate.of(2019, 5, 1)}) {
            for (long n : new long[] {0, 1, 7, 8, 100, 365, 366}) {
                show("japanese " + j + " with doy " + n, () -> {
                    JapaneseDate jd = JapaneseDate.from(j).with(ChronoField.DAY_OF_YEAR, n);
                    return jd + " " + jd.get(ChronoField.YEAR_OF_ERA) + " " + jd.get(ChronoField.DAY_OF_YEAR);
                });
            }
        }

        // English text tables, in the root locale and three English ones.
        for (Locale l : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK}) {
            show("text " + l, () -> DateTimeFormatter.ofPattern("GGGG GGG GGGGG MMMM MMM MMMMM LLLL LLL EEEE EEE EEEEE QQQQ QQQ q", l)
                    .format(d));
            show("ampm " + l, () -> DateTimeFormatter.ofPattern("h a", l).format(java.time.LocalTime.of(21, 5)));
            show("month names " + l, () -> Month.SEPTEMBER.getDisplayName(TextStyle.SHORT, l) + " "
                    + DayOfWeek.SUNDAY.getDisplayName(TextStyle.FULL, l) + " "
                    + Month.MAY.getDisplayName(TextStyle.NARROW_STANDALONE, l));
            show("parse text " + l, () -> LocalDate.parse("29 February 2024", DateTimeFormatter.ofPattern("d MMMM uuuu", l)));
        }
        show("parse BC", () -> LocalDate.parse("5 BC 03 01", DateTimeFormatter.ofPattern("y G MM dd", Locale.US)));
        show("numbers fr", () -> DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.FRANCE).format(d.atTime(9, 5)));

        // A quarter is three months at every size, including past 256 quarters and at the limits.
        LocalDate y2k = LocalDate.of(2000, 1, 1);
        for (long q : new long[] {3, 4, 255, 256, 257, 1023, -257, -1025, 3_999_999_999L, Long.MAX_VALUE, Long.MIN_VALUE}) {
            show("quarters +" + q, () -> y2k.plus(q, IsoFields.QUARTER_YEARS));
            show("quarters -" + q, () -> y2k.minus(q, IsoFields.QUARTER_YEARS));
        }
        show("quarters leap", () -> LocalDate.of(2000, 2, 29).atTime(12, 0).plus(257, IsoFields.QUARTER_YEARS));
        show("quarters between", () -> IsoFields.QUARTER_YEARS.between(y2k, LocalDate.of(2064, 4, 1)) + " "
                + y2k.until(LocalDate.of(1935, 12, 31), IsoFields.QUARTER_YEARS));
        for (long w : new long[] {300, 1_000_000_000L, Long.MAX_VALUE, Long.MIN_VALUE}) {
            show("week-based years +" + w, () -> y2k.plus(w, IsoFields.WEEK_BASED_YEARS));
        }

        // Each ValueRange factory checks its bounds in a fixed order, each with its own message.
        for (long[] r : new long[][] {{10, 5, 12}, {5, 5, 12}, {13, 13, 12}, {20, 13, 12}}) {
            show("range " + java.util.Arrays.toString(r), () -> java.time.temporal.ValueRange.of(r[0], r[1], r[2]));
        }
        for (long[] r : new long[][] {{1, 5, 3, 10}, {10, 10, 5, 12}, {5, 1, 6, 7}, {1, 1, 8, 7}, {1, 9, 8, 8},
                {2, 3, 1, 2}, {3, 2, 1, 0}, {10, 10, 9, 8}}) {
            show("range " + java.util.Arrays.toString(r), () -> java.time.temporal.ValueRange.of(r[0], r[1], r[2], r[3]));
        }
    }
}
