import java.util.*;

/**
 * Random GregorianCalendar call sequences, one line per case, to compare a build of the library with
 * the JVM line by line. After each call the line shows which fields are set and, on a clone, the time
 * and every field, so the calendar itself keeps its pending fields. Calls that would meet one of the
 * differences tests/status/features.toml lists are left out.
 *
 * <p>Arguments: seed (default 617), cases (default 100000), then any of {@code noweek} (no
 * setWeekDate calls), {@code week} (most cases end in one) and {@code first=N} (the first case).
 */
public class CalendarWeekDateCompare {
    static final int[][] CHOICES = {
        {0, 1, 1, 1, 2, 5, -1},
        {-1, 0, 1, 1, 2, 4, 5, 1581, 1582, 1582, 1583, 1900, 1970, 2020, 2021, 2024},
        {-1, 0, 1, 2, 8, 9, 9, 11, 12},
        {-1, 0, 1, 2, 10, 39, 40, 41, 52, 53, 54, 60},
        {-1, 0, 1, 2, 3, 5, 6},
        {-1, 0, 1, 4, 5, 10, 14, 15, 28, 29, 30, 31, 32},
        {0, 1, 20, 62, 274, 277, 278, 355, 356, 365, 366, 367},
        {0, 1, 2, 3, 5, 6, 7, 8},
        {-2, -1, 0, 1, 3, 5, 6},
        {0, 1, 2},
        {0, 3, 11, 12, 13},
        {-1, 0, 5, 23, 24, 25, 48},
        {0, 30, 59, 60, -1},
        {0, 59, 60},
        {0, 999, 1000},
        {0, 3_600_000, -28_800_000, 19_800_000},
        {0, 3_600_000, 7_200_000},
    };

    static final int[] AMOUNTS = {Integer.MIN_VALUE, Integer.MAX_VALUE, -400, -53, -13, -12, -2, -1, -1, 0, 1, 1, 2, 7, 12, 13, 53, 400};

    static final int[] WEEK_YEARS = {-1, 0, 1, 2, 3, 4, 5, 1581, 1582, 1583, 1969, 1970, 2015, 2020, 2021, 2024};
    static final int[] WEEKS = {-60, -1, 0, 1, 2, 10, 39, 40, 41, 42, 51, 52, 53, 54, 60, 200};

    static final String[] ZONES = {"UTC", "America/Los_Angeles", "Pacific/Apia", "Australia/Lord_Howe", "Europe/London",
        "GMT+05:30"};

    /** Instants at the cutover, at the turn of the eras, at daylight saving changes and near now. */
    static final long[] INSTANTS = {
        0L, -12_219_292_800_000L, -12_219_292_800_001L, -62_135_769_600_000L, -62_135_769_600_001L,
        -62_104_233_600_000L, -125_876_678_400_000L, 1_583_107_200_000L, 1_583_661_600_000L, 1_604_221_200_000L,
        1_609_459_199_999L, 1_325_239_200_000L, -12_212_553_600_000L, -12_250_000_000_000L,
    };

    static int pick(Random r, int[] from) {
        return from[r.nextInt(from.length)];
    }

    static String error(Throwable e) {
        return e instanceof IllegalArgumentException ? "IAE(" + e.getMessage() + ")" : e.getClass().getSimpleName();
    }

