import static java.time.temporal.ChronoField.*;

import java.time.LocalDate;
import java.time.chrono.Chronology;
import java.time.chrono.IsoChronology;
import java.time.chrono.JapaneseChronology;
import java.time.chrono.MinguoChronology;
import java.time.chrono.ThaiBuddhistChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.time.temporal.TemporalQueries;
import java.time.temporal.WeekFields;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/** The pattern letters F, g and w, and dates resolved from aligned weeks in strict and smart mode. */
public class TimeWeekDates {
    static void print(String label, Supplier<Object> value) {
        try {
            System.out.println(label + " -> " + value.get());
        } catch (RuntimeException e) {
            System.out.println(label + " threw " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static void format() {
        LocalDate[] dates = {
            LocalDate.of(2021, 1, 2), LocalDate.of(2024, 2, 29), LocalDate.of(1858, 11, 18),
            LocalDate.of(1858, 11, 1), LocalDate.of(20000, 1, 1),
        };
        String[] patterns = {
            "F", "FF", "FFF", "g", "gg", "ggg", "ggggg", "ggggggg", "g".repeat(19), "g".repeat(20), "pppg",
        };
        for (String pattern : patterns) {
            print(pattern, () -> DateTimeFormatter.ofPattern(pattern));
            for (LocalDate date : dates) {
                print(pattern + " " + date, () -> date.format(DateTimeFormatter.ofPattern(pattern)));
            }
        }
    }

    static void parse() {
        String[][] cases = {
            {"g", "59216"}, {"g", "-1"}, {"g", "+1"}, {"g", "007"}, {"gg", "7"}, {"gg", "07"},
            {"ggggg", "59216"}, {"ggggg", "-0001"}, {"ggggg", "-00001"}, {"ggggg", "+59216"},
            {"ggggg", "123456"}, {"ggggg", "+123456"}, {"gHHmm", "592161230"}, {"gggHHmm", "592161230"},
            {"gHH", "112"}, {"HHg", "1259216"}, {"yyyyg", "202159216"}, {"gMM", "5921601"},
            {"gdd", "5921601"}, {"uuuu-MM-F-e", "2021-01-1-7"}, {"uuuu-MM-F-e", "2024-02-2-2"},
            {"F", "3"}, {"FHH", "312"},
        };
        for (String[] c : cases) {
            for (boolean lenient : new boolean[] {false, true}) {
                print("parse " + c[0] + " " + c[1] + (lenient ? " lenient" : ""), () -> {
                    DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();
                    if (lenient) {
                        builder.parseLenient();
                    }
                    TemporalAccessor parsed = builder.appendPattern(c[0]).toFormatter(Locale.US).parse(c[1]);
                    return parsed + " date " + parsed.query(TemporalQueries.localDate());
                });
            }
        }
    }

    /** A week of a week-based year beside a plain year, or beside a date. */
    static void weekOfWeekBasedYear() {
        String[][] cases = {
            {"uuuu-w-e", "2024-02-1"}, {"uuuu-w-e", "2024-99-1"}, {"uuuu-w-e", "2024-0-1"},
            {"uuuu-MM-w-e", "2024-02-7-1"}, {"uuuu-MM-dd w", "2024-02-29 9"}, {"uuuu-MM-dd w", "2024-02-29 2"},
            {"uuuu-DDD-w-e", "2024-060-9-5"}, {"uuuu YYYY-ww-e", "2024 2024-02-1"},
            {"uuuu YYYY-ww-e", "2023 2024-02-1"}, {"YYYY-ww-e uuuu", "2024-02-1 2024"},
            {"uuuu-MM YYYY-ww-e", "2024-01 2024-02-1"}, {"MM YYYY-ww-e", "01 2024-02-1"},
            {"uuuu-w", "2024-02"}, {"yyyy-w-e", "2024-02-1"},
        };
        TemporalField week = WeekFields.of(Locale.US).weekOfWeekBasedYear();
        for (String[] c : cases) {
            for (ResolverStyle style : ResolverStyle.values()) {
                print("parse " + c[0] + " " + c[1] + " " + style, () -> {
                    TemporalAccessor parsed = DateTimeFormatter.ofPattern(c[0], Locale.US)
                            .withResolverStyle(style).parse(c[1]);
                    return "date " + parsed.query(TemporalQueries.localDate())
                            + " week " + (parsed.isSupported(week) ? parsed.getLong(week) : "-")
                            + " year " + (parsed.isSupported(YEAR) ? parsed.getLong(YEAR) : "-");
                });
            }
        }
    }

    static void resolve(Chronology chronology, ResolverStyle style, Object... pairs) {
        Map<TemporalField, Long> fields = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((TemporalField) pairs[i], ((Number) pairs[i + 1]).longValue());
        }
        String label = chronology + " " + style + " " + java.util.Arrays.toString(pairs);
        print(label, () -> chronology.resolveDate(fields, style) + " left " + fields);
    }

    /** Weeks that stay in the month or year, and weeks that leave it. */
    static void weeks(Chronology chronology, int year) {
        for (ResolverStyle style : new ResolverStyle[] {ResolverStyle.STRICT, ResolverStyle.SMART}) {
            for (int week : new int[] {2, 5}) {
                resolve(chronology, style,
                        YEAR, year, MONTH_OF_YEAR, 2, ALIGNED_WEEK_OF_MONTH, week, DAY_OF_WEEK, 3);
                resolve(chronology, style, YEAR, year, MONTH_OF_YEAR, 2, ALIGNED_WEEK_OF_MONTH, week,
                        ALIGNED_DAY_OF_WEEK_IN_MONTH, 7);
            }
            for (int week : new int[] {2, 53}) {
                resolve(chronology, style, YEAR, year, ALIGNED_WEEK_OF_YEAR, week, DAY_OF_WEEK, 7);
                resolve(chronology, style,
                        YEAR, year, ALIGNED_WEEK_OF_YEAR, week, ALIGNED_DAY_OF_WEEK_IN_YEAR, 7);
            }
            resolve(chronology, style, YEAR, year, ALIGNED_WEEK_OF_YEAR, 2, DAY_OF_WEEK, 8);
        }
    }

    public static void main(String[] args) {
        format();
        parse();
        weekOfWeekBasedYear();
        weeks(IsoChronology.INSTANCE, 2024);
        weeks(ThaiBuddhistChronology.INSTANCE, 2567);
        weeks(MinguoChronology.INSTANCE, 113);
        // A JVM's Japanese chronology refuses these fields in strict and smart mode.
        System.out.println(JapaneseChronology.INSTANCE);
    }
}
