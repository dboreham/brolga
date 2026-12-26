import java.util.*;

/**
 * Random Calendar.Builder call sequences, one line each, to compare a build of the library with the
 * JVM line by line. Each line has the calls, what the builder gives, and what public calendar calls
 * give when a week date in force is preceded by every field ("all") or by none of the date fields
 * ("nodate").
 */
public class CalendarBuilderCompare {
    static final int[][] CHOICES = {
        {0, 1, 1, 1}, {1999, 2020, 2021, 2024, 1}, {0, 2, 11, 12}, {1, 10, 53, 60}, {1, 2, 5}, {1, 2, 28, 31},
        {1, 62, 200, 366}, {1, 2, 6, 7}, {1, 3, -1}, {0, 1}, {0, 3, 11}, {0, 5, 23, 25}, {0, 30}, {0, 59}, {0, 999},
        {0, 3_600_000}, {0, 3_600_000},
    };

    /** One call: a field and value, or with field -1 a week date. */
    record Call(int field, int value, int week, int day) {
        @Override
        public String toString() {
            return field < 0 ? "W" + value + "/" + week + "/" + day : field + "=" + value;
        }
    }

    static String describe(Calendar c) {
        StringBuilder s = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(c.isSet(f) ? '1' : '0');
        }
        return s + " " + c.getTimeInMillis() + " " + c.get(Calendar.ERA) + " " + c.get(Calendar.ZONE_OFFSET) + " " + c.get(Calendar.DST_OFFSET);
    }

    static String error(Exception e) {
        return e.getClass().getSimpleName() + "(" + e.getMessage() + ")";
    }

    static String model(List<Call> calls, boolean lenient, TimeZone zone, boolean noDate) {
        LinkedHashMap<Integer, Integer> fields = new LinkedHashMap<>();
        Integer weekYear = null;
        for (Call call : calls) {
            if (call.field < 0) {
                weekYear = call.value;
                fields.remove(Calendar.WEEK_OF_YEAR);
                fields.put(Calendar.WEEK_OF_YEAR, call.week);
                fields.remove(Calendar.DAY_OF_WEEK);
                fields.put(Calendar.DAY_OF_WEEK, call.day);
            } else {
                if (call.field == Calendar.YEAR) {
                    weekYear = null;
                }
                fields.remove(call.field);
                fields.put(call.field, call.value);
            }
        }
        try {
            GregorianCalendar c = new GregorianCalendar(zone, Locale.US);
            c.setLenient(lenient);
            c.clear();
            for (Map.Entry<Integer, Integer> e : fields.entrySet()) {
                int f = e.getKey();
                if (weekYear == null || !noDate || f < Calendar.YEAR || f > Calendar.DAY_OF_WEEK_IN_MONTH) {
                    c.set(f, e.getValue());
                }
            }
            if (weekYear != null) {
                c.setWeekDate(weekYear, fields.get(Calendar.WEEK_OF_YEAR), fields.get(Calendar.DAY_OF_WEEK));
            }
            c.get(Calendar.ERA);
            return describe(c);
        } catch (Exception e) {
            return error(e);
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone[] zones = {TimeZone.getTimeZone("UTC"), TimeZone.getTimeZone("America/Los_Angeles")};
        Random r = new Random(96);
        for (int n = 0; n < 60_000; n++) {
            boolean lenient = r.nextBoolean();
            TimeZone zone = zones[r.nextInt(2)];
            List<Call> calls = new ArrayList<>();
            for (int i = r.nextInt(6); i >= 0; i--) {
                if (r.nextInt(5) == 0) {
                    calls.add(new Call(-1, CHOICES[1][r.nextInt(5)], CHOICES[3][r.nextInt(4)], 1 + r.nextInt(7)));
                } else {
                    int f = r.nextInt(17);
                    calls.add(new Call(f, CHOICES[f][r.nextInt(CHOICES[f].length)], 0, 0));
                }
            }
            String built;
            try {
                Calendar.Builder b = new Calendar.Builder().setTimeZone(zone).setLocale(Locale.US).setCalendarType("gregory")
                        .setLenient(lenient);
                for (Call call : calls) {
                    if (call.field < 0) {
                        b.setWeekDate(call.value, call.week, call.day);
                    } else {
                        b.set(call.field, call.value);
                    }
                }
                built = describe(b.build());
            } catch (Exception e) {
                built = error(e);
            }
            System.out.println((lenient ? "lenient " : "strict ") + zone.getID() + " " + calls + "|" + built + "|"
                    + model(calls, lenient, zone, false) + "|" + model(calls, lenient, zone, true));
        }
    }
}
