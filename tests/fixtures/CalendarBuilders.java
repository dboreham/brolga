import java.text.DateFormat;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TreeSet;
import java.util.TimeZone;
import java.util.function.Consumer;

/**
 * Calendar.Builder, Calendar.getAvailableCalendarTypes, GregorianCalendar.from and toZonedDateTime,
 * and DateFormat.getNumberFormat. The default time zone and locale are fixed so that a calendar
 * built without them is the same everywhere.
 */
public class CalendarBuilders {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            System.out.println(label + ": " + step.run());
        } catch (Exception e) {
            // The JDK's helpful messages for implicit null dereferences are not part of the behaviour under test.
            boolean implicit = e instanceof NullPointerException;
            System.out.println(label + ": " + e.getClass().getName() + (implicit ? "" : ": " + e.getMessage()));
        }
    }

    static String describe(Calendar c) {
        StringBuilder s = new StringBuilder();
        s.append(c.getClass().getName()).append(' ').append(c.getCalendarType());
        s.append(" zone=").append(c.getTimeZone().getID());
        s.append(" lenient=").append(c.isLenient());
        s.append(" first=").append(c.getFirstDayOfWeek()).append(" min=").append(c.getMinimalDaysInFirstWeek());
        try {
            s.append(" millis=").append(c.getTimeInMillis());
            s.append(" fields=");
            for (int f : new int[] {Calendar.ERA, Calendar.YEAR, Calendar.MONTH, Calendar.DAY_OF_MONTH, Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND, Calendar.DAY_OF_WEEK, Calendar.WEEK_OF_YEAR}) {
                s.append(c.get(f)).append(',');
            }
        } catch (IllegalArgumentException e) {
            s.append(" invalid: ").append(e.getMessage());
        }
        if (c instanceof GregorianCalendar g) {
            s.append(" change=").append(g.getGregorianChange().getTime());
        }
        return s.toString();
    }

    /** Which fields a built calendar has set; asked before anything makes it compute. */
    static String built(Calendar.Builder b) {
        Calendar c = b.build();
        StringBuilder s = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(c.isSet(f) ? '1' : '0');
        }
        return s.append(' ').append(describe(c)).append(" offsets=").append(c.get(Calendar.ZONE_OFFSET))
                .append(',').append(c.get(Calendar.DST_OFFSET)).toString();
    }

    /** The calls run one by one on one builder, each refusal noted, and then what it builds. */
    @SafeVarargs
    static void calls(String label, Consumer<Calendar.Builder>... steps) {
        Calendar.Builder b = new Calendar.Builder();
        StringBuilder s = new StringBuilder(label).append(':');
        for (Consumer<Calendar.Builder> step : steps) {
            try {
                step.accept(b);
                s.append(" ok");
            } catch (Exception e) {
                s.append(" refused ").append(e.getClass().getName())
                        .append(e instanceof NullPointerException ? "" : " " + e.getMessage());
            }
        }
        System.out.println(s);
        show(label + " built", () -> built(b));
    }

    static void builderState() {
        // What is set and what is not after build().
        calls("nothing");
        calls("no pairs", b -> b.setFields());
        calls("one field", b -> b.set(Calendar.MINUTE, 5));
        calls("an instant", b -> b.setInstant(1_234_567L));

        // A field set again counts as set last, with its new value.
        calls("day of year again", b -> b.set(Calendar.DAY_OF_YEAR, 100).set(Calendar.DAY_OF_MONTH, 5).set(Calendar.DAY_OF_YEAR, 101));
        calls("day of month again", b -> b.set(Calendar.DAY_OF_MONTH, 5).set(Calendar.DAY_OF_YEAR, 100).set(Calendar.DAY_OF_MONTH, 5));
        calls("hour of day again", b -> b.setFields(Calendar.HOUR_OF_DAY, 1, Calendar.AM_PM, 1, Calendar.HOUR, 2, Calendar.HOUR_OF_DAY, 3));
        calls("week of year again", b -> b.setFields(Calendar.YEAR, 2024, Calendar.WEEK_OF_YEAR, 20, Calendar.DAY_OF_WEEK, 4, Calendar.WEEK_OF_MONTH, 2, Calendar.WEEK_OF_YEAR, 21));
        calls("set very often", b -> {
            for (int i = 0; i < 100_000; i++) {
                b.set(Calendar.DAY_OF_YEAR, 1 + i % 300).set(Calendar.DAY_OF_MONTH, 1 + i % 28).set(Calendar.MINUTE, i % 60);
            }
        });
        int[] pairs = {Calendar.YEAR, 2000};
        calls("pairs changed afterwards", b -> b.setFields(pairs), b -> pairs[1] = 1999);
        show("set after build outranks the builder", () -> {
            Calendar c = new Calendar.Builder().set(Calendar.YEAR, 2001).set(Calendar.DAY_OF_YEAR, 100).build();
            c.set(Calendar.MONTH, Calendar.JUNE);
            return describe(c);
        });

        // Which refusal comes first, and what a refused call leaves behind.
        calls("instant, wrong field", b -> b.setInstant(5), b -> b.set(-1, 1), b -> b.set(17, 1), b -> b.set(Calendar.YEAR, 1));
        calls("instant, setFields", b -> b.setInstant(5), b -> b.setFields(Calendar.YEAR), b -> b.setFields(99, 1), b -> b.setFields(), b -> b.setDate(2000, 0, 1));
        calls("wrong field, instant", b -> b.set(99, 1), b -> b.setInstant(5));
        calls("odd pairs, instant", b -> b.setFields(Calendar.YEAR, 2000, Calendar.MONTH), b -> b.setInstant(5));
        calls("no pairs, instant", b -> b.setFields(), b -> b.setInstant(5));
        calls("first pair wrong, instant", b -> b.setFields(-1, 1), b -> b.setInstant(5));
        calls("third pair wrong", b -> b.setFields(Calendar.YEAR, 2000, Calendar.HOUR_OF_DAY, 3, 99, 1, Calendar.MINUTE, 4));

        // A week date among other fields.
        calls("week date, weekday, week", b -> b.setWeekDate(2020, 10, Calendar.MONDAY).set(Calendar.DAY_OF_WEEK, Calendar.FRIDAY).set(Calendar.WEEK_OF_YEAR, 20));
        calls("week and weekday, week date", b -> b.set(Calendar.WEEK_OF_YEAR, 30).set(Calendar.DAY_OF_WEEK, 6).setWeekDate(2020, 10, 2));
        calls("year, week date", b -> b.set(Calendar.YEAR, 2024).setWeekDate(2020, 10, 2));
        calls("strict date, week date", b -> b.setLenient(false).setDate(2024, Calendar.JULY, 4).set(Calendar.DAY_OF_WEEK, Calendar.THURSDAY).setWeekDate(2020, 10, 2));
        calls("week date, day, year", b -> b.setWeekDate(2020, 10, 2).set(Calendar.DAY_OF_MONTH, 20).set(Calendar.YEAR, 2024));
        calls("week date, week of month, year", b -> b.setWeekDate(2020, 10, 2).set(Calendar.WEEK_OF_MONTH, 2).set(Calendar.YEAR, 2024));
        calls("week date, weekday, year", b -> b.setWeekDate(2020, 10, 2).set(Calendar.DAY_OF_WEEK, 6).set(Calendar.YEAR, 2024));
        calls("week date, year, week date", b -> b.setWeekDate(2020, 10, 2).set(Calendar.YEAR, 2024).setWeekDate(2021, 11, 3));
        calls("strict week date, hour 25", b -> b.setLenient(false).setWeekDate(2020, 10, 2).setTimeOfDay(25, 0, 0));
        calls("week 0", b -> b.setWeekDate(2020, 0, 2));
        calls("strict week 0", b -> b.setLenient(false).setWeekDate(2020, 0, 2));
        calls("strict week 60 replaced", b -> b.setLenient(false).setWeekDate(2020, 60, 2).set(Calendar.WEEK_OF_YEAR, 10));
        calls("strict week 53 of 2015", b -> b.setLenient(false).setCalendarType("iso8601").setWeekDate(2015, 53, Calendar.THURSDAY));
        calls("weekday 0", b -> b.setWeekDate(2020, 10, 0));
        calls("weekday 8 replaced", b -> b.setWeekDate(2020, 10, 8).set(Calendar.DAY_OF_WEEK, 3));
        calls("weekday 8, year", b -> b.setWeekDate(2020, 10, 8).set(Calendar.YEAR, 2024));
        calls("weekday set to 8", b -> b.setWeekDate(2020, 10, 2).set(Calendar.DAY_OF_WEEK, 8));

        // A week date is taken after an instant and replaces it.
        calls("instant, week date", b -> b.setInstant(3_600_005L), b -> b.setWeekDate(2020, 10, 2));
        calls("instant, week date, field", b -> b.setInstant(5), b -> b.setWeekDate(2020, 10, 2), b -> b.set(Calendar.HOUR_OF_DAY, 3));
        calls("instant, week date, instant", b -> b.setInstant(5), b -> b.setWeekDate(2020, 10, 2), b -> b.setInstant(6));
        calls("instant, week date, year", b -> b.setInstant(3_600_005L), b -> b.setWeekDate(2020, 10, 2), b -> b.set(Calendar.YEAR, 2024));

        // The other setters do not go through an overridden set().
        show("overridden set", () -> {
            StringBuilder seen = new StringBuilder("seen");
            Calendar.Builder b = new Calendar.Builder() {
                @Override
                public Calendar.Builder set(int field, int value) {
                    seen.append(' ').append(field);
                    return super.set(field, value);
                }
            };
            b.setFields(Calendar.YEAR, 2000).setDate(2001, 1, 2).setTimeOfDay(3, 4, 5).setWeekDate(2020, 10, 2);
            b.set(Calendar.MINUTE, 6);
            return seen + " | " + built(b);
        });

        // A refused build changes nothing.
        show("build, change, build", () -> {
            Calendar.Builder b = new Calendar.Builder().setLenient(false).setDate(2001, Calendar.FEBRUARY, 30);
            String first;
            try {
                first = built(b);
            } catch (IllegalArgumentException e) {
                first = e.getMessage();
            }
            String second = built(b.setLenient(true));
            String third = built(b.set(Calendar.DAY_OF_MONTH, 3).setLenient(false));
            String week = built(b.setWeekDate(2020, 10, 2));
            return first + " | " + second + " | " + third + " | " + week + " | " + built(b.set(Calendar.YEAR, 2021).setLenient(true));
        });
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
        Locale.setDefault(Locale.US);

        show("types", () -> new TreeSet<>(Calendar.getAvailableCalendarTypes()));
        show("types are unmodifiable", () -> { Calendar.getAvailableCalendarTypes().add("x"); return "added"; });
        show("types contain gregory", () -> Calendar.getAvailableCalendarTypes().contains("gregory"));
        show("types stable", () -> Calendar.getAvailableCalendarTypes().equals(Calendar.getAvailableCalendarTypes()));
        show("type of default calendar", () -> Calendar.getAvailableCalendarTypes().contains(Calendar.getInstance().getCalendarType()));

        show("empty builder", () -> describe(new Calendar.Builder().build()));
        show("instant", () -> describe(new Calendar.Builder().setInstant(1_000_000_000_000L).build()));
        show("instant date", () -> describe(new Calendar.Builder().setInstant(new Date(86_400_000L)).build()));
        show("instant null", () -> new Calendar.Builder().setInstant((Date) null));
        show("instant twice", () -> describe(new Calendar.Builder().setInstant(5).setInstant(6).build()));
        show("instant then field", () -> new Calendar.Builder().setInstant(5).set(Calendar.YEAR, 2000));
        show("field then instant", () -> new Calendar.Builder().set(Calendar.YEAR, 2000).setInstant(5));
        show("date", () -> describe(new Calendar.Builder().setDate(2013, Calendar.DECEMBER, 23).build()));
        show("date and time", () -> describe(new Calendar.Builder().setDate(2013, Calendar.DECEMBER, 23).setTimeOfDay(13, 45, 56).build()));
        show("time with millis", () -> describe(new Calendar.Builder().setTimeOfDay(1, 2, 3, 4).build()));
        show("fields", () -> describe(new Calendar.Builder().setFields(Calendar.YEAR, 2020, Calendar.MONTH, Calendar.FEBRUARY, Calendar.DAY_OF_MONTH, 29).build()));
        show("fields none", () -> describe(new Calendar.Builder().setFields().build()));
        show("fields odd", () -> new Calendar.Builder().setFields(Calendar.YEAR));
        show("fields null", () -> new Calendar.Builder().setFields((int[]) null));
        show("instant then fields none", () -> new Calendar.Builder().setInstant(0).setFields());
        show("instant then fields odd", () -> new Calendar.Builder().setInstant(0).setFields(Calendar.YEAR));
        show("instant then fields null", () -> new Calendar.Builder().setInstant(0).setFields((int[]) null));
        show("instant then fields pair", () -> new Calendar.Builder().setInstant(0).setFields(Calendar.YEAR, 2000));
        show("instant then fields field -1", () -> new Calendar.Builder().setInstant(0).setFields(-1, 1));
        show("field -1", () -> new Calendar.Builder().set(-1, 1));
        show("field 17", () -> new Calendar.Builder().set(Calendar.FIELD_COUNT, 1));
        show("field zone offset", () -> describe(new Calendar.Builder().set(Calendar.ZONE_OFFSET, 3_600_000).set(Calendar.YEAR, 2000).build()));
        show("field order year-day", () -> describe(new Calendar.Builder().set(Calendar.DAY_OF_YEAR, 100).set(Calendar.MONTH, Calendar.MARCH).set(Calendar.DAY_OF_MONTH, 5).set(Calendar.YEAR, 2001).build()));
        show("field order month-day-year", () -> describe(new Calendar.Builder().set(Calendar.MONTH, Calendar.MARCH).set(Calendar.DAY_OF_MONTH, 5).set(Calendar.DAY_OF_YEAR, 100).set(Calendar.YEAR, 2001).build()));
        show("field later overrides", () -> describe(new Calendar.Builder().set(Calendar.YEAR, 2001).set(Calendar.YEAR, 2002).build()));
        show("am pm", () -> describe(new Calendar.Builder().setDate(2000, 0, 1).set(Calendar.HOUR, 3).set(Calendar.AM_PM, Calendar.PM).build()));
        show("lenient overflow", () -> describe(new Calendar.Builder().setDate(2001, 1, 30).build()));
        show("strict overflow", () -> describe(new Calendar.Builder().setLenient(false).setDate(2001, 1, 30).build()));
        show("strict valid", () -> describe(new Calendar.Builder().setLenient(false).setDate(2000, 1, 29).build()));
        show("strict hour", () -> describe(new Calendar.Builder().setLenient(false).setTimeOfDay(25, 0, 0).build()));
        show("lenient hour", () -> describe(new Calendar.Builder().setTimeOfDay(25, 0, 0).setDate(2000, 0, 1).build()));
        show("zone", () -> describe(new Calendar.Builder().setTimeZone(TimeZone.getTimeZone("Asia/Tokyo")).setDate(2000, 0, 1).build()));
        show("zone null", () -> new Calendar.Builder().setTimeZone(null));
        show("zone and instant", () -> describe(new Calendar.Builder().setTimeZone(TimeZone.getTimeZone("Asia/Kolkata")).setInstant(0).build()));
        show("locale null", () -> new Calendar.Builder().setLocale(null));
        show("locale france", () -> describe(new Calendar.Builder().setLocale(Locale.FRANCE).setDate(2000, 0, 1).build()));
        show("locale germany", () -> describe(new Calendar.Builder().setLocale(Locale.GERMANY).setDate(2000, 0, 1).build()));
        show("locale US", () -> describe(new Calendar.Builder().setLocale(Locale.US).setDate(2000, 0, 1).build()));
        show("locale ROOT", () -> describe(new Calendar.Builder().setLocale(Locale.ROOT).setDate(2000, 0, 1).build()));
        show("locale Saudi", () -> describe(new Calendar.Builder().setLocale(Locale.forLanguageTag("ar-SA")).setDate(2000, 0, 1).build()));
        show("week definition", () -> describe(new Calendar.Builder().setWeekDefinition(Calendar.MONDAY, 4).setDate(2000, 0, 1).build()));
        show("week definition beats locale", () -> describe(new Calendar.Builder().setLocale(Locale.FRANCE).setWeekDefinition(Calendar.SATURDAY, 7).setDate(2000, 0, 1).build()));
        show("week definition bad first", () -> new Calendar.Builder().setWeekDefinition(0, 4));
        show("week definition bad first 8", () -> new Calendar.Builder().setWeekDefinition(8, 4));
        show("week definition bad min", () -> new Calendar.Builder().setWeekDefinition(1, 0));
        show("week definition bad min 8", () -> new Calendar.Builder().setWeekDefinition(1, 8));
        show("week date", () -> describe(new Calendar.Builder().setWeekDate(2013, 1, Calendar.MONDAY).build()));
        show("week date iso", () -> describe(new Calendar.Builder().setCalendarType("iso8601").setWeekDate(2013, 1, Calendar.MONDAY).build()));
        show("week date then fields", () -> describe(new Calendar.Builder().setWeekDate(2013, 1, Calendar.MONDAY).set(Calendar.HOUR_OF_DAY, 5).build()));
        // A year set afterwards turns the week date back into plain fields; no other field does.
        show("week date then date", () -> describe(new Calendar.Builder().setCalendarType("iso8601").setWeekDate(2020, 1, Calendar.MONDAY).setDate(2024, Calendar.JULY, 4).build()));
        show("week date then year", () -> describe(new Calendar.Builder().setWeekDate(2013, 10, Calendar.MONDAY).set(Calendar.YEAR, 2024).set(Calendar.MONTH, Calendar.JULY).build()));
        show("week date then month and day", () -> describe(new Calendar.Builder().setWeekDate(2013, 10, Calendar.MONDAY).set(Calendar.MONTH, Calendar.JULY).set(Calendar.DAY_OF_MONTH, 4).build()));
        show("week date then week and weekday", () -> describe(new Calendar.Builder().setWeekDate(2013, 10, Calendar.MONDAY).set(Calendar.WEEK_OF_YEAR, 20).set(Calendar.DAY_OF_WEEK, Calendar.FRIDAY).build()));
        show("week date, date, week date", () -> describe(new Calendar.Builder().setWeekDate(2013, 1, Calendar.MONDAY).setDate(2024, Calendar.JULY, 4).setWeekDate(2014, 10, Calendar.TUESDAY).build()));
        show("strict week date then date", () -> describe(new Calendar.Builder().setLenient(false).setWeekDate(2013, 60, Calendar.MONDAY).setDate(2024, Calendar.JULY, 4).build()));
        show("week date strict bad", () -> describe(new Calendar.Builder().setLenient(false).setWeekDate(2013, 60, Calendar.MONDAY).build()));
        show("week date and instant", () -> describe(new Calendar.Builder().setWeekDate(2013, 1, Calendar.MONDAY).setInstant(0).build()));
        show("instant and week date", () -> describe(new Calendar.Builder().setInstant(0).setWeekDate(2013, 1, Calendar.MONDAY).build()));
        for (String type : new String[] {"gregory", "gregorian", "iso8601", "GREGORY", "Gregory", "islamic", "coptic", "", "nonsense", "roc", "hebrew", "indian"}) {
            show("type " + type, () -> describe(new Calendar.Builder().setCalendarType(type).setDate(2000, 0, 1).build()));
        }
        show("type null", () -> new Calendar.Builder().setCalendarType(null));
        show("type twice same", () -> describe(new Calendar.Builder().setCalendarType("gregory").setCalendarType("gregory").build()));
        show("type twice other", () -> new Calendar.Builder().setCalendarType("gregory").setCalendarType("iso8601"));
        show("type twice alias", () -> { new Calendar.Builder().setCalendarType("gregory").setCalendarType("gregorian"); return "ok"; });
        show("type and locale", () -> describe(new Calendar.Builder().setCalendarType("iso8601").setLocale(Locale.US).setDate(2000, 0, 1).build()));
        show("iso8601 weeks", () -> describe(new Calendar.Builder().setCalendarType("iso8601").setDate(2000, 0, 1).build()));
        show("iso8601 year 1000", () -> describe(new Calendar.Builder().setCalendarType("iso8601").setDate(1000, 0, 1).build()));
        show("gregory year 1000", () -> describe(new Calendar.Builder().setDate(1000, 0, 1).build()));
        show("iso8601 and week definition", () -> describe(new Calendar.Builder().setCalendarType("iso8601").setWeekDefinition(Calendar.SUNDAY, 1).setDate(2000, 0, 1).build()));
        show("builder reused", () -> {
            Calendar.Builder b = new Calendar.Builder().setDate(2000, 0, 1);
            Calendar one = b.build();
            Calendar two = b.setTimeOfDay(5, 0, 0).build();
            return describe(one) + " | " + describe(two) + " | " + (one != two);
        });
        show("built calendar is independent", () -> {
            Calendar.Builder b = new Calendar.Builder().setDate(2000, 0, 1);
            Calendar one = b.build();
            one.set(Calendar.YEAR, 1999);
            return describe(b.build());
        });
        show("get after build keeps fields unset", () -> {
            Calendar c = new Calendar.Builder().setDate(2000, 5, 15).build();
            return c.isSet(Calendar.YEAR) + " " + c.isSet(Calendar.HOUR_OF_DAY) + " " + c.isSet(Calendar.DAY_OF_WEEK);
        });
        show("set on built", () -> {
            Calendar c = new Calendar.Builder().setDate(2000, 5, 15).build();
            c.set(Calendar.HOUR_OF_DAY, 7);
            return describe(c);
        });

        builderState();

        // GregorianCalendar.from and toZonedDateTime.
        ZonedDateTime tokyo = ZonedDateTime.of(2024, 3, 10, 12, 30, 15, 123_000_000, ZoneId.of("Asia/Tokyo"));
        show("from", () -> describe(GregorianCalendar.from(tokyo)));
        show("from offset", () -> describe(GregorianCalendar.from(ZonedDateTime.of(2024, 3, 10, 12, 30, 15, 0, ZoneOffset.ofHoursMinutes(5, 30)))));
        show("from utc", () -> describe(GregorianCalendar.from(ZonedDateTime.of(2024, 3, 10, 12, 30, 15, 0, ZoneOffset.UTC))));
        show("from region", () -> describe(GregorianCalendar.from(ZonedDateTime.of(1500, 3, 10, 12, 30, 15, 0, ZoneId.of("Europe/Paris")))));
        show("from negative year", () -> describe(GregorianCalendar.from(ZonedDateTime.of(-200, 3, 10, 12, 30, 15, 0, ZoneOffset.UTC))));
        show("from nanos", () -> GregorianCalendar.from(ZonedDateTime.of(2024, 3, 10, 12, 30, 15, 999_999_999, ZoneOffset.UTC)).get(Calendar.MILLISECOND));
        show("from before epoch", () -> GregorianCalendar.from(ZonedDateTime.of(1969, 12, 31, 23, 59, 59, 999_000_000, ZoneOffset.UTC)).getTimeInMillis());
        show("from null", () -> GregorianCalendar.from(null));
        show("from overflow", () -> GregorianCalendar.from(ZonedDateTime.of(300_000_000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)));
        show("from far past", () -> describe(GregorianCalendar.from(ZonedDateTime.of(-290_000_000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC))));
        for (long millis : new long[] {Long.MIN_VALUE, Long.MIN_VALUE + 807, Long.MIN_VALUE + 808, Long.MIN_VALUE + 809, Long.MAX_VALUE}) {
            show("from boundary " + millis, () -> {
                try {
                    return GregorianCalendar.from(ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), ZoneOffset.UTC)).getTimeInMillis();
                } catch (IllegalArgumentException e) {
                    return e.getClass().getName() + " cause=" + (e.getCause() == null ? "none" : e.getCause().getClass().getName() + ": " + e.getCause().getMessage());
                }
            });
        }
        show("from boundary fraction", () -> GregorianCalendar.from(ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(Math.floorDiv(Long.MIN_VALUE, 1000L), 807_999_999), ZoneOffset.UTC)));
        show("from is lenient and iso", () -> {
            GregorianCalendar c = GregorianCalendar.from(tokyo);
            return c.isLenient() + " " + c.getFirstDayOfWeek() + " " + c.getMinimalDaysInFirstWeek() + " " + c.getGregorianChange().getTime() + " " + c.isWeekDateSupported();
        });
        show("from then set", () -> {
            GregorianCalendar c = GregorianCalendar.from(tokyo);
            c.set(Calendar.MONTH, Calendar.JANUARY);
            return describe(c);
        });
        show("to zoned", () -> new GregorianCalendar(2024, Calendar.MARCH, 10, 12, 30, 15).toZonedDateTime());
        show("to zoned zone", () -> { GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("Asia/Kolkata")); c.setTimeInMillis(0); return c.toZonedDateTime(); });
        show("to zoned custom", () -> { GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("GMT+05:30")); c.setTimeInMillis(1_000_000_000_000L); return c.toZonedDateTime(); });
        show("to zoned short id", () -> { GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("PST")); c.setTimeInMillis(1_000_000_000_000L); return c.toZonedDateTime(); });
        show("to zoned julian", () -> { GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC")); c.set(1500, 0, 1, 0, 0, 0); c.set(Calendar.MILLISECOND, 0); return c.toZonedDateTime(); });
        show("to zoned negative", () -> { GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC")); c.setTimeInMillis(-62_000_000_000_000L); return c.toZonedDateTime(); });
        show("to zoned simple zone", () -> { GregorianCalendar c = new GregorianCalendar(new java.util.SimpleTimeZone(3_600_000, "Fake")); c.setTimeInMillis(0); return c.toZonedDateTime(); });
        show("round trip", () -> {
            GregorianCalendar c = GregorianCalendar.from(tokyo);
            return c.toZonedDateTime().equals(tokyo.withNano(123_000_000)) + " " + c.toZonedDateTime();
        });
        show("round trip utc", () -> {
            ZonedDateTime z = ZonedDateTime.of(1969, 7, 20, 20, 17, 40, 0, ZoneOffset.UTC);
            return GregorianCalendar.from(z).toZonedDateTime().equals(z);
        });

        // DateFormat.getNumberFormat.
        DateFormat us = DateFormat.getDateInstance(DateFormat.LONG, Locale.US);
        show("number format", () -> { NumberFormat n = us.getNumberFormat(); return n.getClass().getName() + " " + n.isGroupingUsed() + " " + n.isParseIntegerOnly() + " " + n.getMaximumFractionDigits() + " " + n.getMinimumIntegerDigits() + " " + n.getMaximumIntegerDigits() + " " + n.format(1234567); });
        show("number format simple", () -> { NumberFormat n = new SimpleDateFormat("yyyy-MM-dd", Locale.US).getNumberFormat(); return n.getClass().getName() + " " + n.isGroupingUsed() + " " + n.isParseIntegerOnly() + " " + n.format(1234567) + " " + n.format(-3); });
        show("number format shared", () -> { SimpleDateFormat f = new SimpleDateFormat("yyyy"); return f.getNumberFormat() == f.getNumberFormat(); });
        show("number format clone", () -> { SimpleDateFormat f = new SimpleDateFormat("yyyy"); SimpleDateFormat g = (SimpleDateFormat) f.clone(); return (f.getNumberFormat() != g.getNumberFormat()) + " " + f.getNumberFormat().equals(g.getNumberFormat()); });
        show("set the same number format", () -> {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            NumberFormat n = f.getNumberFormat();
            f.setNumberFormat(n);
            return (f.getNumberFormat() == n) + " " + f.format(new Date(0));
        });
        show("number format min digits", () -> {
            SimpleDateFormat f = new SimpleDateFormat("d", Locale.US);
            return f.format(new Date(0));
        });
    }
}
