// Which methods of its own chronology and dates AbstractChronology.resolveDate calls for a
// proleptic month, and for a year with a month and a day of that month.
//
// The calendar is unlike ISO, so a value shows where it came from: a year has 13 months of 30
// days, and in month 7 the days 5 to 14 do not exist, so that month holds 20 days and its last
// day is 30. Every call on the chronology and on a date is written down with its arguments.
//
// Run: java tests/probes/ChronologyResolve.java
import java.time.DateTimeException;
import java.time.chrono.AbstractChronology;
import java.time.chrono.ChronoLocalDate;
import java.time.chrono.ChronoPeriod;
import java.time.chrono.Chronology;
import java.time.chrono.Era;
import java.time.chrono.IsoEra;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalAdjuster;
import java.time.temporal.TemporalAmount;
import java.time.temporal.TemporalField;
import java.time.temporal.TemporalUnit;
import java.time.temporal.ValueRange;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class ChronologyResolve {
    static final List<String> CALLS = new java.util.ArrayList<>();

    static void log(String call) {
        CALLS.add(call);
    }

    static final class Odd extends AbstractChronology {
        ValueRange prolepticRange = ValueRange.of(-10_000, 10_000);
        ValueRange monthRange = ValueRange.of(1, 13);
        ValueRange dayRange = ValueRange.of(1, 30);
        ValueRange yearRange = ValueRange.of(-1000, 3000);
        /** When set, date() throws what this makes, for every day or for every day but the first. */
        java.util.function.Supplier<RuntimeException> refusal;
        boolean refusesFirst;

        public String getId() { return "Odd"; }
        public String getCalendarType() { return null; }

        public ChronoLocalDate date(int y, int m, int d) {
            log("date(" + y + "," + m + "," + d + ")");
            if (refusal != null && (d != 1 || refusesFirst)) {
                throw refusal.get();
            }
            if (m < 1 || m > 13 || d < 1 || d > 30 || (m == 7 && d >= 5 && d <= 14)) {
                throw new DateTimeException("Odd has no " + y + "/" + m + "/" + d);
            }
            return new Day(this, y, m, d);
        }

        public ChronoLocalDate dateYearDay(int y, int d) {
            log("dateYearDay(" + y + "," + d + ")");
            return new Day(this, y, (d - 1) / 30 + 1, (d - 1) % 30 + 1);
        }

        public ChronoLocalDate dateEpochDay(long d) {
            log("dateEpochDay(" + d + ")");
            return new Day(this, (int) Math.floorDiv(d, 390), (int) Math.floorMod(d, 390) / 30 + 1, (int) Math.floorMod(d, 30) + 1);
        }

        public ChronoLocalDate dateNow() {
            log("dateNow()");
            return new Day(this, 100, 7, 30);
        }

        public ChronoLocalDate date(TemporalAccessor t) {
            log("date(temporal)");
            throw new IllegalStateException("date(temporal)");
        }

        public boolean isLeapYear(long y) { log("isLeapYear(" + y + ")"); return false; }
        public int prolepticYear(Era era, int y) { log("prolepticYear(" + era + "," + y + ")"); return y; }
        public Era eraOf(int v) { log("eraOf(" + v + ")"); return IsoEra.CE; }
        public List<Era> eras() { log("eras()"); return List.of(IsoEra.values()); }

        public ValueRange range(ChronoField field) {
            log("range(" + field + ")");
            return switch (field) {
                case PROLEPTIC_MONTH -> prolepticRange;
                case MONTH_OF_YEAR -> monthRange;
                case DAY_OF_MONTH -> dayRange;
                case YEAR -> yearRange;
                default -> field.range();
            };
        }
    }

    static final class Day implements ChronoLocalDate {
        private final Odd odd;
        private final int year;
        private final int month;
        private final int day;

        Day(Odd odd, int year, int month, int day) {
            this.odd = odd;
            this.year = year;
            this.month = month;
            this.day = day;
        }

        private long value(TemporalField field) {
            if (field == ChronoField.YEAR) {
                return year;
            }
            if (field == ChronoField.MONTH_OF_YEAR) {
                return month;
            }
            if (field == ChronoField.DAY_OF_MONTH) {
                return day;
            }
            if (field == ChronoField.PROLEPTIC_MONTH) {
                return year * 13L + month - 1;
            }
            throw new IllegalStateException("value of " + field);
        }

        public Chronology getChronology() { return odd; }
        public int lengthOfMonth() { log("lengthOfMonth() of " + this); return month == 7 ? 20 : 30; }
        public int lengthOfYear() { log("lengthOfYear() of " + this); return 380; }
        public boolean isLeapYear() { log("date.isLeapYear()"); return false; }
        public boolean isSupported(TemporalField field) { log("isSupported(" + field + ")"); return true; }
        public long getLong(TemporalField field) { log("getLong(" + field + ") of " + this); return value(field); }
        public int get(TemporalField field) { log("get(" + field + ") of " + this); return (int) value(field); }

        public ValueRange range(TemporalField field) {
            log("date.range(" + field + ") of " + this);
            return field == ChronoField.DAY_OF_MONTH ? ValueRange.of(1, 30) : odd.range((ChronoField) field);
        }

        public ChronoLocalDate with(TemporalField field, long v) {
            log("with(" + field + "," + v + ") of " + this);
            if (field == ChronoField.DAY_OF_MONTH) {
                if (v < 1 || v > 30 || (month == 7 && v >= 5 && v <= 14)) {
                    throw new DateTimeException("Odd has no day " + v);
                }
                return new Day(odd, year, month, (int) v);
            }
            if (field == ChronoField.PROLEPTIC_MONTH) {
                return new Day(odd, Math.toIntExact(Math.floorDiv(v, 13)), (int) Math.floorMod(v, 13) + 1, day);
            }
            throw new IllegalStateException("with " + field);
        }

        public ChronoLocalDate with(TemporalAdjuster adjuster) {
            log("with(adjuster) of " + this);
            return (ChronoLocalDate) adjuster.adjustInto(this);
        }

        public ChronoLocalDate plus(long amount, TemporalUnit unit) {
            log("plus(" + amount + "," + unit + ") of " + this);
            if (unit == ChronoUnit.MONTHS) {
                long months = Math.addExact(value(ChronoField.PROLEPTIC_MONTH), amount);
                return new Day(odd, Math.toIntExact(Math.floorDiv(months, 13)), (int) Math.floorMod(months, 13) + 1, day);
            }
            long days = Math.addExact(year * 390L + (month - 1) * 30L + day - 1, amount);
            return new Day(odd, Math.toIntExact(Math.floorDiv(days, 390)), (int) Math.floorMod(days, 390) / 30 + 1,
                    (int) Math.floorMod(days, 30) + 1);
        }

        public ChronoLocalDate plus(TemporalAmount amount) { log("plus(amount)"); return (ChronoLocalDate) amount.addTo(this); }
        public long until(Temporal end, TemporalUnit unit) { log("until"); return 0; }
        public ChronoPeriod until(ChronoLocalDate end) { log("until"); return null; }
        public long toEpochDay() { log("toEpochDay()"); return year * 390L + (month - 1) * 30L + day - 1; }
        public String toString() { return year + "/" + month + "/" + day; }
    }

    static final ChronoField Y = ChronoField.YEAR;
    static final ChronoField M = ChronoField.MONTH_OF_YEAR;
    static final ChronoField D = ChronoField.DAY_OF_MONTH;
    static final ChronoField PM = ChronoField.PROLEPTIC_MONTH;

    static void resolve(Odd odd, Object... pairs) {
        for (ResolverStyle style : ResolverStyle.values()) {
            Map<TemporalField, Long> values = new LinkedHashMap<>();
            for (int i = 0; i < pairs.length; i += 2) {
                values.put((TemporalField) pairs[i], ((Number) pairs[i + 1]).longValue());
            }
            System.out.println(style + " " + values);
            CALLS.clear();
            String result;
            try {
                result = "= " + odd.resolveDate(values, style);
            } catch (RuntimeException e) {
                result = "threw " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            System.out.println("    " + String.join("; ", CALLS));
            System.out.println("    " + result + ", left " + new TreeMap<>(values.entrySet().stream().collect(
                    java.util.stream.Collectors.toMap(e -> e.getKey().toString(), Map.Entry::getValue))));
        }
    }

    public static void main(String[] args) {
        Odd odd = new Odd();
        System.out.println("=== proleptic month alone");
        resolve(odd, PM, 0);
        resolve(odd, PM, 1319);
        resolve(odd, PM, -1);
        System.out.println("=== with a year or a month");
        resolve(odd, PM, 1319, Y, 101);
        resolve(odd, PM, 1319, Y, 99);
        resolve(odd, PM, 1319, M, 7);
        resolve(odd, PM, 1319, M, 2);
        resolve(odd, PM, 1319, Y, 101, M, 7);
        resolve(odd, PM, 1319, Y, 99, M, 2);
        System.out.println("=== with a day, which then resolves");
        resolve(odd, PM, 1319, D, 3);
        resolve(odd, PM, 1319, D, 31);
        System.out.println("=== months out of range");
        resolve(odd, PM, 10_001);
        resolve(odd, PM, -10_001);
        resolve(odd, PM, 100_000_000_000L);
        resolve(odd, PM, Long.MAX_VALUE);
        resolve(odd, PM, 10_001, Y, 99);
        odd.prolepticRange = ValueRange.of(Long.MIN_VALUE, Long.MAX_VALUE);
        resolve(odd, PM, 100_000);
        resolve(odd, PM, 100_000_000_000L);
        odd.prolepticRange = ValueRange.of(-10_000, 10_000);

        System.out.println("=== year, month, day");
        resolve(odd, Y, 5, M, 2, D, 1);
        resolve(odd, Y, 5, M, 2, D, 28);
        resolve(odd, Y, 5, M, 2, D, 29);
        resolve(odd, Y, 5, M, 2, D, 30);
        resolve(odd, Y, 5, M, 2, D, 31);
        resolve(odd, Y, 5, M, 2, D, 0);
        resolve(odd, Y, 5, M, 2, D, 32);
        resolve(odd, Y, 5, M, 14, D, 1);
        resolve(odd, Y, 5, M, 0, D, 1);
        resolve(odd, Y, 5, M, 14, D, 32);
        resolve(odd, Y, 3001, M, 14, D, 32);
        System.out.println("=== the month with a gap");
        for (long day : new long[] {4, 5, 14, 15, 20, 21, 28, 29, 30, 31}) {
            resolve(odd, Y, 5, M, 7, D, day);
        }
        System.out.println("=== a day range beyond every month");
        odd.dayRange = ValueRange.of(1, 40);
        resolve(odd, Y, 5, M, 2, D, 35);
        resolve(odd, Y, 5, M, 7, D, 35);
        resolve(odd, Y, 5, M, 7, D, 10);
        odd.dayRange = ValueRange.of(1, 30);
        System.out.println("=== what date() throws");
        List<java.util.function.Supplier<RuntimeException>> refusals = List.of(
                () -> new DateTimeException("refused"),
                () -> new java.time.temporal.UnsupportedTemporalTypeException("unsupported"),
                () -> new IllegalStateException("state"), () -> new ArithmeticException("sum"));
        for (java.util.function.Supplier<RuntimeException> refusal : refusals) {
            odd.refusal = refusal;
            for (boolean first : new boolean[] {false, true}) {
                odd.refusesFirst = first;
                System.out.println("--- " + refusal.get().getClass().getSimpleName() + (first ? " for day 1 too" : ""));
                resolve(odd, Y, 5, M, 2, D, 3);
                resolve(odd, Y, 5, M, 2, D, 1);
            }
        }
        odd.refusal = null;
        System.out.println("=== ends of long");
        resolve(odd, Y, 5, M, Long.MIN_VALUE, D, 1);
        resolve(odd, Y, 5, M, 1, D, Long.MIN_VALUE);
        resolve(odd, Y, 5, M, Long.MIN_VALUE, D, Long.MIN_VALUE);
        resolve(odd, Y, 5, M, 1L << 40, D, 1);
        resolve(odd, Y, 5, M, -3, D, -50);
    }
}
