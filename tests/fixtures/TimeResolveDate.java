import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.chrono.AbstractChronology;
import java.time.chrono.ChronoLocalDate;
import java.time.chrono.ChronoPeriod;
import java.time.chrono.Chronology;
import java.time.chrono.Era;
import java.time.chrono.IsoEra;
import java.time.chrono.MinguoChronology;
import java.time.chrono.ThaiBuddhistChronology;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalAdjuster;
import java.time.temporal.TemporalAmount;
import java.time.temporal.TemporalField;
import java.time.temporal.TemporalUnit;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.time.temporal.ValueRange;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Resolves the month and day fields and the proleptic month through {@code AbstractChronology},
 * for the chronologies that inherit it and for one of the program's own that reports its calls.
 */
public class TimeResolveDate {
    static final class Logged extends AbstractChronology {
        ValueRange monthRange;
        ValueRange prolepticRange;
        ValueRange dayRange;
        /** Makes the exception that {@code date} throws, for every day but the first of a month. */
        Function<String, RuntimeException> refusal;
        boolean refuseFirst;

        static void log(String call) {
            System.out.println("    " + call);
        }

        @Override
        public String getId() {
            return "Logged";
        }

        @Override
        public String getCalendarType() {
            return null;
        }

        @Override
        public ChronoLocalDate date(int year, int month, int day) {
            log("date " + year + " " + month + " " + day);
            if (refusal != null && (day != 1 || refuseFirst)) {
                throw refusal.apply("no day " + day);
            }
            return new Day(this, LocalDate.of(year, month, day));
        }

        @Override
        public ChronoLocalDate dateYearDay(int year, int day) {
            log("dateYearDay " + year + " " + day);
            return new Day(this, LocalDate.ofYearDay(year, day));
        }

        @Override
        public ChronoLocalDate dateEpochDay(long day) {
            log("dateEpochDay " + day);
            return new Day(this, LocalDate.ofEpochDay(day));
        }

        @Override
        public ChronoLocalDate date(TemporalAccessor temporal) {
            log("date of a temporal");
            return new Day(this, LocalDate.from(temporal));
        }

        @Override
        public ChronoLocalDate dateNow() {
            log("dateNow");
            return super.dateNow();
        }

        @Override
        public ChronoLocalDate dateNow(ZoneId zone) {
            log("dateNow of a zone");
            return super.dateNow(zone);
        }

        @Override
        public ChronoLocalDate dateNow(Clock clock) {
            log("dateNow of a clock");
            return super.dateNow(clock);
        }

        @Override
        public boolean isLeapYear(long year) {
            log("isLeapYear " + year);
            return year % 4 == 0;
        }

        @Override
        public int prolepticYear(Era era, int year) {
            log("prolepticYear " + era + " " + year);
            return era == IsoEra.CE ? year : 1 - year;
        }

        @Override
        public Era eraOf(int value) {
            log("eraOf " + value);
            return IsoEra.of(value);
        }

        @Override
        public List<Era> eras() {
            log("eras");
            return List.of(IsoEra.values());
        }

        @Override
        public ValueRange range(ChronoField field) {
            log("range " + field);
            if (field == ChronoField.MONTH_OF_YEAR && monthRange != null) {
                return monthRange;
            }
            if (field == ChronoField.DAY_OF_MONTH && dayRange != null) {
                return dayRange;
            }
            if (field == ChronoField.PROLEPTIC_MONTH && prolepticRange != null) {
                return prolepticRange;
            }
            return field.range();
        }
    }

    static final class Day implements ChronoLocalDate {
        private final Logged chronology;
        private final LocalDate iso;

        Day(Logged chronology, LocalDate iso) {
            this.chronology = chronology;
            this.iso = iso;
        }

        @Override
        public Chronology getChronology() {
            return chronology;
        }

        @Override
        public int lengthOfMonth() {
            Logged.log("lengthOfMonth");
            return iso.lengthOfMonth();
        }

        @Override
        public long getLong(TemporalField field) {
            Logged.log("getLong " + field);
            return iso.getLong(field);
        }

        @Override
        public int get(TemporalField field) {
            Logged.log("get " + field);
            return iso.get(field);
        }

        @Override
        public ValueRange range(TemporalField field) {
            Logged.log("date range " + field);
            return iso.range(field);
        }

        @Override
        public ChronoLocalDate with(TemporalAdjuster adjuster) {
            Logged.log("with an adjuster");
            return (ChronoLocalDate) adjuster.adjustInto(this);
        }

        @Override
        public ChronoLocalDate with(TemporalField field, long value) {
            Logged.log("with " + field + " " + value);
            return new Day(chronology, iso.with(field, value));
        }

        @Override
        public ChronoLocalDate plus(TemporalAmount amount) {
            Logged.log("plus an amount");
            return (ChronoLocalDate) amount.addTo(this);
        }

        @Override
        public ChronoLocalDate plus(long amount, TemporalUnit unit) {
            Logged.log("plus " + amount + " " + unit);
            return new Day(chronology, iso.plus(amount, unit));
        }

        @Override
        public long until(Temporal end, TemporalUnit unit) {
            return iso.until(LocalDate.from(end), unit);
        }

        @Override
        public ChronoPeriod until(ChronoLocalDate end) {
            return iso.until(end);
        }

        @Override
        public long toEpochDay() {
            return iso.toEpochDay();
        }

        @Override
        public String toString() {
            return "Day " + iso;
        }
    }

