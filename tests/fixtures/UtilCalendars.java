import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.WeekFields;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.Supplier;

// java.util.Calendar and GregorianCalendar in the default zone and others: the fields of instants
// from 1500 to 2200 under several week rules, the 1582 cutover day by day, the pure Gregorian and
// pure Julian calendars, Date's deprecated methods against Calendar across the cutover, grids of
// set orders from four starting states (lenient and not), add and roll of every field from edge
// days, actual maxima, week dates, week rules per locale, English display names. Sweeps print a
// checksum per block; UTILCAL_VERBOSE=1 prints every line instead, and UTILCAL_STEP=n thins them.
@SuppressWarnings("deprecation")
public class UtilCalendars {
    static final boolean VERBOSE = System.getenv("UTILCAL_VERBOSE") != null;
    static final int STEP = Integer.parseInt(System.getenv().getOrDefault("UTILCAL_STEP", "1"));

    static long hash;
    static int lines;

    static void show(String label, Supplier<Object> step) {
        System.out.println(label + ": " + attempt(step));
    }

    static String attempt(Supplier<Object> step) {
        try {
            return String.valueOf(step.get());
        } catch (RuntimeException e) {
            return "threw " + e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static void begin() {
        hash = 17;
        lines = 0;
    }

    static void emit(String line) {
        if (VERBOSE) {
            System.out.println("  " + line);
        }
        hash = hash * 1_000_003 + line.hashCode();
        lines++;
    }

    static void end(String label) {
        System.out.println(label + ": " + lines + " lines, hash " + hash);
    }

    static long millis(int year, int month, int day, int hour, int minute) {
        return LocalDateTime.of(year, month, day, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    static String fields(Calendar c) {
        StringBuilder s = new StringBuilder().append(c.getTimeInMillis());
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(f == 0 ? " " : ",").append(c.get(f));
        }
        return s.toString();
    }

    // The JVM's maximum week of the month in 1582 depends on the day it is asked on, and its weeks in
    // the week year can throw in BC; both are left out.
    static String maxima(Calendar c) {
        boolean cutoverYear = ((GregorianCalendar) c).getGregorianChange().getTime() == -12219292800000L
                && c.get(Calendar.ERA) == GregorianCalendar.AD && c.get(Calendar.YEAR) == 1582;
        return c.getActualMaximum(Calendar.DAY_OF_MONTH) + "," + c.getActualMaximum(Calendar.DAY_OF_YEAR) + ","
                + c.getActualMaximum(Calendar.WEEK_OF_YEAR) + "," + (cutoverYear ? "-" : c.getActualMaximum(Calendar.WEEK_OF_MONTH)) + ","
                + c.getActualMaximum(Calendar.DAY_OF_WEEK_IN_MONTH) + "," + c.getActualMaximum(Calendar.YEAR) + " wy="
                + c.getWeekYear() + "/" + (c.get(Calendar.ERA) == GregorianCalendar.AD ? c.getWeeksInWeekYear() : "-");
    }

    static GregorianCalendar calendar(String zone, int firstDay, int minimalDays, long change) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.setFirstDayOfWeek(firstDay);
        c.setMinimalDaysInFirstWeek(minimalDays);
        if (change != 0) {
            c.setGregorianChange(new Date(change));
        }
        return c;
    }

    static final int[][] WEEK_RULES = {{1, 1}, {2, 4}, {7, 1}, {6, 1}, {1, 4}, {2, 1}, {5, 7}};
    static final long[] CHANGES = {0, Long.MIN_VALUE, Long.MAX_VALUE};

    public static void main(String[] args) {
        show("default", () -> TimeZone.getDefault().getID() + " " + Calendar.getInstance().getClass().getSimpleName());
        weekRules();
        fieldSweeps();
        cutoverDays();
        dateAgreement();
        resolution();
        addAndRoll();
        limits();
        weekDates();
        names();
        misc();
        availableLocales();
    }

    static void availableLocales() {
        Locale[] locales = Calendar.getAvailableLocales();
        List<Locale> listed = Arrays.asList(locales);
        System.out.println("available ROOT " + listed.contains(Locale.ROOT) + ", US " + listed.contains(Locale.US));
        locales[0] = null;
        System.out.println("available after a write " + Arrays.asList(Calendar.getAvailableLocales()).contains(null));
    }

    static void weekRules() {
        Locale[] locales = {
            Locale.US, Locale.ROOT, Locale.UK, Locale.FRANCE, Locale.GERMANY, Locale.ENGLISH, Locale.FRENCH, Locale.CANADA,
            Locale.of("", "MV"), Locale.of("ar", "EG"), Locale.of("pt", "PT"), Locale.of("en", "001"), Locale.of("xx", "QQ"),
            Locale.of("", "AN"), Locale.of("th"), Locale.of("fa", "IR"),
        };
        for (Locale l : locales) {
            show("week " + l.toLanguageTag(), () -> {
                Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"), l);
                return c.getFirstDayOfWeek() + "/" + c.getMinimalDaysInFirstWeek() + " " + WeekFields.of(l);
            });
        }
        show("week-based pattern", () -> DateTimeFormatter.ofPattern("YYYY ww e", Locale.US).format(LocalDate.of(2024, 12, 30)));
        show("week-based pattern UK", () -> DateTimeFormatter.ofPattern("YYYY ww e", Locale.UK).format(LocalDate.of(2024, 12, 30)));
    }

    // Every field, the actual maxima and the week year of an instant every 9 days and 7 hours.
    static void fieldSweeps() {
        String[] zones = {"UTC", "America/Los_Angeles", "Europe/Paris", "Australia/Lord_Howe", "Asia/Kolkata", "Europe/Dublin"};
        long stride = (86_400_000L * 9 + 3_600_000L * 7 + 1234) * STEP;
        for (int z = 0; z < zones.length; z++) {
            for (int r = 0; r < WEEK_RULES.length; r++) {
                if ((z + r) % 3 != 0 && z != 0) {
                    continue;
                }
                GregorianCalendar c = calendar(zones[z], WEEK_RULES[r][0], WEEK_RULES[r][1], 0);
                begin();
                for (long t = millis(1500, 1, 1, 0, 0); t < millis(2200, 1, 1, 0, 0); t += stride) {
                    c.setTimeInMillis(t);
                    emit(fields(c) + " " + maxima(c));
                }
                end("sweep " + zones[z] + " " + WEEK_RULES[r][0] + "/" + WEEK_RULES[r][1]);
            }
        }
        for (long change : CHANGES) {
            GregorianCalendar c = calendar("Europe/Paris", 2, 4, change);
            begin();
            for (long t = millis(-4800, 1, 1, 0, 0); t < millis(2200, 1, 1, 0, 0); t += stride * 11) {
                c.setTimeInMillis(t);
                emit(fields(c) + " " + maxima(c));
            }
            end("sweep change " + change);
        }
        GregorianCalendar c = calendar("UTC", 1, 1, 0);
        for (long t : new long[] {Long.MIN_VALUE, Long.MAX_VALUE, -62135769600000L, -62135596800001L, 0}) {
            show("extreme " + t, () -> {
                c.setTimeInMillis(t);
                return fields(c) + " " + maxima(c);
            });
        }
    }

    // Each day from 1582-01-01 to 1583-01-31 at noon under each week rule and cutover.
    static void cutoverDays() {
        for (long change : CHANGES) {
            for (int[] rule : WEEK_RULES) {
                GregorianCalendar c = calendar("UTC", rule[0], rule[1], change);
                begin();
                for (long t = millis(1581, 12, 20, 12, 0); t < millis(1583, 1, 31, 12, 0); t += 86_400_000L * STEP) {
                    c.setTimeInMillis(t);
                    emit(fields(c) + " " + maxima(c));
                }
                end("1582 change " + change + " " + rule[0] + "/" + rule[1]);
            }
        }
        GregorianCalendar c = calendar("UTC", 1, 1, 0);
        for (int day = 1; day <= 31; day++) {
            int d = day;
            show("oct 1582 day " + day, () -> {
                c.clear();
                c.set(1582, Calendar.OCTOBER, d);
                return fields(c);
            });
        }
    }

    // Date's deprecated constructor and getters against Calendar, in the default zone.
    static void dateAgreement() {
        int mismatches = 0;
        int points = 0;
        for (int y = 1581; y <= 1583; y++) {
            for (int m = -2; m <= 13; m++) {
                for (int d = -5; d <= 40; d += STEP) {
                    for (int h : new int[] {0, 13, 25, -3}) {
                        long date = new Date(y - 1900, m, d, h, 7, 9).getTime();
                        GregorianCalendar c = new GregorianCalendar();
                        c.clear();
                        c.set(y, m, d, h, 7, 9);
                        points++;
                        if (c.getTimeInMillis() != date) {
                            mismatches++;
                        }
                    }
                }
            }
        }
        GregorianCalendar c = new GregorianCalendar();
        for (long t = millis(1500, 1, 1, 0, 0); t < millis(1700, 1, 1, 0, 0); t += 86_400_000L * 3 * STEP + 3_600_000L * 5) {
            Date date = new Date(t);
            c.setTime(date);
            points++;
            int year = c.get(Calendar.ERA) == GregorianCalendar.AD ? c.get(Calendar.YEAR) : 1 - c.get(Calendar.YEAR);
            if (date.getYear() + 1900 != year || date.getMonth() != c.get(Calendar.MONTH) || date.getDate() != c.get(Calendar.DATE)
                    || date.getDay() + 1 != c.get(Calendar.DAY_OF_WEEK) || date.getHours() != c.get(Calendar.HOUR_OF_DAY)) {
                mismatches++;
            }
        }
        System.out.println("date and calendar: " + mismatches + " mismatches in " + points);
    }

    static final int GET = -1;
    static final int MILLIS = -2;
    static final int CLEAR_DAY = -3;
    static final int[][] OPS = {
        {Calendar.YEAR, 2023}, {Calendar.MONTH, 1}, {Calendar.MONTH, 13}, {Calendar.DAY_OF_MONTH, 31}, {Calendar.DAY_OF_MONTH, 0},
        {Calendar.WEEK_OF_MONTH, 2}, {Calendar.WEEK_OF_MONTH, 0}, {Calendar.DAY_OF_WEEK_IN_MONTH, -1}, {Calendar.DAY_OF_WEEK_IN_MONTH, 2},
        {Calendar.DAY_OF_WEEK, Calendar.MONDAY}, {Calendar.DAY_OF_WEEK, Calendar.SATURDAY}, {Calendar.DAY_OF_YEAR, 100},
        {Calendar.WEEK_OF_YEAR, 1}, {Calendar.WEEK_OF_YEAR, 53}, {Calendar.AM_PM, Calendar.PM}, {Calendar.HOUR, 5},
        {Calendar.HOUR, 13}, {Calendar.HOUR_OF_DAY, 23}, {Calendar.HOUR_OF_DAY, 25}, {Calendar.ERA, GregorianCalendar.BC},
        {Calendar.MINUTE, 61}, {Calendar.ZONE_OFFSET, 3_600_000}, {Calendar.DST_OFFSET, 0}, {GET, 0}, {MILLIS, 0}, {CLEAR_DAY, 0},
    };

    static void apply(Calendar c, int[] op) {
        switch (op[0]) {
            case GET -> c.get(Calendar.DAY_OF_MONTH);
            case MILLIS -> c.getTimeInMillis();
            case CLEAR_DAY -> c.clear(Calendar.DAY_OF_MONTH);
            default -> c.set(op[0], op[1]);
        }
    }

    static GregorianCalendar start(int state) {
        GregorianCalendar c = new GregorianCalendar();
        switch (state) {
            case 0 -> c.clear();
            case 1 -> c.setTimeInMillis(1715793630456L);
            case 2 -> c = new GregorianCalendar(2024, Calendar.MAY, 15);
            default -> {
                c.clear();
                c.set(Calendar.YEAR, 2024);
                c.set(Calendar.DAY_OF_WEEK, Calendar.WEDNESDAY);
            }
        }
        return c;
    }

    // Every sequence of up to three operations from each starting state, the result read whole.
    static void resolution() {
        for (boolean lenient : new boolean[] {true, false}) {
            for (int state = 0; state < 4; state++) {
                begin();
                for (int a = 0; a < OPS.length; a++) {
                    for (int b = -1; b < OPS.length; b++) {
                        for (int d = -1; d < OPS.length; d += (d < 0 ? 1 : STEP)) {
                            if (b < 0 && d >= 0) {
                                continue;
                            }
                            GregorianCalendar c = start(state);
                            c.setLenient(lenient);
                            int[] first = OPS[a];
                            int[] second = b >= 0 ? OPS[b] : null;
                            int[] third = d >= 0 ? OPS[d] : null;
                            emit(a + "," + b + "," + d + " " + attempt(() -> {
                                apply(c, first);
                                if (second != null) {
                                    apply(c, second);
                                }
                                if (third != null) {
                                    apply(c, third);
                                }
                                return fields(c) + " set=" + c.isSet(Calendar.WEEK_OF_YEAR);
                            }));
                        }
                    }
                }
                end("resolution lenient=" + lenient + " state " + state);
            }
        }
        for (int[] op : OPS) {
            show("isSet after " + op[0] + "," + op[1], () -> {
                GregorianCalendar c = new GregorianCalendar();
                c.clear();
                apply(c, op);
                StringBuilder s = new StringBuilder();
                for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
                    s.append(c.isSet(f) ? '1' : '0');
                }
                return s;
            });
        }
    }

    // The JVM's roll of the week of the year from a day in the week year before or after follows no
    // rule found in three probe rounds; those days are left out.
    static boolean inNeighbouringWeekYear(Calendar c) {
        int week = c.get(Calendar.WEEK_OF_YEAR);
        return c.get(Calendar.MONTH) == Calendar.JANUARY && week > 6 || c.get(Calendar.MONTH) == Calendar.DECEMBER && week == 1;
    }

    // The JVM's roll of the week of the month in October 1582 uses its day-dependent maximum, and its
    // roll of a BC year below 1 overflows the time; both are left out above.
    static boolean inCutoverMonth(Calendar c) {
        return c.get(Calendar.ERA) == GregorianCalendar.AD && c.get(Calendar.YEAR) == 1582 && c.get(Calendar.MONTH) == Calendar.OCTOBER;
    }

    // add and roll of every field by several amounts from days at month, year, week and cutover edges.
    static void addAndRoll() {
        long[] starts = {
            millis(2024, 1, 31, 10, 30), millis(2024, 2, 29, 23, 59), millis(2024, 3, 31, 0, 0), millis(2023, 12, 31, 12, 0),
            millis(2024, 12, 31, 12, 0), millis(2026, 1, 1, 12, 0), millis(2021, 1, 3, 12, 0), millis(1582, 10, 4, 12, 0) + 86_400_000L * 10,
            millis(1582, 10, 15, 12, 0), millis(1582, 10, 1, 12, 0) + 86_400_000L * 10, millis(1582, 10, 31, 12, 0),
            millis(1582, 1, 1, 12, 0) + 86_400_000L * 10, millis(1582, 12, 31, 12, 0), millis(2024, 3, 10, 10, 30),
            millis(2024, 11, 3, 8, 30), millis(2024, 3, 9, 10, 30), millis(0, 12, 31, 12, 0), millis(1, 1, 1, 12, 0),
            millis(-100, 3, 1, 12, 0), millis(2000, 2, 29, 12, 0),
        };
        int[] amounts = {-400, -25, -13, -2, -1, 1, 2, 7, 13, 25, 53};
        int count = 0;
        for (int[] rule : new int[][] {{1, 1}, {2, 4}}) {
            for (boolean roll : new boolean[] {false, true}) {
                begin();
                for (long start : starts) {
                    for (int field = -1; field <= Calendar.FIELD_COUNT; field++) {
                        for (int amount : amounts) {
                            if (count++ % STEP != 0) {
                                continue;
                            }
                            GregorianCalendar c = calendar(TimeZone.getDefault().getID(), rule[0], rule[1], 0);
                            c.setTimeInMillis(start);
                            if (roll && (field == Calendar.WEEK_OF_YEAR && inNeighbouringWeekYear(c)
                                    || field == Calendar.WEEK_OF_MONTH && inCutoverMonth(c)
                                    || field == Calendar.YEAR && c.get(Calendar.ERA) == GregorianCalendar.BC && c.get(Calendar.YEAR) + amount < 1)) {
                                continue;
                            }
                            int f = field;
                            emit(start + " " + field + " " + amount + " " + attempt(() -> {
                                if (roll) {
                                    c.roll(f, amount);
                                } else {
                                    c.add(f, amount);
                                }
                                return fields(c);
                            }));
                        }
                    }
                }
                end((roll ? "roll " : "add ") + rule[0] + "/" + rule[1]);
            }
        }
        GregorianCalendar c = calendar("UTC", 1, 1, 0);
        for (int field = 0; field < Calendar.ZONE_OFFSET; field++) {
            int f = field;
            show("roll boolean " + field, () -> {
                c.setTimeInMillis(millis(2024, 12, 31, 23, 59));
                c.roll(f, true);
                String up = fields(c);
                c.roll(f, false);
                return up + " | " + fields(c);
            });
            show("add 0 " + field, () -> {
                c.clear();
                c.set(Calendar.MONTH, 14);
                c.add(f, 0);
                return c.isSet(Calendar.YEAR) + " " + fields(c);
            });
        }
    }

    static void limits() {
        for (long change : CHANGES) {
            GregorianCalendar c = calendar("UTC", 1, 1, change);
            StringBuilder s = new StringBuilder();
            for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
                s.append(f).append(':').append(c.getMinimum(f)).append(',').append(c.getGreatestMinimum(f)).append(',')
                        .append(c.getLeastMaximum(f)).append(',').append(c.getMaximum(f)).append(',')
                        .append(c.getActualMinimum(f)).append(' ');
            }
            System.out.println("limits " + change + ": " + s);
            StringBuilder leap = new StringBuilder();
            for (int y = -12; y <= 12; y++) {
                leap.append(c.isLeapYear(y) ? 'L' : '.');
            }
            for (int y : new int[] {1500, 1580, 1582, 1584, 1600, 1700, 1800, 1900, 2000, 2024, 2100}) {
                leap.append(' ').append(y).append(c.isLeapYear(y) ? 'L' : '.');
            }
            System.out.println("leap " + change + ": " + leap);
            show("change " + change, () -> c.getGregorianChange().getTime());
            show("bc max year " + change, () -> {
                c.setTimeInMillis(millis(-50, 6, 1, 0, 0));
                return c.get(Calendar.ERA) + " " + c.getActualMaximum(Calendar.YEAR);
            });
        }
        show("change pending fields", () -> {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(1582, Calendar.OCTOBER, 10);
            c.setGregorianChange(new Date(Long.MIN_VALUE));
            return fields(c);
        });
        show("change then set", () -> {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
            c.setGregorianChange(new Date(Long.MIN_VALUE));
            c.clear();
            c.set(1000, Calendar.MARCH, 1);
            return fields(c) + " " + c.getGregorianChange().getTime();
        });
        show("change back", () -> {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
            c.setGregorianChange(new Date(Long.MAX_VALUE));
            c.setGregorianChange(new Date(-12219292800000L));
            c.setTimeInMillis(millis(1000, 3, 1, 0, 0));
            return fields(c);
        });
    }

