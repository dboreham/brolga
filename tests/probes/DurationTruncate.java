// Duration.truncatedTo: which units it takes and what it says about the others, the result for
// durations of both signs, above all for negative whole days with a fraction of a second, the ends
// of the range, and whether an unchanged duration is the same object.
//
// Run: java tests/probes/DurationTruncate.java
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalUnit;
import java.util.ArrayList;
import java.util.List;

public class DurationTruncate {
    static final List<String> CALLS = new ArrayList<>();

    record Unit(Duration length, boolean estimated) implements TemporalUnit {
        public Duration getDuration() { CALLS.add("getDuration"); return length; }
        public boolean isDurationEstimated() { CALLS.add("isDurationEstimated"); return estimated; }
        public boolean isDateBased() { CALLS.add("isDateBased"); return false; }
        public boolean isTimeBased() { CALLS.add("isTimeBased"); return true; }
        public <R extends Temporal> R addTo(R t, long n) { throw new IllegalStateException("addTo"); }
        public long between(Temporal a, Temporal b) { throw new IllegalStateException("between"); }
        public String toString() { return "unit " + length + (estimated ? " estimated" : ""); }
    }

    static void show(Duration value, TemporalUnit unit) {
        CALLS.clear();
        String result;
        try {
            Duration r = value.truncatedTo(unit);
            result = r.getSeconds() + "s " + r.getNano() + "ns" + (r == value ? " same" : "");
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        System.out.println(value.getSeconds() + "s " + value.getNano() + "ns to " + unit + " -> " + result
                + (CALLS.isEmpty() ? "" : " " + CALLS));
    }

    public static void main(String[] args) {
        Duration day = Duration.ofDays(1);
        Duration[] odd = {Duration.ZERO, Duration.ofNanos(-1), Duration.ofSeconds(-1), Duration.ofHours(-1), Duration.ofDays(-1),
            Duration.ofDays(-2), Duration.ofSeconds(-7), Duration.ofNanos(1), Duration.ofNanos(3), Duration.ofNanos(27),
            Duration.ofSeconds(7), Duration.ofSeconds(1, 1), day, day.plusNanos(1), day.minusNanos(1), day.plusSeconds(1),
            Duration.ofDays(2), Duration.ofSeconds(Long.MAX_VALUE), Duration.ofSeconds(Long.MIN_VALUE),
            day.negated().minusNanos(1), day.negated().plusNanos(1)};
        Duration value = Duration.ofSeconds(90_061, 123_456_789);
        for (Duration length : odd) {
            show(value, new Unit(length, false));
            show(value.negated(), new Unit(length, false));
        }
        show(value, new Unit(Duration.ofHours(1), true));
        show(value, new Unit(Duration.ofHours(25), true));
        show(Duration.ZERO, new Unit(Duration.ofSeconds(7), false));
        show(Duration.ZERO, new Unit(Duration.ZERO, false));
        for (ChronoUnit unit : ChronoUnit.values()) {
            show(value, unit);
            show(value.negated(), unit);
        }
        Duration[] values = {Duration.ZERO, Duration.ofNanos(1), Duration.ofNanos(-1), Duration.ofSeconds(-1, 5),
            Duration.ofSeconds(-60, 1000), Duration.ofSeconds(-3600, 1), Duration.ofSeconds(-86_399, 1), Duration.ofSeconds(-86_400),
            Duration.ofSeconds(-86_400, 1), Duration.ofSeconds(-86_400, 999_999_999), Duration.ofSeconds(-86_401, 1),
            Duration.ofSeconds(-86_401), Duration.ofSeconds(-172_800, 1), Duration.ofSeconds(-172_800, 999_999_999),
            Duration.ofSeconds(86_400, 1), Duration.ofSeconds(Long.MAX_VALUE, 999_999_999), Duration.ofSeconds(Long.MIN_VALUE),
            Duration.ofSeconds(Long.MIN_VALUE, 1), Duration.ofSeconds(Long.MIN_VALUE, 999_999_999),
            Duration.ofSeconds(Long.MIN_VALUE / 86_400 * 86_400, 1)};
        TemporalUnit[] units = {ChronoUnit.NANOS, ChronoUnit.MICROS, ChronoUnit.MILLIS, ChronoUnit.SECONDS, ChronoUnit.MINUTES,
            ChronoUnit.HALF_DAYS, ChronoUnit.DAYS, new Unit(Duration.ofNanos(3), false), new Unit(Duration.ofNanos(-3), false)};
        for (Duration v : values) {
            for (TemporalUnit unit : units) {
                show(v, unit);
            }
        }
        show(Duration.ZERO, null);
    }
}
