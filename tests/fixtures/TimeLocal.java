import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Period;
import java.time.chrono.ChronoLocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalUnit;
import java.util.Locale;
import java.util.function.Supplier;

// Times without a zone: LocalTime, LocalDateTime and Duration, their ISO text both ways,
// patterns, resolvers and exception messages.
public class TimeLocal {
    static void show(String label, Supplier<Object> step) {
        try {
            System.out.println(label + ": " + step.get());
        } catch (RuntimeException e) {
            System.out.println(label + ": threw " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static TemporalUnit unit(String name, Duration length) {
        return new TemporalUnit() {
            public Duration getDuration() { return length; }
            public boolean isDurationEstimated() { return false; }
            public boolean isDateBased() { return false; }
            public boolean isTimeBased() { return true; }
            public <R extends Temporal> R addTo(R temporal, long amount) { throw new UnsupportedOperationException(); }
            public long between(Temporal a, Temporal b) { throw new UnsupportedOperationException(); }
            public String toString() { return name; }
        };
    }

    public static void main(String[] args) {
        LocalTime t = LocalTime.of(23, 59, 30, 123_456_789);
        show("time", () -> t + " " + LocalTime.of(7, 5) + " " + LocalTime.of(7, 5, 0, 1000) + " " + LocalTime.MIDNIGHT);
        show("time plus", () -> t.plusSeconds(45) + " " + t.minusHours(25) + " " + t.plus(1, ChronoUnit.HALF_DAYS));
        show("time trunc", () -> t.truncatedTo(ChronoUnit.MILLIS) + " " + t.truncatedTo(ChronoUnit.MINUTES));
        show("time trunc weeks", () -> t.truncatedTo(ChronoUnit.WEEKS));
        show("time trunc 7min", () -> t.truncatedTo(unit("7min", Duration.ofMinutes(7))));
        show("time fields", () -> t.toSecondOfDay() + " " + t.toNanoOfDay() + " " + t.get(ChronoField.MINUTE_OF_DAY)
                + " " + t.getLong(ChronoField.MICRO_OF_DAY));
        show("time until", () -> LocalTime.of(1, 0).until(t, ChronoUnit.MINUTES));
        show("time parse", () -> LocalTime.parse("10:15") + " " + LocalTime.parse("10:15:30.5"));
        show("time parse bad", () -> LocalTime.parse("24:00"));
        show("time of bad", () -> LocalTime.of(12, 60));

        LocalDateTime dt = LocalDateTime.of(2024, 12, 31, 23, 59, 59, 999_000_000);
        show("datetime", () -> dt + " " + dt.plusNanos(1_000_000) + " " + dt.minusYears(400).getDayOfWeek());
        show("datetime with", () -> dt.withHour(0).withDayOfMonth(1) + " " + dt.with(LocalTime.NOON));
        show("datetime until", () -> LocalDateTime.of(2000, 1, 1, 0, 0).until(dt, ChronoUnit.HOURS));
        show("datetime parse", () -> LocalDateTime.parse("2024-02-29T13:45:00.000001"));
        show("datetime parse bad", () -> LocalDateTime.parse("2024-02-29 13:45"));
        ChronoLocalDateTime<LocalDate> cdt = dt;
        show("cldt", () -> cdt.toLocalDate() + " " + cdt.getChronology() + " " + cdt.isAfter(dt.minusSeconds(1))
                + " " + cdt.compareTo(dt) + " " + cdt.toEpochSecond(java.time.ZoneOffset.ofHours(2)));
        show("cldt order", () -> ChronoLocalDateTime.timeLineOrder().compare(dt, dt.plusNanos(1)));

        Duration d = Duration.ofSeconds(-90061, 5);
        show("duration", () -> d + " " + d.abs() + " " + d.negated() + " " + Duration.ZERO + " " + Duration.ofMillis(1500));
        show("duration parts", () -> d.toDays() + " " + d.toHours() + " " + d.toMinutes() + " " + d.getSeconds()
                + " " + d.getNano() + " " + d.toMillis() + " " + d.toNanos());
        show("duration parse", () -> Duration.parse("PT1H30M") + " " + Duration.parse("-P2DT3.5S") + " " + Duration.parse("PT-0.5S"));
        show("duration parse bad", () -> Duration.parse("P1Y"));
        show("duration parse forms", () -> Duration.parse("pt9h") + " " + Duration.parse("PT1,5S") + " " + Duration.parse("-PT-6H+3M")
                + " " + Duration.parse("PT1M-0.5S") + " " + Duration.parse("P1DT0.000000001S") + " " + Duration.parse("PT9223372036854775807.999999999S"));
        show("duration parse fraction", () -> Duration.parse("PT1.1234567890S"));
        show("duration parse overflow", () -> Duration.parse("P106751991167301D"));
        show("duration parse sum", () -> Duration.parse("P1DT9223372036854775807S"));
        show("duration seconds", () -> Duration.ofMillis(-500).toSeconds() + " " + Duration.ofMillis(1500).toSeconds());
        // tests/probes/DurationMillis.java: negative fractions truncate toward zero, and the ends
        // of the long range hold.
        Duration minMillis = Duration.ofMillis(Long.MIN_VALUE);
        Duration maxMillis = Duration.ofMillis(Long.MAX_VALUE);
        for (Duration m : new Duration[] {d, Duration.ofNanos(-1), Duration.ofNanos(-1_500_000), Duration.ofSeconds(-1, 1),
                Duration.ofMillis(-1), Duration.ofSeconds(2, 999_999_999), minMillis, minMillis.minusNanos(1), minMillis.plusNanos(1),
                minMillis.minusMillis(1), maxMillis, maxMillis.plusNanos(999_999), maxMillis.plusMillis(1),
                Duration.ofSeconds(Long.MAX_VALUE), Duration.ofSeconds(Long.MIN_VALUE)}) {
            show("duration millis " + m, m::toMillis);
        }
        show("duration between", () -> Duration.between(LocalTime.of(10, 0), t));
        show("duration overflow", () -> Duration.ofSeconds(Long.MAX_VALUE).plusSeconds(1));
        show("duration divide", () -> Duration.ofHours(1).dividedBy(7) + " " + Duration.ofHours(25).multipliedBy(-3));

        // tests/probes/DurationJdk9.java: the hour, minute and second parts carry the sign of the
        // whole; the millisecond and nanosecond parts come from getNano, which is never negative.
        for (Duration p : new Duration[] {d, Duration.ofSeconds(90061, 123_456_789), Duration.ofNanos(-1), Duration.ZERO,
                Duration.ofNanos(Long.MIN_VALUE), Duration.ofSeconds(Long.MIN_VALUE), Duration.ofSeconds(Long.MAX_VALUE, 999_999_999)}) {
            show("duration part getters " + p, () -> p.toDaysPart() + " " + p.toHoursPart() + " " + p.toMinutesPart() + " " + p.toSecondsPart()
                    + " " + p.toMillisPart() + " " + p.toNanosPart() + " " + p.isPositive());
        }
        for (Duration n : new Duration[] {Duration.ofNanos(Long.MIN_VALUE), Duration.ofNanos(Long.MIN_VALUE).minusNanos(1),
                Duration.ofNanos(Long.MAX_VALUE), Duration.ofSeconds(-1, 999_999_999)}) {
            show("duration nanos " + n, n::toNanos);
        }
        for (TemporalUnit u : new TemporalUnit[] {ChronoUnit.MICROS, ChronoUnit.SECONDS, ChronoUnit.HALF_DAYS, ChronoUnit.DAYS,
                ChronoUnit.WEEKS, unit("7min", Duration.ofMinutes(7)), unit("3ns", Duration.ofNanos(3)), unit("zero", Duration.ZERO)}) {
            for (Duration v : new Duration[] {d, Duration.ofNanos(-1_500_000_001L), Duration.ofSeconds(Long.MAX_VALUE, 999_999_999),
                    Duration.ofSeconds(Long.MIN_VALUE)}) {
                show("duration truncate " + v + " " + u, () -> v.truncatedTo(u));
            }
        }
        // tests/probes/DurationTruncate.java: negative whole days with a fraction of a second are cut
        // away from zero, a unit longer than a day is told apart by its whole seconds, and a unit of
        // negative length cuts as its positive does.
        for (Duration v : new Duration[] {Duration.ofSeconds(-86_400, 1), Duration.ofSeconds(-86_400, 999_999_999),
                Duration.ofSeconds(-86_401, 1), Duration.ofSeconds(-172_800, 1), Duration.ofSeconds(-3600, 1), Duration.ofSeconds(-86_400),
                Duration.ofSeconds(Long.MIN_VALUE, 1), Duration.ofSeconds(Long.MIN_VALUE, 999_999_999)}) {
            for (TemporalUnit u : new TemporalUnit[] {ChronoUnit.NANOS, ChronoUnit.MILLIS, ChronoUnit.SECONDS, ChronoUnit.MINUTES,
                    ChronoUnit.DAYS, unit("3ns", Duration.ofNanos(3)), unit("-3ns", Duration.ofNanos(-3))}) {
                show("duration truncate " + v + " " + u, () -> v.truncatedTo(u));
            }
        }
        for (Duration length : new Duration[] {Duration.ofDays(1).plusNanos(1), Duration.ofDays(1).plusSeconds(1), Duration.ofDays(-1),
                Duration.ofDays(-2), Duration.ofSeconds(-7), Duration.ofSeconds(Long.MAX_VALUE), Duration.ofSeconds(Long.MIN_VALUE)}) {
            show("duration truncate by " + length, () -> Duration.ofSeconds(-90_061, 5).truncatedTo(unit("odd", length)));
        }
        show("duration truncate null", () -> Duration.ZERO.truncatedTo(null));
        Duration[][] divisions = {{Duration.ofMinutes(1), Duration.ofSeconds(7)}, {Duration.ofSeconds(-10), Duration.ofSeconds(3)},
                {Duration.ofSeconds(-1, 1), Duration.ofNanos(-3)}, {Duration.ofSeconds(1), Duration.ZERO}, {Duration.ZERO, Duration.ZERO},
                {Duration.ofSeconds(Long.MAX_VALUE), Duration.ofNanos(1)}, {Duration.ofNanos(Long.MIN_VALUE), Duration.ofNanos(1)},
                {Duration.ofNanos(Long.MIN_VALUE), Duration.ofNanos(-1)}};
        for (Duration[] q : divisions) {
            show("duration divided by " + q[0] + " / " + q[1], () -> q[0].dividedBy(q[1]));
        }
        show("duration divided by null", () -> Duration.ZERO.dividedBy(null));

        // An estimated unit throws even for an amount of zero, so Period.ofDays fails on its zero years.
        show("duration of months", () -> Duration.of(1, ChronoUnit.MONTHS));
        show("duration plus years", () -> Duration.ZERO.plus(1, ChronoUnit.YEARS));
        show("duration minus zero forever", () -> Duration.ZERO.minus(0, ChronoUnit.FOREVER));
        show("duration from period", () -> Duration.from(Period.ofDays(2)));

        for (Locale l : new Locale[] {Locale.ROOT, Locale.US, Locale.UK}) {
            show("pattern " + l, () -> DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS hh a K k E", l).format(dt));
        }
        show("pattern padded", () -> DateTimeFormatter.ofPattern("ppppd/M/yy").format(dt));
        show("builder", () -> new DateTimeFormatterBuilder().appendValue(ChronoField.YEAR, 4).appendLiteral('/')
                .appendValue(ChronoField.MONTH_OF_YEAR, 2).optionalStart().appendLiteral(' ').appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
                .toFormatter().format(dt));
        show("parse strict", () -> LocalDate.parse("2023-02-29", DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)));
        show("parse lenient", () -> LocalDate.parse("2023-02-31", DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.LENIENT)));
        show("parse smart", () -> LocalDate.parse("2023-02-31", DateTimeFormatter.ofPattern("uuuu-MM-dd")));

        // Lenient times sum to nanoseconds; a sum past Long.MAX_VALUE fails to parse, whichever
        // fields were present.
        DateTimeFormatter longFields = new DateTimeFormatterBuilder().appendPattern("uuuu-MM-dd ")
                .appendValue(ChronoField.HOUR_OF_DAY, 1, 19, SignStyle.NOT_NEGATIVE).optionalStart().appendLiteral(':')
                .appendValue(ChronoField.MINUTE_OF_HOUR, 1, 19, SignStyle.NOT_NEGATIVE).optionalStart().appendLiteral(':')
                .appendValue(ChronoField.SECOND_OF_MINUTE, 1, 19, SignStyle.NOT_NEGATIVE).optionalStart().appendLiteral('.')
                .appendValue(ChronoField.NANO_OF_SECOND, 1, 19, SignStyle.NOT_NEGATIVE)
                .toFormatter().withResolverStyle(ResolverStyle.LENIENT);
        for (String time : new String[] {"25", "2562047", "2562048", "25:00", "2562047:47", "2562047:48", "103079215104:00",
                "100000000:00", "2562047:47:16", "2562047:47:16.854775807", "2562047:47:16.854775808", "0:153722868:0",
                "0:0:9223372037", "1:0:0.9223372036854775807"}) {
            show("parse lenient " + time, () -> LocalDateTime.parse("2000-01-01 " + time, longFields));
        }
        show("parse unknown letter", () -> DateTimeFormatter.ofPattern("uuuu-bb"));
        show("formatter toString", () -> DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }
}