    static void weekDates() {
        for (int[] rule : WEEK_RULES) {
            GregorianCalendar c = calendar("UTC", rule[0], rule[1], 0);
            begin();
            for (int y = 1578; y <= 2032; y += (y < 1590 || y > 2018 ? 1 : 7)) {
                for (int w = -1; w <= 54; w += STEP) {
                    for (int dow = 0; dow <= 8; dow += 2) {
                        int year = y;
                        int week = w;
                        int day = dow;
                        c.setTimeInMillis(millis(2000, 6, 15, 8, 0));
                        emit(attempt(() -> {
                            c.setWeekDate(year, week, day);
                            return fields(c) + " " + c.getWeekYear() + "/" + c.getWeeksInWeekYear();
                        }));
                    }
                }
            }
            end("week dates " + rule[0] + "/" + rule[1]);
            c.setLenient(false);
            for (int[] date : new int[][] {{2024, 53, 2}, {2026, 53, 2}, {2024, 0, 2}, {2024, 1, 8}}) {
                show("strict week date " + rule[0] + "/" + rule[1] + " " + date[0] + "-" + date[1] + "-" + date[2], () -> {
                    c.setWeekDate(date[0], date[1], date[2]);
                    return fields(c);
                });
            }
        }
    }

    static void names() {
        GregorianCalendar c = calendar("UTC", 1, 1, 0);
        c.setTimeInMillis(millis(2024, 7, 13, 15, 0));
        int[] styles = {Calendar.ALL_STYLES, Calendar.SHORT, Calendar.LONG, Calendar.NARROW_FORMAT, Calendar.SHORT_STANDALONE,
            Calendar.LONG_STANDALONE, Calendar.NARROW_STANDALONE, 3, 0x8000};
        for (Locale locale : new Locale[] {Locale.US, Locale.ENGLISH}) {
            for (int field = -1; field <= Calendar.FIELD_COUNT; field++) {
                for (int style : styles) {
                    int f = field;
                    show("name " + locale + " " + field + " " + style, () -> c.getDisplayName(f, style, locale));
                    show("names " + locale + " " + field + " " + style, () -> {
                        Map<String, Integer> map = c.getDisplayNames(f, style, locale);
                        return map == null ? null : map.getClass().getName() + " " + map;
                    });
                }
            }
        }
        show("name null locale", () -> c.getDisplayName(Calendar.MONTH, Calendar.LONG, null));
        show("name null bad style", () -> c.getDisplayName(Calendar.MONTH, 3, null));
        show("name bc", () -> {
            c.set(Calendar.ERA, GregorianCalendar.BC);
            return c.getDisplayName(Calendar.ERA, Calendar.LONG, Locale.US) + " " + c.getDisplayName(Calendar.MONTH, Calendar.SHORT, Locale.US);
        });
    }

