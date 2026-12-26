import java.util.*;

/**
 * Which fields a calendar counts as set, and how the order of the sets picks the date and the hour:
 * every unset, computed and set state of the fields the Javadoc's combinations name, what isSet
 * answers, clones, many calls of set, and subclasses that compute the fields themselves. The probe
 * is tests/probes/CalendarSetRecord.java.
 */
public class CalendarSetFields {
    static final int[] DATE_FIELDS = {Calendar.DAY_OF_MONTH, Calendar.WEEK_OF_MONTH, Calendar.DAY_OF_WEEK_IN_MONTH,
        Calendar.DAY_OF_YEAR, Calendar.WEEK_OF_YEAR, Calendar.DAY_OF_WEEK};
    static final int[] DATE_VALUES = {3, 2, 5, 200, 40, Calendar.THURSDAY};
    static final int[] TIME_FIELDS = {Calendar.HOUR_OF_DAY, Calendar.AM_PM, Calendar.HOUR};
    static final int[] TIME_VALUES = {5, 0, 3};

    static class Open extends GregorianCalendar {
        Open() {
            super(TimeZone.getTimeZone("UTC"), Locale.US);
        }

        /** The protected method, called from outside a computation of the calendar's own. */
        void compute() {
            computeFields();
        }

        /** The record without the values, where those are not the point or follow the clock. */
        String flags() {
            StringBuilder s = new StringBuilder();
            for (int f = 0; f < FIELD_COUNT; f++) {
                s.append(isSet(f) ? '1' : '0').append(isSet[f] ? '+' : '-').append(' ');
            }
            return s.toString();
        }

        String record() {
            StringBuilder s = new StringBuilder();
            for (int f = 0; f < FIELD_COUNT; f++) {
                s.append(isSet(f) ? '1' : '0').append(isSet[f] ? '+' : '-').append(internalGet(f)).append(' ');
            }
            return s.toString();
        }
    }

    /** A computation that writes one field and says nothing about which are set. */
    static class Bare extends Calendar {
        Bare() {
            super(TimeZone.getTimeZone("UTC"), Locale.US);
        }

        String record() {
            StringBuilder s = new StringBuilder();
            for (int f = 0; f < FIELD_COUNT; f++) {
                s.append(isSet(f) ? '1' : '0').append(isSet[f] ? '+' : '-').append(' ');
            }
            return s.toString();
        }

        @Override
        protected void computeTime() {
            time = 42;
        }

        @Override
        protected void computeFields() {
            fields[YEAR] = 7;
        }

        @Override
        public void add(int field, int amount) {
        }

        @Override
        public void roll(int field, boolean up) {
        }

        @Override
        public int getMinimum(int field) {
            return 0;
        }

        @Override
        public int getMaximum(int field) {
            return 0;
        }

        @Override
        public int getGreatestMinimum(int field) {
            return 0;
        }

        @Override
        public int getLeastMaximum(int field) {
            return 0;
        }
    }

    /** Per field: -1 unset, 0 computed, or its place in the order of the sets. */
    static void states(int[] state, int at, List<int[]> out) {
        if (at < state.length) {
            for (int v = -1; v <= state.length; v++) {
                state[at] = v;
                states(state, at + 1, out);
            }
            return;
        }
        int sets = 0;
        int seen = 0;
        for (int v : state) {
            if (v > 0) {
                sets++;
                seen |= 1 << v;
            }
        }
        if (seen == (1 << (sets + 1)) - 2 || sets == 0) {
            out.add(state.clone());
        }
    }

    static void resolve(long start, int year, int month, int[] fields, int[] values) {
        List<int[]> all = new ArrayList<>();
        states(new int[fields.length], 0, all);
        StringBuilder line = new StringBuilder();
        for (int n = 0; n < all.size(); n++) {
            int[] state = all.get(n);
            Open c = new Open();
            c.setTimeInMillis(start);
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
            line.append(c.getTimeInMillis() / 3_600_000L).append(' ');
            if (n % 32 == 31 || n == all.size() - 1) {
                System.out.println(n + ": " + line);
                line.setLength(0);
            }
        }
    }

