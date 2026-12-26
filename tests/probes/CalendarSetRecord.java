import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * What a calendar says about its set fields, and which date and hour it resolves from every state of
 * the fields that the Javadoc's combinations name: unset (u), holding a computed value (c), or set
 * (a digit, its place in the order of the sets). Argument: {@code api}, {@code date} or {@code time}.
 */
public class CalendarSetRecord {
    static final int N = Calendar.FIELD_COUNT;

    static class Peek extends GregorianCalendar {
        boolean trace;

        Peek() {
            super(TimeZone.getTimeZone("UTC"), Locale.US);
        }

        String state() {
            StringBuilder s = new StringBuilder("isSet=");
            for (int f = 0; f < N; f++) {
                s.append(isSet(f) ? '1' : '0');
            }
            s.append(" array=");
            for (int f = 0; f < N; f++) {
                s.append(isSet[f] ? '1' : '0');
            }
            s.append(" fields=").append(Arrays.toString(fields));
            return s.append(" timeSet=").append(isTimeSet).append(" fieldsSet=").append(areFieldsSet).toString();
        }

        @Override
        protected void computeFields() {
            if (trace) {
                System.out.println("  in computeFields, before: " + state());
            }
            super.computeFields();
            if (trace) {
                System.out.println("  in computeFields, after: " + state());
            }
        }
    }

    /** A calendar of no real system: computeFields writes values and leaves isSet alone. */
    static class Bare extends Calendar {
        Bare() {
            super(TimeZone.getTimeZone("UTC"), Locale.US);
        }

        @Override
        protected void computeTime() {
            System.out.println("  computeTime sees " + state());
            time = 42;
        }

        @Override
        protected void computeFields() {
            fields[YEAR] = 7;
        }

        String state() {
            StringBuilder s = new StringBuilder("isSet=");
            for (int f = 0; f < N; f++) {
                s.append(isSet(f) ? '1' : '0');
            }
            s.append(" array=");
            for (int f = 0; f < N; f++) {
                s.append(isSet[f] ? '1' : '0');
            }
            return s.append(" timeSet=").append(isTimeSet).append(" fieldsSet=").append(areFieldsSet).toString();
        }

        void poke(int f, boolean v) {
            isSet[f] = v;
        }

        public void add(int f, int a) {
        }

        public void roll(int f, boolean up) {
        }

        public int getMinimum(int f) {
            return 0;
        }

        public int getMaximum(int f) {
            return 0;
        }

        public int getGreatestMinimum(int f) {
            return 0;
        }

        public int getLeastMaximum(int f) {
            return 0;
        }
    }

    static void say(String what, Peek c) {
        System.out.println(what + ": " + c.state());
    }

    static void attempt(String what, Runnable r) {
        try {
            r.run();
            System.out.println(what + ": ok");
        } catch (RuntimeException e) {
            System.out.println(what + ": " + e);
        }
    }

    static Peek computed() {
        Peek c = new Peek();
        c.setTimeInMillis(start);
        c.get(Calendar.ERA);
        return c;
    }

