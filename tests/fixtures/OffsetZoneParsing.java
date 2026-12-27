import java.text.ParsePosition;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.chrono.ThaiBuddhistChronology;
import java.time.chrono.ThaiBuddhistDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Locale;
import java.util.concurrent.Callable;

/** Parsing and printing with an offset as the zone, for every type that can be asked for. */
public class OffsetZoneParsing {
    static void one(String name, Callable<Object> call) {
        try {
            System.out.println("  " + name + " " + call.call());
        } catch (Exception e) {
            System.out.println("  " + name + " " + e.getClass().getSimpleName());
        }
    }

    static void show(String label, DateTimeFormatter f, String text) {
        System.out.println("== " + label + " " + text);
        TemporalAccessor t;
        try {
            t = f.parse(text);
        } catch (RuntimeException e) {
            System.out.println("  " + e.getMessage());
            return;
        }
        // The order of two fields in the text follows a hash map's, which is open.
        String resolved = t.toString();
        if (!resolved.substring(0, resolved.indexOf('}')).contains(", ")) {
            System.out.println("  " + resolved);
        }
        for (ChronoField c : new ChronoField[] {
                ChronoField.OFFSET_SECONDS, ChronoField.INSTANT_SECONDS}) {
            System.out.println("  " + c + " " + t.isSupported(c)
                    + (t.isSupported(c) ? " " + t.getLong(c) : ""));
        }
        one("offset", () -> t.query(TemporalQueries.offset()));
        one("zoneId", () -> t.query(TemporalQueries.zoneId()));
        one("zone", () -> t.query(TemporalQueries.zone()));
        one("OffsetDateTime", () -> OffsetDateTime.from(t));
        one("OffsetDateTime.parse", () -> OffsetDateTime.parse(text, f));
        one("OffsetTime", () -> OffsetTime.from(t));
        one("OffsetTime.parse", () -> OffsetTime.parse(text, f));
        one("ZoneOffset", () -> ZoneOffset.from(t));
        one("ZoneId", () -> ZoneId.from(t));
        one("ZonedDateTime", () -> ZonedDateTime.parse(text, f));
        one("Instant", () -> Instant.from(t));
        one("LocalDateTime", () -> LocalDateTime.parse(text, f));
        one("LocalDate", () -> LocalDate.parse(text, f));
        one("LocalTime", () -> LocalTime.parse(text, f));
        one("Year", () -> Year.parse(text, f));
        one("YearMonth", () -> YearMonth.parse(text, f));
        one("MonthDay", () -> MonthDay.parse(text, f));
        one("Month", () -> Month.from(t));
        one("DayOfWeek", () -> DayOfWeek.from(t));
        one("ThaiBuddhistDate", () -> ThaiBuddhistDate.from(t));
        one("parseBest", () -> f.parseBest(text, OffsetDateTime::from, OffsetTime::from,
                LocalDate::from));
        one("toFormat", () -> f.toFormat(OffsetDateTime::from).parseObject(text));
        one("print xxx VV", () -> DateTimeFormatter.ofPattern("xxx VV").format(t));
        one("print VV", () -> DateTimeFormatter.ofPattern("VV z v", Locale.US).format(t));
    }

    static void print(String pattern, TemporalAccessor value, ZoneOffset zone) {
        DateTimeFormatter f = DateTimeFormatter.ofPattern(pattern, Locale.US);
        one(pattern + " of " + value, () -> f.format(value));
        one(pattern + " in " + zone + " of " + value, () -> f.withZone(zone).format(value));
    }