    static void misc() {
        show("instance zone", () -> Calendar.getInstance(TimeZone.getTimeZone("Asia/Tokyo")).getTimeZone().getID());
        show("instance type", () -> Calendar.getInstance(Locale.FRANCE).getCalendarType() + " " + Calendar.getInstance().isWeekDateSupported());
        show("now", () -> Math.abs(Calendar.getInstance().getTimeInMillis() - System.currentTimeMillis()) < 60_000);
        show("default zone copy", () -> {
            GregorianCalendar c = new GregorianCalendar();
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
            String id = c.getTimeZone().getID();
            TimeZone.setDefault(null);
            return id + " " + new GregorianCalendar().getTimeZone().getID();
        });
        show("set zone keeps time", () -> {
            GregorianCalendar c = calendar("UTC", 1, 1, 0);
            c.setTimeInMillis(millis(2024, 5, 15, 12, 0));
            c.setTimeZone(TimeZone.getTimeZone("Asia/Kolkata"));
            return fields(c);
        });
        show("set zone with pending fields", () -> {
            GregorianCalendar c = calendar("UTC", 1, 1, 0);
            c.setTimeInMillis(millis(2024, 5, 15, 12, 0));
            c.set(Calendar.HOUR_OF_DAY, 3);
            c.setTimeZone(TimeZone.getTimeZone("Asia/Kolkata"));
            return fields(c);
        });
        show("first day pending", () -> {
            GregorianCalendar c = calendar("UTC", 1, 1, 0);
            c.setTimeInMillis(millis(2024, 5, 15, 12, 0));
            c.set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY);
            c.setFirstDayOfWeek(Calendar.MONDAY);
            return fields(c);
        });
        show("first day computed", () -> {
            GregorianCalendar c = calendar("UTC", 1, 1, 0);
            c.setTimeInMillis(millis(2024, 5, 15, 12, 0));
            c.setFirstDayOfWeek(Calendar.MONDAY);
            c.set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY);
            return fields(c);
        });
        show("compare", () -> {
            GregorianCalendar a = calendar("UTC", 1, 1, 0);
            GregorianCalendar b = calendar("Europe/Paris", 1, 1, 0);
            a.setTimeInMillis(1000);
            b.setTimeInMillis(2000);
            Calendar copy = (Calendar) a.clone();
            copy.set(Calendar.YEAR, 1999);
            return a.compareTo(b) + " " + a.before(b) + " " + a.after(b) + " " + a.before("x") + " " + a.equals(b) + " "
                    + a.equals(a.clone()) + " " + fields(a) + " " + fields(copy) + " " + a.toInstant() + " " + a.getTime().getTime();
        });
        show("equals settings", () -> {
            GregorianCalendar a = calendar("UTC", 1, 1, 0);
            a.setTimeInMillis(5);
            GregorianCalendar b = (GregorianCalendar) a.clone();
            b.setLenient(false);
            GregorianCalendar d = (GregorianCalendar) a.clone();
            d.setGregorianChange(new Date(Long.MIN_VALUE));
            GregorianCalendar e = (GregorianCalendar) a.clone();
            e.setMinimalDaysInFirstWeek(4);
            return a.equals(b) + " " + a.equals(d) + " " + a.equals(e) + " " + (a.hashCode() == ((Calendar) a.clone()).hashCode());
        });
        show("lenient flag", () -> {
            GregorianCalendar c = new GregorianCalendar();
            c.setLenient(false);
            return c.isLenient() + " " + new GregorianCalendar().isLenient();
        });
        show("constructors", () -> fields(new GregorianCalendar(2024, 1, 29)) + " | " + fields(new GregorianCalendar(2024, 1, 29, 13, 5))
                + " | " + fields(new GregorianCalendar(2024, 1, 29, 13, 5, 59)));
        show("set 5 and 6", () -> {
            GregorianCalendar c = calendar("UTC", 1, 1, 0);
            c.setTimeInMillis(millis(2024, 5, 15, 12, 34) + 56_789);
            c.set(2020, 0, 1, 7, 8);
            String five = fields(c);
            c.set(2021, 1, 2, 3, 4, 5);
            return five + " | " + fields(c);
        });
        show("strict errors", () -> {
            StringBuilder s = new StringBuilder();
            for (int[] date : new int[][] {{2024, 1, 30}, {2024, 12, 1}, {1582, 9, 10}, {1582, 9, 4}, {1582, 9, 15}, {0, 0, 1}}) {
                GregorianCalendar c = calendar("UTC", 1, 1, 0);
                c.setLenient(false);
                c.clear();
                c.set(date[0], date[1], date[2]);
                s.append(attempt(() -> fields(c))).append(" | ");
            }
            return s;
        });
        show("thai buddhist", () -> Calendar.getInstance(Locale.of("th")).getCalendarType());
    }
}
