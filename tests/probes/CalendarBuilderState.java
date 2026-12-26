import java.util.*;
import java.util.function.Consumer;

/**
 * What Calendar.Builder remembers: recency of fields, week dates among fields, the order of its
 * checks and what a refused call leaves behind. The last part compares random call sequences with a
 * model of public calendar calls: clear, each field once in the order of its last set, then
 * setWeekDate while no year was set after the week date.
 */
public class CalendarBuilderState {
    static Calendar.Builder start(boolean lenient, String zone) {
        return new Calendar.Builder().setTimeZone(TimeZone.getTimeZone(zone)).setLocale(Locale.US)
                .setCalendarType("gregory").setLenient(lenient);
    }

    static GregorianCalendar plain(boolean lenient, String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.setLenient(lenient);
        c.clear();
        return c;
    }

    static String mask(Calendar c) {
        StringBuilder s = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(c.isSet(f) ? '1' : '0');
        }
        return s.toString();
    }

    static String describe(Calendar c) {
        String set = mask(c);
        return "millis=" + c.getTimeInMillis() + " set=" + set + " era=" + c.get(Calendar.ERA) + " " + c.get(Calendar.YEAR) + "-"
                + (c.get(Calendar.MONTH) + 1) + "-" + c.get(Calendar.DAY_OF_MONTH) + " " + c.get(Calendar.HOUR_OF_DAY) + ":"
                + c.get(Calendar.MINUTE) + " zone=" + c.get(Calendar.ZONE_OFFSET) + " dst=" + c.get(Calendar.DST_OFFSET);
    }

    static String error(Exception e) {
        return e.getClass().getSimpleName() + "(" + (e instanceof NullPointerException ? "" : e.getMessage()) + ")";
    }

    static String built(Calendar.Builder b) {
        try {
            return describe(b.build());
        } catch (Exception e) {
            return error(e);
        }
    }

    static void show(String what, boolean lenient, Consumer<Calendar.Builder> steps) {
        show(what, lenient, "UTC", steps);
    }

    static void show(String what, boolean lenient, String zone, Consumer<Calendar.Builder> steps) {
        Calendar.Builder b = start(lenient, zone);
        String refused = "";
        try {
            steps.accept(b);
        } catch (Exception e) {
            refused = " [refused " + error(e) + "]";
        }
        System.out.println(what + (lenient ? "" : " strict") + ":" + refused + " " + built(b));
    }

    static void calendar(String what, boolean lenient, Consumer<GregorianCalendar> steps) {
        GregorianCalendar c = plain(lenient, "UTC");
        String result;
        try {
            steps.accept(c);
            result = describe(c);
        } catch (Exception e) {
            result = error(e);
        }
        System.out.println("plain " + what + (lenient ? "" : " strict") + ": " + result);
    }

    static void after(String what, Consumer<Calendar.Builder> steps, Consumer<Calendar> then) {
        Calendar.Builder b = start(true, "UTC");
        steps.accept(b);
        Calendar c = b.build();
        then.accept(c);
        System.out.println("after " + what + ": " + describe(c));
    }

    static void recency() {
        System.out.println("== recency");
        show("doy, dom, doy", true, b -> b.set(6, 100).set(5, 5).set(6, 101));
        show("dom, doy, same dom", true, b -> b.set(5, 5).set(6, 100).set(5, 5));
        show("doy, dom", true, b -> b.set(6, 100).set(5, 5));
        show("woy, wom, woy", true, b -> b.set(1, 2024).set(3, 20).set(7, 4).set(4, 2).set(3, 21));
        show("hod, ampm, hour, hod", true, b -> b.set(11, 1).set(9, 1).set(10, 2).set(11, 3));
        show("hod, ampm, hour", true, b -> b.set(11, 1).set(9, 1).set(10, 2));
        show("ampm, hod, hour", true, b -> b.set(9, 1).set(11, 1).set(10, 2));
        show("fields twice in one call", true, b -> b.setFields(6, 100, 5, 5, 6, 101));
        show("strict first value bad", false, b -> b.set(5, 99).set(5, 9));
        show("empty", true, b -> { });
        show("empty strict", false, b -> { });
        show("date", true, b -> b.setDate(2024, 6, 4));
        show("instant", true, b -> b.setInstant(1234567L));
        show("instant strict", false, b -> b.setInstant(-1234567L));
        show("week", true, b -> b.setWeekDate(2020, 10, 2));
        show("offset", true, b -> b.set(15, 3_600_000).set(1, 2000));
        after("doy then set month", b -> b.set(1, 2001).set(6, 100), c -> c.set(2, 5));
        after("dom, doy then set month", b -> b.set(1, 2001).set(5, 3).set(6, 100), c -> c.set(2, 5));
        after("week then set weekday", b -> b.setWeekDate(2020, 10, 2), c -> c.set(7, 6));
        after("week then set month", b -> b.setWeekDate(2020, 10, 2), c -> c.set(2, 5));
        after("week fields then set month", b -> b.set(1, 2020).set(3, 10).set(7, 2), c -> c.set(2, 5));
        after("offset then set hour", b -> b.set(15, 3_600_000).set(1, 2000), c -> c.set(11, 4));
        after("hod then set ampm", b -> b.set(11, 4), c -> c.set(9, 1));
    }

    static void weekDates() {
        System.out.println("== week dates");
        for (boolean lenient : new boolean[] {true, false}) {
            show("year before", lenient, b -> b.set(1, 2024).setWeekDate(2020, 10, 2));
            show("month before, wrong", lenient, b -> b.set(2, 6).setWeekDate(2020, 10, 2));
            show("month before, right", lenient, b -> b.set(2, 2).setWeekDate(2020, 10, 2));
            show("dom before, wrong", lenient, b -> b.set(5, 20).setWeekDate(2020, 10, 2));
            show("doy before, wrong", lenient, b -> b.set(6, 20).setWeekDate(2020, 10, 2));
            show("wom before, wrong", lenient, b -> b.set(4, 3).setWeekDate(2020, 10, 2));
            show("woy, weekday before", lenient, b -> b.set(3, 30).set(7, 6).setWeekDate(2020, 10, 2));
            show("month after, wrong", lenient, b -> b.setWeekDate(2020, 10, 2).set(2, 6));
            show("month after, right", lenient, b -> b.setWeekDate(2020, 10, 2).set(2, 2));
            show("dom after, wrong", lenient, b -> b.setWeekDate(2020, 10, 2).set(5, 20));
            show("dom after, right", lenient, b -> b.setWeekDate(2020, 10, 2).set(5, 2));
            show("doy after, right", lenient, b -> b.setWeekDate(2020, 10, 2).set(6, 62));
            show("date after and right", lenient, b -> b.setWeekDate(2020, 10, 2).set(2, 2).set(5, 2));
            show("ordinal after, wrong", lenient, b -> b.setWeekDate(2020, 10, 2).set(8, 3));
            show("time", lenient, b -> b.setWeekDate(2020, 10, 2).setTimeOfDay(5, 6, 7));
            show("time 25", lenient, b -> b.setWeekDate(2020, 10, 2).setTimeOfDay(25, 0, 0));
            show("time -1", lenient, b -> b.setWeekDate(2020, 10, 2).setTimeOfDay(-1, 0, 0));
            show("ampm, hour", lenient, b -> b.setWeekDate(2020, 10, 2).set(9, 1).set(10, 3));
            show("era 0 after", lenient, b -> b.setWeekDate(2020, 10, 2).set(0, 0));
            show("era 0 before", lenient, b -> b.set(0, 0).setWeekDate(2020, 10, 2));
            show("era 1", lenient, b -> b.set(0, 1).setWeekDate(2020, 10, 2));
            show("era 5", lenient, b -> b.set(0, 5).setWeekDate(2020, 10, 2));
            show("zone offset", lenient, b -> b.setWeekDate(2020, 10, 2).set(15, 3_600_000));
            show("dst offset", lenient, b -> b.setWeekDate(2020, 10, 2).set(16, 3_600_000));
            show("both offsets and time", lenient, b -> b.set(15, 7_200_000).set(16, 3_600_000).setTimeOfDay(5, 0, 0).setWeekDate(2020, 10, 2));
            show("la gap", lenient, "America/Los_Angeles", b -> b.setWeekDate(2024, 11, 1).setTimeOfDay(2, 30, 0));
            show("la offset", lenient, "America/Los_Angeles", b -> b.setWeekDate(2024, 20, 1).set(15, 0));
            show("weekday 0", lenient, b -> b.setWeekDate(2020, 10, 0));
            show("weekday 8 replaced", lenient, b -> b.setWeekDate(2020, 10, 8).set(7, 3));
            show("weekday 8, year after", lenient, b -> b.setWeekDate(2020, 10, 8).set(1, 2024));
            show("weekday 8 set after", lenient, b -> b.setWeekDate(2020, 10, 2).set(7, 8));
            show("week 0", lenient, b -> b.setWeekDate(2020, 0, 2));
            show("week 60", lenient, b -> b.setWeekDate(2020, 60, 2));
            show("week 60 replaced", lenient, b -> b.setWeekDate(2020, 60, 2).set(3, 10));
            show("week year 0", lenient, b -> b.setWeekDate(0, 10, 2));
            show("week year -5", lenient, b -> b.setWeekDate(-5, 10, 2));
            show("dom, year after", lenient, b -> b.setWeekDate(2020, 10, 2).set(5, 20).set(1, 2024));
            show("wom, year after", lenient, b -> b.setWeekDate(2020, 10, 2).set(4, 2).set(1, 2024));
            show("weekday, year after", lenient, b -> b.setWeekDate(2020, 10, 2).set(7, 6).set(1, 2024));
            show("month before, year after", lenient, b -> b.set(2, 6).set(5, 9).setWeekDate(2020, 10, 2).set(1, 2024));
            show("year after, week again", lenient, b -> b.setWeekDate(2020, 10, 2).set(1, 2024).setWeekDate(2021, 11, 3));
        }
        System.out.println("== week dates on a plain calendar");
        for (boolean lenient : new boolean[] {true, false}) {
            calendar("month wrong", lenient, c -> { c.set(2, 6); c.setWeekDate(2020, 10, 2); });
            calendar("dom wrong", lenient, c -> { c.set(5, 20); c.setWeekDate(2020, 10, 2); });
            calendar("wom wrong", lenient, c -> { c.set(4, 3); c.setWeekDate(2020, 10, 2); });
            calendar("era 0", lenient, c -> { c.set(0, 0); c.setWeekDate(2020, 10, 2); });
            calendar("year", lenient, c -> { c.set(1, 2024); c.setWeekDate(2020, 10, 2); });
            calendar("zone offset", lenient, c -> { c.set(15, 3_600_000); c.setWeekDate(2020, 10, 2); });
            calendar("hour 25", lenient, c -> { c.set(11, 25); c.setWeekDate(2020, 10, 2); });
        }
    }

    static void checks() {
        System.out.println("== checks");
        show("instant, field -1", true, b -> b.setInstant(5).set(-1, 1));
        show("instant, field 17", true, b -> b.setInstant(5).set(17, 1));
        show("instant, set", true, b -> b.setInstant(5).set(1, 1));
        show("field 17", true, b -> b.set(17, 1));
        show("fields odd", true, b -> b.setFields(1));
        show("fields odd and bad", true, b -> b.setFields(99, 1, 1));
        show("instant, fields odd", true, b -> b.setInstant(5).setFields(1));
        show("instant, fields bad", true, b -> b.setInstant(5).setFields(99, 1));
        show("instant, fields none", true, b -> b.setInstant(5).setFields());
        show("instant, fields null", true, b -> b.setInstant(5).setFields((int[]) null));
        show("instant, week", true, b -> b.setInstant(5).setWeekDate(2020, 1, 2));
        show("instant, date", true, b -> b.setInstant(5).setDate(2020, 1, 2));
        show("instant, time", true, b -> b.setInstant(5).setTimeOfDay(5, 1, 2));
        show("field, instant", true, b -> b.set(1, 2000).setInstant(5));
        show("week, instant", true, b -> b.setWeekDate(2020, 1, 2).setInstant(5));
        show("field, instant null", true, b -> b.set(1, 2000).setInstant((Date) null));
        keep("fields none then instant", b -> b.setFields(), b -> b.setInstant(5));
        keep("bad set then instant", b -> b.set(99, 1), b -> b.setInstant(5));
        keep("bad fields then instant", b -> b.setFields(99, 1), b -> b.setInstant(5));
        keep("half bad fields", b -> b.setFields(1, 2000, 99, 1, 2, 5), b -> { });
        keep("half bad fields then instant", b -> b.setFields(1, 2000, 99, 1), b -> b.setInstant(5));
        keep("odd fields", b -> b.setFields(1, 2000, 2), b -> { });
        keep("odd fields then instant", b -> b.setFields(1, 2000, 2), b -> b.setInstant(5));
        keep("instant survives refusals", b -> b.setInstant(7).set(1, 2000), b -> b.setWeekDate(2000, 1, 1));
        keep("fields survive instant", b -> b.setDate(2000, 1, 1).setInstant(7), b -> b.set(11, 3));
        int[] pairs = {1, 2000};
        Calendar.Builder b = start(true, "UTC").setFields(pairs);
        pairs[1] = 1999;
        System.out.println("array changed after the call: " + built(b));
        b = start(false, "UTC").setDate(2001, 1, 30);
        System.out.println("built twice: " + built(b));
        System.out.println("built twice: " + built(b));
        System.out.println("then lenient: " + built(b.setLenient(true)));
        System.out.println("then another day: " + built(b.set(5, 3).setLenient(false)));
        b = start(true, "UTC").setWeekDate(2020, 10, 2);
        System.out.println("week built: " + built(b));
        System.out.println("week then year: " + built(b.set(1, 2021)));
        System.out.println("week again: " + built(b.setWeekDate(2022, 3, 4)));
        b = start(true, "UTC").setInstant(1);
        System.out.println("instant built: " + built(b));
        System.out.println("instant changed: " + built(b.setInstant(2)));
        b = start(true, "UTC");
        for (int i = 0; i < 1_000_000; i++) {
            b.set(i % 17 == 15 || i % 17 == 16 ? 14 : i % 17, i % 17 == 0 ? 1 : i % 3 + 1);
        }
        System.out.println("a million sets: " + built(b));
    }

    static void keep(String what, Consumer<Calendar.Builder> first, Consumer<Calendar.Builder> second) {
        Calendar.Builder b = start(true, "UTC");
        String refused = "";
        for (Consumer<Calendar.Builder> step : List.of(first, second)) {
            try {
                step.accept(b);
                refused += " [ok]";
            } catch (Exception e) {
                refused += " [refused " + error(e) + "]";
            }
        }
        System.out.println(what + ":" + refused + " " + built(b));
    }

    static final int[][] CHOICES = {
        {0, 1, 1, 1}, {1999, 2020, 2021, 2024, 1}, {0, 2, 11, 12}, {1, 10, 53, 60}, {1, 2, 5}, {1, 2, 28, 31},
        {1, 62, 200, 366}, {1, 2, 6, 7}, {1, 3, -1}, {0, 1}, {0, 3, 11}, {0, 5, 23, 25}, {0, 30}, {0, 59}, {0, 999},
        {0, 3_600_000}, {0, 3_600_000},
    };

    /** One call: a field and value, or with field -1 a week date. */
    record Call(int field, int value, int week, int day) {
    }

    /**
     * Variant 0 keeps the week date's week and day of week out of the plain fields, variant 1 also
     * keeps out a year set before the week date, variant 2 sets all of them first.
     */
    static String model(List<Call> calls, boolean lenient, String zone, int variant) {
        LinkedHashMap<Integer, Integer> fields = new LinkedHashMap<>();
        Integer weekYear = null;
        for (Call call : calls) {
            if (call.field < 0) {
                weekYear = call.value;
                if (variant == 1) {
                    fields.remove(Calendar.YEAR);
                }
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
            GregorianCalendar c = plain(lenient, zone);
            for (Map.Entry<Integer, Integer> e : fields.entrySet()) {
                int f = e.getKey();
                if (weekYear == null || variant == 2 || f != Calendar.WEEK_OF_YEAR && f != Calendar.DAY_OF_WEEK) {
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

    static void random() {
        System.out.println("== random calls against the model");
        for (int variant = 0; variant < 3; variant++) {
            random(variant);
        }
    }

    static void random(int variant) {
        Random r = new Random(96);
        String[] zones = {"UTC", "America/Los_Angeles"};
        int[] differ = new int[4];
        int[] total = new int[4];
        int noYearOne = 0;
        for (int n = 0; n < 300_000; n++) {
            boolean lenient = r.nextBoolean();
            String zone = zones[r.nextInt(2)];
            List<Call> calls = new ArrayList<>();
            boolean week = false;
            for (int i = r.nextInt(6); i >= 0; i--) {
                if (r.nextInt(5) == 0) {
                    week = true;
                    calls.add(new Call(-1, CHOICES[1][r.nextInt(5)], CHOICES[3][r.nextInt(4)], 1 + r.nextInt(7)));
                } else {
                    int f = r.nextInt(17);
                    calls.add(new Call(f, CHOICES[f][r.nextInt(CHOICES[f].length)], 0, 0));
                }
            }
            Calendar.Builder b = start(lenient, zone);
            for (Call call : calls) {
                if (call.field < 0) {
                    b.setWeekDate(call.value, call.week, call.day);
                } else {
                    b.set(call.field, call.value);
                }
            }
            String actual = built(b);
            String expected = model(calls, lenient, zone, variant);
            int kind = (week ? 2 : 0) + (lenient ? 0 : 1);
            total[kind]++;
            boolean yearOne = calls.stream().anyMatch(call -> call.value == 1 && (call.field == Calendar.YEAR || call.field < 0));
            if (!actual.equals(expected) && !yearOne) {
                noYearOne++;
            }
            if (!actual.equals(expected)) {
                if (differ[kind]++ < 3) {
                    System.out.println("differ lenient=" + lenient + " " + zone + " " + calls + "\n  builder " + actual + "\n  model   " + expected);
                }
            }
        }
        System.out.println("variant " + variant + " differences " + Arrays.toString(differ) + " of " + Arrays.toString(total)
                + " (plain lenient, plain strict, week lenient, week strict), " + noYearOne + " without a year or week year 1");
    }

    static void instantAndWeek() {
        System.out.println("== an instant, then a week date");
        keep("week replaces instant", b -> b.setInstant(3_600_005).setWeekDate(2020, 10, 2), b -> { });
        keep("then set", b -> b.setInstant(5).setWeekDate(2020, 10, 2), b -> b.set(11, 3));
        keep("then setFields none", b -> b.setInstant(5).setWeekDate(2020, 10, 2), b -> b.setFields());
        keep("then instant", b -> b.setInstant(5).setWeekDate(2020, 10, 2), b -> b.setInstant(6));
        keep("then year", b -> b.setInstant(3_600_005).setWeekDate(2020, 10, 2), b -> b.set(1, 2024));
        keep("then year, instant", b -> b.setInstant(5).setWeekDate(2020, 10, 2).set(1, 2024), b -> b.setInstant(6));
        keep("week, year, instant", b -> b.setWeekDate(2020, 10, 2).set(1, 2024), b -> b.setInstant(6));
        keep("instant, week, week", b -> b.setInstant(5).setWeekDate(2020, 10, 2), b -> b.setWeekDate(2021, 3, 4));
        System.out.println("== setFields that stops half way");
        keep("instant after nothing but a bad pair", b -> b.setFields(-1, 1), b -> b.setInstant(5));
        keep("second pair bad, first is the instant's rival", b -> b.setFields(11, 3, 17, 1), b -> b.set(12, 4));
        System.out.println("== plain calendars");
        calendar("year 1, week 1", false, c -> { c.set(1, 1); c.setWeekDate(2020, 1, 5); });
        calendar("year 1, week 10", false, c -> { c.set(1, 1); c.setWeekDate(2020, 10, 5); });
        calendar("no year, week 1", false, c -> c.setWeekDate(2020, 1, 5));
        calendar("year 2024, week 1", false, c -> { c.set(1, 2024); c.setWeekDate(2020, 1, 5); });
        calendar("year 2024, week 1", true, c -> { c.set(1, 2024); c.setWeekDate(2020, 1, 5); });
        calendar("week, weekday first", false, c -> { c.set(3, 60); c.set(7, 2); c.setWeekDate(2020, 53, 5); });
        calendar("era 5", true, c -> { c.set(0, 5); c.set(1, 2000); c.getTimeInMillis(); });
        calendar("era -1", true, c -> { c.set(0, -1); c.set(1, 2000); c.getTimeInMillis(); });
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Locale.setDefault(Locale.US);
        recency();
        weekDates();
        checks();
        instantAndWeek();
        random();
    }
}
