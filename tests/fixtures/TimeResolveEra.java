import java.time.Clock;
import java.time.ZoneId;
import java.time.chrono.AbstractChronology;
import java.time.chrono.ChronoLocalDate;
import java.time.chrono.Chronology;
import java.time.chrono.Era;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.time.temporal.TemporalUnit;
import java.time.temporal.ValueRange;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AbstractChronology.resolveDate on the era fields, for a calendar of the program's own that reports
 * its calls: what is called and in which order, what is refused, and what stays in the map.
 */
public class TimeResolveEra {
    static void log(String s) {
        System.out.println("    " + s);
    }

    record E(int value) implements Era {
        public int getValue() {
            log("Era.getValue of " + value);
            return value;
        }

        public long getLong(TemporalField f) {
            log("Era.getLong " + f);
            return value;
        }

        public String toString() {
            return "E" + value;
        }
    }

    static List<Era> eraList = List.of(new E(5), new E(6), new E(7));
    static String eraOfFails, prolepticFails, erasFails, rangeFails;
    static int yearBias = 1000;
    static boolean wide;

    static final class C extends AbstractChronology {
        public String getId() {
            return "C";
        }

        public String getCalendarType() {
            return null;
        }

        public ChronoLocalDate date(int y, int m, int d) {
            log("date " + y + " " + m + " " + d);
            return new D(y);
        }

        public ChronoLocalDate dateYearDay(int y, int d) {
            log("dateYearDay " + y + " " + d);
            return new D(y);
        }

        public ChronoLocalDate dateEpochDay(long d) {
            log("dateEpochDay " + d);
            return new D(1);
        }

        public ChronoLocalDate date(TemporalAccessor t) {
            log("date(temporal)");
            return new D(1);
        }

        public ChronoLocalDate dateNow() {
            log("dateNow");
            return new D(6001);
        }

        public ChronoLocalDate dateNow(ZoneId z) {
            log("dateNow(zone)");
            return new D(6001);
        }

        public ChronoLocalDate dateNow(Clock c) {
            log("dateNow(clock)");
            return new D(6001);
        }

        public boolean isLeapYear(long y) {
            log("isLeapYear " + y);
            return false;
        }

        public int prolepticYear(Era era, int yoe) {
            log("prolepticYear " + era + " " + yoe);
            if (prolepticFails != null) {
                throw new IllegalStateException(prolepticFails);
            }
            return ((E) era).value * yearBias + yoe;
        }

        public Era eraOf(int v) {
            log("eraOf " + v);
            if (eraOfFails != null) {
                throw new IllegalStateException(eraOfFails);
            }
            return new E(v);
        }

        public List<Era> eras() {
            log("eras");
            if (erasFails != null) {
                throw new IllegalStateException(erasFails);
            }
            return new ArrayList<>(eraList) {
                public Era get(int i) {
                    log("eras.get " + i);
                    return super.get(i);
                }

                public int size() {
                    log("eras.size");
                    return super.size();
                }

                public boolean isEmpty() {
                    log("eras.isEmpty");
                    return super.size() == 0;
                }

                public Era getLast() {
                    log("eras.getLast");
                    return super.getLast();
                }
            };
        }

        public ValueRange range(ChronoField f) {
            log("range " + f);
            if (rangeFails != null) {
                throw new IllegalStateException(rangeFails);
            }
            if (wide) {
                return ValueRange.of(-(1L << 50), 1L << 50);
            }
            return switch (f) {
                case ERA -> ValueRange.of(5, 7);
                case YEAR_OF_ERA -> ValueRange.of(1, 999);
                case YEAR -> ValueRange.of(-9999, 9999);
                default -> f.range();
            };
        }
    }

    static final class D implements ChronoLocalDate {
        final int year;

        D(int year) {
            this.year = year;
        }

        public Chronology getChronology() {
            return new C();
        }

        public Era getEra() {
            log("D.getEra of " + year);
            return new E(Math.floorDiv(year, 1000));
        }

        public int lengthOfMonth() {
            return 30;
        }

        public long getLong(TemporalField f) {
            log("D.getLong " + f + " of " + year);
            return f == ChronoField.ERA ? year / 1000 : f == ChronoField.YEAR_OF_ERA ? year % 1000 : year;
        }

        public long until(Temporal end, TemporalUnit unit) {
            return 0;
        }

