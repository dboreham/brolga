import java.util.*;

/**
 * What a GregorianCalendar holds while fields are pending, against the JVM. First the constructors
 * that take fields, with hours, minutes and seconds in and out of range, then 1500 random sequences of
 * set, clear, getTimeInMillis and get from a fixed seed. Each line shows every field's stored value,
 * with + where the field counts as set.
 */
public class CalendarPendingCompare {
    static final String[] ZONES = {"UTC", "GMT+05:30", "America/Los_Angeles"};

    static final class Shown extends GregorianCalendar {
        Shown(String zone) {
            super(TimeZone.getTimeZone(zone), Locale.US);
        }

        Shown(int year, int month, int day, int hour, int minute, int second) {
            super(year, month, day, hour, minute, second);
        }

        String show() {
            StringBuilder s = new StringBuilder();
            for (int f = 0; f < FIELD_COUNT; f++) {
                s.append(internalGet(f)).append(isSet(f) ? "+ " : " ");
            }
            return s.toString();
        }
    }

    /** Values per field, in and out of range. */
    static final int[][] VALUES = {
        {0, 1},
        {1, 1582, 1970, 2001, 2020},
        {-1, 0, 3, 11, 13},
        {0, 1, 20, 53, 60},
        {0, 1, 3, 6},
        {0, 1, 17, 31, 40},
        {1, 100, 366, 400},
        {0, 1, 3, 7, 9},
        {-1, 0, 1, 2, 5},
        {0, 1},
        {0, 7, 11, 13},
        {0, 11, 15, 23, 30},
        {0, 33, 75},
        {0, 44, 99},
        {0, 555, 1500},
        {0, 3_600_000, -28_800_000},
        {0, 3_600_000},
    };

    static final int[] HOURS = {Integer.MIN_VALUE, -13, -1, 0, 1, 11, 12, 13, 23, 24, 25, 36, 49, Integer.MAX_VALUE};
    static final int[] SIXTIES = {-61, -1, 0, 30, 59, 60, 75, 3600};

    static String result(Shown c, int step, int field, int value) {
        try {
            switch (step) {
                case 0 -> c.set(field, value);
                case 1 -> c.clear(field);
                case 2 -> {
                    return "time " + c.getTimeInMillis();
                }
                default -> {
                    return "get " + c.get(field);
                }
            }
            return "";
        } catch (IllegalArgumentException e) {
            return "IllegalArgumentException " + e.getMessage();
        }
    }

    static void constructors() {
        for (int hour : HOURS) {
            Shown c = new Shown(2020, 0, 1, hour, 0, 0);
            System.out.println("hour " + hour + ": " + c.show());
            System.out.println(c.getTimeInMillis() + " " + c.show());
            System.out.println(c.get(Calendar.AM_PM) + " " + c.get(Calendar.HOUR) + " " + c.show());
        }
        for (int value : SIXTIES) {
            Shown minute = new Shown(2020, 0, 1, 23, value, 0);
            Shown second = new Shown(2020, 0, 1, 23, 0, value);
            System.out.println(value + ": " + minute.show() + "| " + second.show());
            System.out.println(minute.getTimeInMillis() + " " + second.getTimeInMillis());
        }
        for (int hour : HOURS) {
            GregorianCalendar five = new GregorianCalendar(2020, 0, 1, hour, 5);
            System.out.println(five.isSet(Calendar.HOUR) + " " + five.get(Calendar.HOUR) + " " + five.getTimeInMillis());
        }
        System.out.println(new GregorianCalendar(2020, 13, 40).getTimeInMillis());
        for (int field : new int[] {Calendar.DAY_OF_YEAR, Calendar.HOUR}) {
            Shown c = new Shown("UTC");
            c.clear();
            c.set(field, 11);
            c.getTimeInMillis();
            c.clear(field);
            System.out.println("cleared " + field + ": " + c.getTimeInMillis() + " " + c.show());
        }
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
        constructors();
        Random random = new Random(654);
        for (int i = 0; i < 1500; i++) {
            Shown c = new Shown(ZONES[random.nextInt(ZONES.length)]);
            if (random.nextInt(4) == 0) {
                c.setTimeInMillis(1_600_000_000_000L + random.nextInt(1_000_000_000));
            } else {
                c.clear();
            }
            c.setLenient(random.nextInt(5) != 0);
            System.out.println("case " + i + " " + c.getTimeZone().getID() + " " + c.isLenient());
            for (int n = 3 + random.nextInt(10); n > 0; n--) {
                int draw = random.nextInt(10);
                int step = draw < 4 ? 0 : draw < 6 ? 1 : draw < 9 ? 2 : 3;
                // The offsets are left to a few draws, so that most cases read the zone's.
                int field = random.nextInt(random.nextInt(8) == 0 ? 17 : 15);
                int value = VALUES[field][random.nextInt(VALUES[field].length)];
                String r = result(c, step, field, value);
                System.out.println(step + " " + field + " " + value + " " + r + " | " + c.show());
            }
        }
    }
}