    static void api() {
        Peek c = new Peek();
        say("new", c);
        c.clear();
        say("cleared", c);
        c.set(Calendar.YEAR, 2020);
        say("set year", c);
        c.getTimeInMillis();
        say("then getTimeInMillis", c);
        c.clear(Calendar.SECOND);
        say("then clear second", c);
        c.get(Calendar.ERA);
        say("then get", c);
        c.clear(Calendar.MONTH);
        say("then clear month", c);
        c = computed();
        c.clear(Calendar.DAY_OF_MONTH);
        say("computed, clear dom", c);
        c = computed();
        c.set(Calendar.ZONE_OFFSET, 3_600_000);
        c.getTimeInMillis();
        say("offset set, time", c);
        c.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        say("new zone", c);
        Peek d = (Peek) c.clone();
        c.clear(Calendar.MINUTE);
        say("then clear minute", c);
        c.get(Calendar.ERA);
        say("then get", c);
        d.get(Calendar.ERA);
        say("new zone, get without clear", d);
        c = computed();
        c.set(Calendar.ZONE_OFFSET, 3_600_000);
        c.getTimeInMillis();
        c.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        c.set(Calendar.MINUTE, 1);
        say("new zone, set minute", c);
        c.get(Calendar.ERA);
        say("then get", c);
        c = computed();
        c.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        c.clear(Calendar.HOUR_OF_DAY);
        say("computed, new zone, clear hod", c);
        System.out.println(c.getTimeInMillis());
        say("then time", c);
        c = computed();
        c.set(Calendar.ZONE_OFFSET, 3_600_000);
        c.getTimeInMillis();
        c.setTimeInMillis(0);
        say("offset set, setTimeInMillis", c);
        c.set(Calendar.MINUTE, 1);
        c.getTimeInMillis();
        say("then minute and time", c);
        Peek t = computed();
        t.clear();
        t.trace = true;
        t.set(Calendar.YEAR, 2020);
        t.getTimeInMillis();
        say("trace, after time", t);
        t.get(Calendar.ERA);
        say("trace, after get", t);

        Peek a = new Peek();
        a.clear();
        a.set(Calendar.DAY_OF_YEAR, 100);
        a.set(Calendar.DAY_OF_MONTH, 3);
        Peek b = (Peek) a.clone();
        b.set(Calendar.DAY_OF_YEAR, 100);
        b.clear(Calendar.YEAR);
        say("original", a);
        say("clone", b);
        System.out.println(a.getTimeInMillis() + " " + b.getTimeInMillis());
        a = new Peek();
        a.clear();
        a.set(Calendar.DAY_OF_YEAR, 100);
        b = (Peek) a.clone();
        a.set(Calendar.DAY_OF_MONTH, 3);
        System.out.println("clone kept " + b.getTimeInMillis() + " original " + a.getTimeInMillis());

        for (int bad : new int[] {-1, 17}) {
            attempt("clear " + bad, () -> new Peek().clear(bad));
            attempt("isSet " + bad, () -> new Peek().isSet(bad));
            attempt("set " + bad, () -> new Peek().set(bad, 0));
        }
        for (int hour : new int[] {13, 25, -1}) {
            Peek g = new Peek();
            GregorianCalendar h = new GregorianCalendar(2020, 0, 1, hour, 30);
            StringBuilder s = new StringBuilder("ctor " + hour + " isSet=");
            for (int f = 0; f < N; f++) {
                s.append(h.isSet(f) ? '1' : '0');
            }
            System.out.println(s + " " + h);
            h.setLenient(false);
            attempt("strict", () -> h.get(Calendar.ERA));
        }

        Bare x = new Bare();
        System.out.println("bare new " + x.state());
        x.get(Calendar.YEAR);
        System.out.println("bare got " + x.state());
        x.clear(Calendar.MONTH);
        System.out.println("bare clear month " + x.state());
        x.set(Calendar.DATE, 1);
        System.out.println("bare set date " + x.state());
        x.getTimeInMillis();
        System.out.println("bare time " + x.state());
        x.get(Calendar.YEAR);
        System.out.println("bare get " + x.state());
        x.poke(Calendar.ERA, false);
        x.clear(Calendar.DATE);
        System.out.println("bare poke era false " + x.state());
        x.clear();
        x.poke(Calendar.ERA, true);
        System.out.println("bare cleared, poke era true " + x.state());
        System.out.println(x);
    }

    static void bare() {
        Bare x = new Bare();
        x.set(Calendar.ZONE_OFFSET, 1);
        x.set(Calendar.DST_OFFSET, 2);
        x.set(Calendar.DATE, 3);
        x.setTimeInMillis(5);
        System.out.println("offsets, setTimeInMillis " + x.state());
        x.set(Calendar.ZONE_OFFSET, 1);
        x.getTimeInMillis();
        x.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        System.out.println("offset, time, zone " + x.state());
        x.get(Calendar.YEAR);
        System.out.println("then get " + x.state());
        x = new Bare();
        x.set(Calendar.ZONE_OFFSET, 1);
        x.set(Calendar.DATE, 3);
        x.getTimeInMillis();
        x.set(Calendar.MINUTE, 3);
        System.out.println("time then set " + x.state());
        x.clear();
        System.out.println("cleared " + x.state());
        Peek quiet = new Peek() {
            @Override
            protected void computeFields() {
            }
        };
        quiet.clear();
        quiet.set(Calendar.YEAR, 2000);
        quiet.get(Calendar.YEAR);
        say("computeFields without super, get", quiet);
        Peek twice = new Peek() {
            @Override
            protected void computeFields() {
                super.computeFields();
                clear(MINUTE);
            }
        };
        say("computeFields clears minute", twice);
    }

    static final int[] DATE_FIELDS = {Calendar.DAY_OF_MONTH, Calendar.WEEK_OF_MONTH, Calendar.DAY_OF_WEEK_IN_MONTH,
        Calendar.DAY_OF_YEAR, Calendar.WEEK_OF_YEAR, Calendar.DAY_OF_WEEK};
    static final String[] DATE_NAMES = {"dom", "wom", "dowim", "doy", "woy", "dow"};
    static final int[] DATE_VALUES = {3, 2, 5, 200, 40, Calendar.THURSDAY};
    static int[] HELD = {17, 4, 3, 137, 21, Calendar.MONDAY};
    static long start = 1_621_256_400_000L; // 2021-05-17T13:00Z
    static int year = 2023;
    static int month = Calendar.OCTOBER;
    static final int[] TIME_FIELDS = {Calendar.HOUR_OF_DAY, Calendar.AM_PM, Calendar.HOUR};
    static final String[] TIME_NAMES = {"hod", "ampm", "hour"};
    static final int[] TIME_VALUES = {5, 0, 3};

    /** Each state: per field -1 unset, 0 computed, or the place in the order of the sets. */
    static List<int[]> states(int n) {
        List<int[]> out = new ArrayList<>();
        fill(new int[n], 0, out);
        return out;
    }