    public static void main(String[] args) {
        ZoneOffset india = ZoneOffset.ofHoursMinutes(5, 30);
        DateTimeFormatter minutes = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");
        DateTimeFormatter withId = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm VV");
        for (ZoneId zone : new ZoneId[] {india, ZoneOffset.UTC, ZoneOffset.MIN,
                ZoneId.of("UTC"), ZoneId.of("GMT+01:00"), ZoneId.of("Europe/Paris")}) {
            show("override " + zone, minutes.withZone(zone), "2020-01-02 03:04");
        }
        show("date only", DateTimeFormatter.ofPattern("uuuu-MM-dd").withZone(india), "2020-01-02");
        show("time only", DateTimeFormatter.ofPattern("HH:mm").withZone(india), "03:04");
        show("year only", DateTimeFormatter.ofPattern("uuuu").withZone(india), "2020");
        show("month day", DateTimeFormatter.ofPattern("MM-dd").withZone(india), "01-02");
        show("VV", withId, "2020-01-02 03:04 +05:30");
        show("VV Z", withId, "2020-01-02 03:04 Z");
        show("VV GMT", withId, "2020-01-02 03:04 GMT+02:00");
        show("VV time", DateTimeFormatter.ofPattern("HH:mm VV"), "03:04 -08:00");
        show("VV alone", DateTimeFormatter.ofPattern("VV"), "+05:30");
        show("z", DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm z", Locale.US),
                "2020-01-02 03:04 +05:30");
        show("v", DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm v", Locale.US),
                "2020-01-02 03:04 +05:30");
        show("both agree", DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm xxx VV"),
                "2020-01-02 03:04 +05:30 +05:30");
        show("both differ", DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm xxx VV"),
                "2020-01-02 03:04 +05:30 +01:00");
        show("offset beside override",
                DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm xxx").withZone(india),
                "2020-01-02 03:04 +01:00");
        show("instant", DateTimeFormatter.ISO_INSTANT.withZone(india), "2020-01-02T03:04:05Z");
        show("epoch", new DateTimeFormatterBuilder().appendValue(ChronoField.INSTANT_SECONDS)
                .toFormatter().withZone(india), "1000");
        show("ISO local", DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(india),
                "2020-01-02T03:04:05");
        show("ISO date", DateTimeFormatter.ISO_DATE.withZone(india), "2020-01-02");
        show("ISO time", DateTimeFormatter.ISO_TIME.withZone(india), "03:04:05");
        show("RFC 1123", DateTimeFormatter.RFC_1123_DATE_TIME.withZone(india),
                "Thu, 2 Jan 2020 03:04:05 +0100");
        show("Thai", minutes.withChronology(ThaiBuddhistChronology.INSTANCE).withZone(india),
                "2563-01-02 03:04");
        show("strict", minutes.withZone(india).withResolverStyle(ResolverStyle.STRICT),
                "2020-01-02 03:04");
        show("lenient", minutes.withZone(india).withResolverStyle(ResolverStyle.LENIENT),
                "2020-01-02 27:04");
        show("end of day", minutes.withZone(india), "2020-01-02 24:00");
        show("resolver fields", minutes.withZone(india).withResolverFields(
                ChronoField.YEAR, ChronoField.MONTH_OF_YEAR, ChronoField.DAY_OF_MONTH),
                "2020-01-02 03:04");

        System.out.println("unresolved");
        TemporalAccessor plain = minutes.withZone(india)
                .parseUnresolved("2020-01-02 03:04", new ParsePosition(0));
        one("override", () -> plain.query(TemporalQueries.offset()));
        TemporalAccessor id = DateTimeFormatter.ofPattern("VV")
                .parseUnresolved("+03:00", new ParsePosition(0));
        one("parsed", () -> id.query(TemporalQueries.offset()) + " "
                + id.isSupported(ChronoField.OFFSET_SECONDS));

        System.out.println("printing");
        LocalDateTime local = LocalDateTime.of(2020, 1, 2, 3, 4);
        for (TemporalAccessor value : new TemporalAccessor[] {
                local, local.toLocalDate(), local.toLocalTime(), local.atOffset(india),
                local.toLocalTime().atOffset(india), local.atZone(india), Instant.EPOCH, india}) {
            for (String pattern : new String[] {"VV", "z", "zzzz", "v", "O", "xxx", "X", "Z"}) {
                print(pattern, value, india);
            }
            print("xxx", value, ZoneOffset.UTC);
        }
        for (DateTimeFormatter f : new DateTimeFormatter[] {
                DateTimeFormatter.ISO_OFFSET_DATE_TIME, DateTimeFormatter.ISO_ZONED_DATE_TIME,
                DateTimeFormatter.ISO_DATE_TIME, DateTimeFormatter.ISO_INSTANT,
                DateTimeFormatter.RFC_1123_DATE_TIME}) {
            one("instant", () -> f.withZone(india).format(Instant.EPOCH));
            one("offset", () -> f.format(local.atOffset(india)));
            one("zoned", () -> f.format(local.atZone(india)));
        }
    }
}