        public java.time.chrono.ChronoPeriod until(ChronoLocalDate d) {
            return null;
        }

        public String toString() {
            return "D" + year;
        }
    }

    static void run(Object... kv) {
        for (ResolverStyle style : ResolverStyle.values()) {
            Map<TemporalField, Long> map = new LinkedHashMap<>();
            for (int i = 0; i < kv.length; i += 2) {
                map.put((ChronoField) kv[i], ((Number) kv[i + 1]).longValue());
            }
            System.out.println(style + " " + map);
            try {
                ChronoLocalDate d = new C().resolveDate(map, style);
                System.out.println("  -> " + d + " left " + map);
            } catch (Throwable t) {
                System.out.println("  !! " + t.getClass().getName() + ": " + t.getMessage() + " left " + map);
            }
        }
    }

    public static void main(String[] args) {
        ChronoField ERA = ChronoField.ERA, YOE = ChronoField.YEAR_OF_ERA, Y = ChronoField.YEAR;
        ChronoField DOY = ChronoField.DAY_OF_YEAR;
        run(YOE, 3);
        run(ERA, 6);
        run(ERA, 99);
        run(ERA, 1L << 40);
        run(Y, 6003);
        run(Y, 100000);
        run(ERA, 6, YOE, 3);
        run(YOE, 3, Y, 6003);
        run(YOE, 3, Y, 7003);
        run(YOE, 3, Y, 1);
        run(ERA, 6, YOE, 3, Y, 6003);
        run(ERA, 6, YOE, 3, Y, 1);
        run(ERA, 6, Y, 6003);
        run(ERA, 99, Y, 6003);
        run(YOE, 0);
        run(YOE, 5000);
        run(YOE, 1L << 40);
        run(YOE, -(1L << 40));
        run(YOE, 5000, Y, 12000);
        run(YOE, 0, Y, 7000);
        run(ERA, 4, YOE, 3);
        run(ERA, 1L << 40, YOE, 3);
        run(ERA, 6, YOE, 0);
        run(ERA, 6, YOE, 5000);
        run(ERA, 99, YOE, 5000);
        run(ERA, 6, YOE, 1L << 40);
        run(ERA, 99, YOE, 1L << 40);
        run(YOE, 3, Y, 1L << 40);
        run(ERA, 6, YOE, 3, Y, 1L << 40);
        run(YOE, 5000, Y, 1L << 40);
        yearBias = 100000;
        System.out.println("== prolepticYear past the YEAR range");
        run(ERA, 6, YOE, 3);
        run(YOE, 3);
        run(YOE, 3, DOY, 1);
        yearBias = 1000;
        System.out.println("== with a day of year");
        run(ERA, 6, YOE, 3, DOY, 1);
        run(YOE, 3, DOY, 1);
        run(YOE, 3, Y, 6003, DOY, 1);
        System.out.println("== no eras");
        eraList = List.of();
        run(YOE, 3);
        run(YOE, 3, Y, 6003);
        run(YOE, 0);
        run(YOE, 1L << 40);
        run(ERA, 6, YOE, 3);
        run(ERA, 6);
        System.out.println("== one era");
        eraList = List.of(new E(6));
        run(YOE, 3);
        eraList = List.of(new E(5), new E(6), new E(7));
        System.out.println("== eraOf throws");
        eraOfFails = "no era";
        run(ERA, 6, YOE, 3, Y, 6003);
        run(ERA, 6);
        run(YOE, 3);
        eraOfFails = null;
        System.out.println("== prolepticYear throws");
        prolepticFails = "no year";
        run(ERA, 6, YOE, 3, Y, 6003);
        run(YOE, 3, Y, 6003);
        prolepticFails = null;
        System.out.println("== eras throws");
        erasFails = "no eras";
        run(ERA, 6, YOE, 3);
        run(YOE, 3);
        run(YOE, 3, Y, 6003);
        erasFails = null;
        System.out.println("== ranges past int");
        wide = true;
        run(ERA, 1L << 40);
        run(ERA, 1L << 40, YOE, 3);
        run(YOE, 1L << 40);
        run(YOE, 1L << 40, Y, 6003);
        run(YOE, 3, Y, 1L << 40);
        wide = false;
        System.out.println("== range throws");
        rangeFails = "no range";
        run(ERA, 6);
        run(ERA, 6, YOE, 3);
        run(YOE, 3);
    }
}