    static void fill(int[] state, int at, List<int[]> out) {
        if (at == state.length) {
            int sets = (int) Arrays.stream(state).filter(v -> v > 0).count();
            boolean[] seen = new boolean[state.length + 1];
            for (int v : state) {
                if (v > 0 && (v > sets || seen[v])) {
                    return;
                }
                if (v > 0) {
                    seen[v] = true;
                }
            }
            out.add(state.clone());
            return;
        }
        for (int v = -1; v <= state.length; v++) {
            state[at] = v;
            fill(state, at + 1, out);
        }
    }

    static Peek build(int[] state, int[] fields, int[] values) {
        Peek c = computed();
        c.set(Calendar.YEAR, year);
        c.set(Calendar.MONTH, month);
        for (int i = 0; i < fields.length; i++) {
            if (state[i] < 0) {
                c.clear(fields[i]);
            }
        }
        for (int place = 1; place <= fields.length; place++) {
            for (int i = 0; i < fields.length; i++) {
                if (state[i] == place) {
                    c.set(fields[i], values[i]);
                }
            }
        }
        return c;
    }

    static String key(int[] state, String[] names) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            s.append(names[i]).append('=').append(state[i] < 0 ? "u" : state[i] == 0 ? "c" : "" + state[i]).append(' ');
        }
        return s.toString();
    }

    static void date() {
        LocalDate first = LocalDate.of(year, month + 1, 1);
        LocalDate jan = LocalDate.of(year, 1, 1);
        for (int[] state : states(6)) {
            Integer[] v = new Integer[6];
            for (int i = 0; i < 6; i++) {
                v[i] = state[i] < 0 ? null : state[i] == 0 ? HELD[i] : DATE_VALUES[i];
            }
            int dow = v[5] == null ? Calendar.SUNDAY : v[5];
            DayOfWeek day = DayOfWeek.SUNDAY.plus(dow - 1);
            LocalDate[] candidates = {
                first.withDayOfMonth(v[0] == null ? 1 : v[0]),
                first.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
                        .plusDays(7L * ((v[1] == null ? 1 : v[1]) - 1) + dow - 1),
                first.with(TemporalAdjusters.nextOrSame(day)).plusWeeks((v[2] == null ? 1 : v[2]) - 1),
                jan.withDayOfYear(v[3] == null ? 1 : v[3]),
                jan.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
                        .plusDays(7L * ((v[4] == null ? 1 : v[4]) - 1) + dow - 1),
            };
            Peek c = build(state, DATE_FIELDS, DATE_VALUES);
            LocalDate got = LocalDate.ofEpochDay(Math.floorDiv(c.getTimeInMillis(), 86_400_000L));
            StringBuilder s = new StringBuilder(key(state, DATE_NAMES)).append("-> ").append(got).append(' ');
            for (int i = 0; i < 5; i++) {
                if (candidates[i].equals(got)) {
                    s.append(DATE_NAMES[i]).append(',');
                }
            }
            System.out.println(s);
        }
        int[][] later = {{Calendar.DAY_OF_YEAR, 200, Calendar.MONTH, 2}, {Calendar.DAY_OF_YEAR, 200, Calendar.YEAR, 2022},
            {Calendar.DAY_OF_MONTH, 3, Calendar.DAY_OF_YEAR, 200, Calendar.MONTH, 2},
            {Calendar.WEEK_OF_YEAR, 40, Calendar.DAY_OF_MONTH, 3, Calendar.YEAR, 2022},
            {Calendar.DAY_OF_MONTH, 3, Calendar.DAY_OF_YEAR, 200, Calendar.DAY_OF_MONTH, 3},
            {Calendar.DAY_OF_YEAR, 200, Calendar.DAY_OF_MONTH, 3, Calendar.DAY_OF_YEAR, 200}};
        for (int[] pairs : later) {
            Peek c = computed();
            c.clear();
            c.set(Calendar.YEAR, 2023);
            for (int i = 0; i < pairs.length; i += 2) {
                c.set(pairs[i], pairs[i + 1]);
            }
            System.out.println("later " + Arrays.toString(pairs) + " -> "
                    + LocalDate.ofEpochDay(Math.floorDiv(c.getTimeInMillis(), 86_400_000L)));
        }
    }

    static void time() {
        for (int[] state : states(3)) {
            Peek c = build(state, TIME_FIELDS, TIME_VALUES);
            long hour = Math.floorMod(c.getTimeInMillis(), 86_400_000L) / 3_600_000L;
            System.out.println(key(state, TIME_NAMES) + "-> " + hour);
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        switch (args[0]) {
            case "api" -> api();
            case "date" -> date();
            case "date2021" -> {
                // Computed values of Wednesday 2022-06-15, read in January 2021, which starts on a Friday.
                start = 1_655_298_000_000L;
                HELD = new int[] {15, 3, 3, 166, 25, Calendar.WEDNESDAY};
                year = 2021;
                month = Calendar.JANUARY;
                date();
            }
            case "bare" -> bare();
            default -> time();
        }
    }
}