    static void resolve(Chronology chronology, ResolverStyle style, Object... pairs) {
        Map<TemporalField, Long> values = new TreeMap<>((a, b) -> a.toString().compareTo(b.toString()));
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((TemporalField) pairs[i], ((Number) pairs[i + 1]).longValue());
        }
        System.out.println(chronology + " " + style + " " + values);
        try {
            ChronoLocalDate date = chronology.resolveDate(values, style);
            System.out.println("  = " + date + " left " + values);
        } catch (RuntimeException e) {
            System.out.println("  threw " + e.getClass().getName() + ": " + e.getMessage() + " left " + values);
        }
    }

    static final ChronoField Y = ChronoField.YEAR;
    static final ChronoField M = ChronoField.MONTH_OF_YEAR;
    static final ChronoField D = ChronoField.DAY_OF_MONTH;
    static final ChronoField PM = ChronoField.PROLEPTIC_MONTH;

    static void cases(Chronology c) {
        long max = 999_999_999;
        long maxMonth = max * 12 + 11;
        long minMonth = -max * 12;
        long[][] dates = {
            {2024, 2, 29}, {2023, 2, 29}, {2023, 2, 31}, {2023, 4, 31}, {2023, 2, 32}, {2023, 2, 0},
            {2023, 13, 1}, {2023, 0, 1}, {2023, 13, 32}, {max, 12, 31}, {-max, 1, 1},
            {max + 1, 13, 32}, {-max - 1, 1, 1}, {max, 13, 1}, {max, 1, 400},
            {2023, 14, 40}, {2023, -13, -40}, {2023, 1, 1L << 40}, {2023, 1L << 40, 1},
            {2023, Long.MIN_VALUE, 5}, {2023, 5, Long.MIN_VALUE}, {2023, Long.MIN_VALUE, Long.MIN_VALUE},
            {2023, Long.MAX_VALUE, Long.MAX_VALUE}, {Long.MAX_VALUE, Long.MIN_VALUE, 1},
            // the first and last years of Minguo and of Thai Buddhist
            {999_998_088, 12, 31}, {-1_000_001_910, 1, 1}, {1_000_000_542, 12, 31}, {-999_999_456, 1, 1},
            // Lenient days past the last date. For days 32 to 59 the JVM's message names the year
            // where ours names the epoch day.
            {max, 12, 60}, {999_998_088, 12, 60}, {1_000_000_542, 12, 60},
        };
        long[] months = {
            0, 24_277, -1, -13, maxMonth, maxMonth + 1, minMonth, minMonth - 1, maxMonth + 100_000,
            1L << 40, -(1L << 40), Long.MAX_VALUE, Long.MIN_VALUE,
            // the last proleptic months of Minguo and of Thai Buddhist, and one past each
            11_999_977_067L, 11_999_977_068L, 12_000_006_515L, 12_000_006_516L,
        };
        for (ResolverStyle style : ResolverStyle.values()) {
            for (long[] d : dates) {
                resolve(c, style, Y, d[0], M, d[1], D, d[2]);
            }
            for (long month : months) {
                resolve(c, style, PM, month);
                resolve(c, style, PM, month, D, 31);
            }
            resolve(c, style, PM, 24_277, Y, 2023, M, 2, D, 31);
            resolve(c, style, PM, 24_277, Y, 2023);
            resolve(c, style, PM, 24_277, M, 2);
            resolve(c, style, PM, 24_277, Y, 2000);
            resolve(c, style, PM, 24_277, M, 7);
            resolve(c, style, PM, 24_277, Y, 2000, M, 7);
            resolve(c, style, PM, 24_277, Y, max + 1, M, 13);
            resolve(c, style, PM, Long.MAX_VALUE, Y, 2000, M, 7);
            resolve(c, style, PM, 24_277, ChronoField.EPOCH_DAY, 5);
            resolve(c, style, M, 2, D, 1);
            resolve(c, style, Y, 2023, D, 1);
        }
    }

    public static void main(String[] args) {
        cases(MinguoChronology.INSTANCE);
        cases(ThaiBuddhistChronology.INSTANCE);
        Logged own = new Logged();
        cases(own);

        own.monthRange = ValueRange.of(1, 14);
        own.prolepticRange = ValueRange.of(0, 100);
        for (ResolverStyle style : ResolverStyle.values()) {
            resolve(own, style, Y, 2023, M, 13, D, 1);
            resolve(own, style, PM, 24_277);
            resolve(own, style, PM, 50);
        }
        own.monthRange = null;
        own.prolepticRange = null;

        // A day range wider than any month lets date refuse the day; smart takes the last one.
        own.dayRange = ValueRange.of(1, 40);
        for (ResolverStyle style : ResolverStyle.values()) {
            resolve(own, style, Y, 2023, M, 2, D, 35);
            resolve(own, style, Y, 2023, M, 2, D, 41);
        }
        own.dayRange = null;

        List<Function<String, RuntimeException>> refusals = List.of(
                DateTimeException::new, UnsupportedTemporalTypeException::new,
                IllegalStateException::new, ArithmeticException::new);
        for (Function<String, RuntimeException> refusal : refusals) {
            own.refusal = refusal;
            for (boolean first : new boolean[] {false, true}) {
                own.refuseFirst = first;
                for (ResolverStyle style : ResolverStyle.values()) {
                    resolve(own, style, Y, 2023, M, 2, D, 3);
                }
            }
        }
    }
}