    static void record() {
        Open c = new Open();
        c.setTimeInMillis(0);
        System.out.println(c.record());
        c.clear();
        System.out.println(c.record());
        c.set(Calendar.YEAR, 2020);
        c.getTimeInMillis();
        System.out.println(c.record().replaceAll("[0-9-]+ ", " "));
        c.clear(Calendar.SECOND);
        c.get(Calendar.ERA);
        System.out.println(c.record());
        c.clear(Calendar.MONTH);
        System.out.println(c.record());
        c.set(Calendar.ZONE_OFFSET, 3_600_000);
        c.getTimeInMillis();
        c.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        Open kept = (Open) c.clone();
        c.clear(Calendar.MINUTE);
        System.out.println(c.get(Calendar.ZONE_OFFSET) + " " + c.record());
        System.out.println(kept.get(Calendar.ZONE_OFFSET) + " " + kept.record());

        Open a = new Open();
        a.clear();
        a.set(Calendar.DAY_OF_YEAR, 100);
        Open b = (Open) a.clone();
        a.set(Calendar.DAY_OF_MONTH, 3);
        System.out.println(b.getTimeInMillis() + " " + a.getTimeInMillis());
        b.clear(Calendar.DAY_OF_YEAR);
        System.out.println(a.isSet(Calendar.DAY_OF_YEAR) + " " + b.isSet(Calendar.DAY_OF_YEAR));

        Open many = new Open();
        many.clear();
        for (int i = 0; i < 2_000_000; i++) {
            many.set(i % Calendar.ZONE_OFFSET, 1);
        }
        many.set(Calendar.YEAR, 2021);
        many.set(Calendar.DAY_OF_YEAR, 50);
        many.set(Calendar.DAY_OF_MONTH, 9);
        System.out.println(many.getTimeInMillis());

        for (int bad : new int[] {-1, Calendar.FIELD_COUNT}) {
            try {
                many.clear(bad);
            } catch (ArrayIndexOutOfBoundsException e) {
                System.out.println("clear " + e.getMessage());
            }
            try {
                many.isSet(bad);
            } catch (ArrayIndexOutOfBoundsException e) {
                System.out.println("isSet " + e.getMessage());
            }
        }
    }

    /**
     * A time of day field cleared with the time computed and no field read in between, so that a
     * field may hold no value and still have one stored (tests/probes/CalendarHourAfterMillis.java).
     */
    static void hourAfterMillis() {
        int[] cleared = {Calendar.HOUR_OF_DAY, Calendar.AM_PM, Calendar.HOUR, Calendar.SECOND};
        int[] values = {15, 1, 11};
        for (int given = 1; given < 8; given++) {
            for (int field : cleared) {
                Open c = new Open();
                c.clear();
                for (int i = 0; i < 3; i++) {
                    if ((given >> i & 1) != 0) {
                        c.set(TIME_FIELDS[i], values[i]);
                    }
                }
                c.getTimeInMillis();
                c.clear(field);
                System.out.println(given + " " + field + " " + c.getTimeInMillis());
            }
        }
    }

    static void subclasses() {
        Bare x = new Bare();
        x.get(Calendar.YEAR);
        System.out.println(x.record());
        x.set(Calendar.ZONE_OFFSET, 1);
        x.set(Calendar.DATE, 3);
        x.setTimeInMillis(5);
        System.out.println(x.record());
        x.set(Calendar.DST_OFFSET, 1);
        x.getTimeInMillis();
        x.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        x.get(Calendar.YEAR);
        System.out.println(x.record());
        x.clear(Calendar.DATE);
        System.out.println(x.record());

        Open quiet = new Open() {
            @Override
            protected void computeFields() {
            }
        };
        quiet.clear();
        quiet.set(Calendar.YEAR, 2000);
        quiet.get(Calendar.YEAR);
        System.out.println(quiet.flags());

        Open drops = new Open() {
            @Override
            protected void computeFields() {
                super.computeFields();
                clear(MINUTE);
            }
        };
        System.out.println(drops.isSet(Calendar.MINUTE) + " " + drops.isSet(Calendar.SECOND));

        Open direct = new Open();
        direct.clear();
        direct.compute();
        System.out.println(direct.flags());
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        // Computed values of 2021-05-17 read in October 2023, and of 2022-06-15 in January 2021.
        resolve(1_621_256_400_000L, 2023, Calendar.OCTOBER, DATE_FIELDS, DATE_VALUES);
        resolve(1_655_298_000_000L, 2021, Calendar.JANUARY, DATE_FIELDS, DATE_VALUES);
        resolve(1_621_256_400_000L, 2023, Calendar.OCTOBER, TIME_FIELDS, TIME_VALUES);
        record();
        subclasses();
        hourAfterMillis();
    }
}