    /** The set fields, and the time and fields a clone computes. */
    static String peek(GregorianCalendar c) {
        StringBuilder s = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(c.isSet(f) ? '1' : '0');
        }
        GregorianCalendar k = (GregorianCalendar) c.clone();
        try {
            s.append(' ').append(k.getTimeInMillis());
            for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
                s.append(f == 0 ? ' ' : ',').append(k.get(f));
            }
        } catch (RuntimeException e) {
            s.append(' ').append(error(e));
        }
        return s.toString();
    }

    static GregorianCalendar resolved(GregorianCalendar c) {
        GregorianCalendar k = (GregorianCalendar) c.clone();
        k.setLenient(true);
        k.get(Calendar.ERA);
        return k;
    }

    /** Whether a call would meet a listed difference: a roll of the week of the year in BC. */
    static boolean listed(GregorianCalendar c, String op, int field) {
        return op.equals("roll") && field == Calendar.WEEK_OF_YEAR && resolved(c).get(Calendar.ERA) == GregorianCalendar.BC;
    }

    static void call(GregorianCalendar c, Random r, StringBuilder line, boolean weekDates, int kind) {
        String text;
        String result = "";
        try {
            if (kind < 40) {
                int f = r.nextInt(17);
                int v = r.nextInt(40) == 0 ? (r.nextBoolean() ? 100_000 : -100_000) : pick(r, CHOICES[f]);
                text = "set " + f + " " + v;
                line.append(text);
                text = "";
                c.set(f, v);
            } else if (kind < 55) {
                int year = pick(r, WEEK_YEARS);
                int week = pick(r, WEEKS);
                int day = r.nextInt(12) == 0 ? (r.nextBoolean() ? 0 : 8) : 1 + r.nextInt(7);
                if (!weekDates) {
                    line.append("skip");
                    return;
                }
                line.append("weekDate ").append(year).append(' ').append(week).append(' ').append(day);
                text = "";
                c.setWeekDate(year, week, day);
            } else if (kind < 63) {
                int f = r.nextInt(17);
                line.append("get ").append(f);
                text = "";
                result = "=" + c.get(f);
            } else if (kind < 79) {
                String op = kind < 71 ? "add" : "roll";
                int f = r.nextInt(16);
                int n = pick(r, AMOUNTS);
                if (listed(c, op, f)) {
                    line.append("skip");
                    return;
                }
                line.append(op).append(' ').append(f).append(' ').append(n);
                text = "";
                if (op.equals("add")) {
                    c.add(f, n);
                } else {
                    c.roll(f, n);
                }
            } else if (kind < 85) {
                int f = r.nextInt(17);
                line.append("clear ").append(f);
                text = "";
                c.clear(f);
            } else if (kind < 87) {
                line.append("clear");
                text = "";
                c.clear();
            } else if (kind < 92) {
                boolean lenient = r.nextBoolean();
                line.append("lenient ").append(lenient);
                text = "";
                c.setLenient(lenient);
            } else if (kind < 94) {
                line.append("time");
                text = "";
                result = "=" + c.getTimeInMillis();
            } else if (kind < 96) {
                line.append("weekYear");
                text = "";
                result = "=" + c.getWeekYear();
            } else if (kind < 97) {
                if (listed(c, "weeks", 0)) {
                    line.append("skip");
                    return;
                }
                line.append("weeks");
                text = "";
                result = "=" + c.getWeeksInWeekYear();
            } else if (kind < 98) {
                long t = INSTANTS[r.nextInt(INSTANTS.length)];
                line.append("instant ").append(t);
                text = "";
                c.setTimeInMillis(t);
            } else if (kind < 99) {
                String zone = ZONES[r.nextInt(ZONES.length)];
                line.append("zone ").append(zone);
                text = "";
                c.setTimeZone(TimeZone.getTimeZone(zone));
            } else {
                int f = r.nextInt(15);
                if (listed(c, "max", f)) {
                    line.append("skip");
                    return;
                }
                line.append("max ").append(f);
                text = "";
                result = "=" + c.getActualMaximum(f);
            }
        } catch (RuntimeException e) {
            result = "!" + error(e);
        }
        line.append(result);
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 617;
        int cases = args.length > 1 ? Integer.parseInt(args[1]) : 100_000;
        boolean weekDates = true;
        boolean endInWeekDate = false;
        int first = 0;
        for (int i = 2; i < args.length; i++) {
            if (args[i].equals("noweek")) {
                weekDates = false;
            } else if (args[i].equals("week")) {
                endInWeekDate = true;
            } else if (args[i].startsWith("first=")) {
                first = Integer.parseInt(args[i].substring(6));
            }
        }
        for (int n = first; n < first + cases; n++) {
            Random r = new Random(seed * 1_000_003L + n);
            String zone = ZONES[r.nextInt(3) == 0 ? r.nextInt(ZONES.length) : 0];
            Locale locale = r.nextBoolean() ? Locale.US : Locale.FRANCE;
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), locale);
            StringBuilder line = new StringBuilder();
            line.append(n).append(' ').append(zone).append(' ').append(locale);
            int change = r.nextInt(12);
            if (change < 2) {
                c.setGregorianChange(new Date(change == 0 ? Long.MIN_VALUE : Long.MAX_VALUE));
                line.append(change == 0 ? " gregorian" : " julian");
            }
            if (r.nextInt(6) == 0) {
                int firstDay = 1 + r.nextInt(7);
                int minimal = 1 + r.nextInt(7);
                c.setFirstDayOfWeek(firstDay);
                c.setMinimalDaysInFirstWeek(minimal);
                line.append(" weeks ").append(firstDay).append('/').append(minimal);
            }
            boolean lenient = r.nextBoolean();
            c.setLenient(lenient);
            line.append(lenient ? " lenient" : " strict");
            if (r.nextInt(5) < 3) {
                c.clear();
                line.append(" cleared");
            } else {
                long t = INSTANTS[r.nextInt(INSTANTS.length)];
                c.setTimeInMillis(t);
                line.append(" at ").append(t);
            }
            for (int i = r.nextInt(8); i >= 0; i--) {
                line.append(" ; ");
                call(c, r, line, weekDates, r.nextInt(100));
                line.append(" [").append(peek(c)).append(']');
            }
            if (endInWeekDate) {
                line.append(" ; ");
                call(c, r, line, weekDates, 40 + r.nextInt(15));
                line.append(" [").append(peek(c)).append(']');
            }
            System.out.println(line);
        }
    }
}
