import java.util.*;
import java.time.*;
import java.time.chrono.*;
import java.time.temporal.*;
import static java.time.temporal.ChronoField.*;

// Every %t and %T conversion for every kind of argument, with flags, errors, locales, zones,
// extreme values and user subclasses that report what is asked of them.
public class FormatDates {
    static final String SUFFIXES = "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc";

    static String f(Locale l, String fmt, Object... a) {
        try {
            return String.format(l, fmt, a);
        } catch (Exception e) {
            return "!" + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    static void all(String name, Object arg) {
        System.out.println("== " + name);
        for (int i = 0; i < SUFFIXES.length(); i++) {
            char c = SUFFIXES.charAt(i);
            System.out.println(c + " [" + f(Locale.US, "%t" + c, arg) + "] [" + f(Locale.US, "%T" + c, arg) + "]");
        }
    }

    static final class Only implements TemporalAccessor {
        final Map<TemporalField, Long> m = new HashMap<>();
        ZoneId zone;
        ZoneOffset offset;
        Instant ignored;
        boolean log;
        public boolean isSupported(TemporalField f) {
            if (log) System.out.println("  isSupported " + f);
            return m.containsKey(f);
        }
        public long getLong(TemporalField f) {
            if (log) System.out.println("  getLong " + f);
            Long v = m.get(f);
            if (v == null) throw new UnsupportedTemporalTypeException("no " + f);
            return v;
        }
        @SuppressWarnings("unchecked")
        public <R> R query(TemporalQuery<R> q) {
            if (log) System.out.println("  query " + name(q));
            if (q == TemporalQueries.zone() || q == TemporalQueries.zoneId()) return (R) zone;
            if (q == TemporalQueries.offset()) return (R) offset;
            return TemporalAccessor.super.query(q);
        }
        static String name(TemporalQuery<?> q) {
            return q == TemporalQueries.zone() ? "zone" : q == TemporalQueries.zoneId() ? "zoneId"
                    : q == TemporalQueries.offset() ? "offset" : q == TemporalQueries.localDate() ? "localDate"
                    : q == TemporalQueries.localTime() ? "localTime" : q == TemporalQueries.chronology() ? "chrono"
                    : q == TemporalQueries.precision() ? "precision" : "other";
        }
    }

    static final class Cal extends GregorianCalendar {
        Cal() { super(TimeZone.getTimeZone("UTC"), Locale.US); setTimeInMillis(0); }
        public int get(int field) { System.out.println("  get " + field); return super.get(field); }
        public void setLenient(boolean lenient) {
            System.out.println("  setLenient " + lenient);
            super.setLenient(lenient);
        }

        public Object clone() { System.out.println("  clone"); return super.clone(); }
    }

    static final class Dt extends Date {
        public long getTime() { System.out.println("  getTime"); return 86_400_000L; }
    }

    static final class T implements TemporalAccessor {
        final Map<TemporalField, Long> m = new HashMap<>();
        ZoneId zone; ZoneOffset offset; Object chrono; boolean log;
        public boolean isSupported(TemporalField f) { if (log) System.out.print(" is:" + f); return m.containsKey(f); }
        public long getLong(TemporalField f) {
            if (log) System.out.print(" get:" + f);
            Long v = m.get(f);
            if (v == null) throw new UnsupportedTemporalTypeException("no " + f);
            return v;
        }
        @SuppressWarnings("unchecked")
        public <R> R query(TemporalQuery<R> q) {
            String n = q == TemporalQueries.zone() ? "zone" : q == TemporalQueries.zoneId() ? "zoneId" : q == TemporalQueries.offset() ? "offset"
                    : q == TemporalQueries.chronology() ? "chrono" : "other";
            if (log) System.out.print(" query:" + n);
            if (n.equals("zone")) return (R) (zone != null ? zone : offset);
            if (n.equals("zoneId")) return (R) zone;
            if (n.equals("offset")) return (R) offset;
            if (n.equals("chrono")) return (R) chrono;
            return null;
        }
    }
    static final class Fixed extends GregorianCalendar {
        int value;
        Fixed(int v) { super(TimeZone.getTimeZone("UTC"), Locale.US); setTimeInMillis(0); value = v; }
        public int get(int field) { return value; }
    }
    static void category() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
        long ms = 1_798_203_045_006L; // 2026-12-25
        all("Long", ms);
        all("Long summer", 1_782_000_000_000L);
        all("Date", new Date(ms));
        GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("Europe/Paris"), Locale.FRANCE);
        cal.setTimeInMillis(ms);
        all("Calendar Paris", cal);
        ZonedDateTime z = ZonedDateTime.of(2026, 7, 5, 4, 7, 9, 12_345_678, ZoneId.of("Europe/London"));
        all("ZonedDateTime", z);
        all("OffsetDateTime", z.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.ofHoursMinutesSeconds(-3, -30, -15)));
        all("OffsetTime", OffsetTime.of(13, 5, 0, 0, ZoneOffset.UTC));
        all("LocalDateTime", z.toLocalDateTime());
        all("LocalDate", z.toLocalDate());
        all("LocalTime", z.toLocalTime());
        all("Instant", z.toInstant());
        all("Year", Year.of(2026));
        all("YearMonth", YearMonth.of(2026, 2));
        all("MonthDay", MonthDay.of(2, 29));
        all("Month", Month.MARCH);
        all("DayOfWeek", DayOfWeek.TUESDAY);
        all("ZoneOffset", ZoneOffset.ofHours(5));
        all("ThaiBuddhistDate", ThaiBuddhistDate.from(z));
        all("JapaneseDate", JapaneseDate.from(z));
        all("MinguoDate", MinguoDate.of(-3, 2, 1));
        all("null", null);
        for (Object o : new Object[] {1, "x", (short) 1, 1.0, 'c', true, new Object[0].length, ZoneId.of("UTC"), Duration.ZERO, Period.ZERO}) {
            System.out.println("wrong " + o.getClass().getName() + " " + f(Locale.US, "%tY", o) + " | " + f(Locale.US, "%TF", o));
        }
        System.out.println("-- flags");
        LocalDate d = LocalDate.of(2026, 12, 25);
        for (String s : new String[] {"%tF", "%TB", "%12tF|", "%-12tF|", "%-tF", "%.2tF", "%12.2tF", "%#tF", "%+tF", "% tF",
                "%0tF", "%012tF", "%,tF", "%(tF", "%--tF", "%-#tF", "%#+tF", "%.1$tF", "%0$tF", "%1$tF %<tY", "%<tF", "%2$tF", "%tF %tF",
                "%t", "%T", "%tq", "%tE", "%t%", "%t1", "%t ", "%#tq", "%.2tq", "%99999999999tF", "%.99999999999tF",
                "%1$-10tB|", "%-<10tF|", "%tF%", "%t-F", "%#<tF", "%<#tF", "%0-5tF", "%+ 5tF", "%3$tq"}) {
            System.out.println(s + " => " + f(Locale.US, s, d));
            System.out.println(s + " (null) => " + f(Locale.US, s, (Object) null));
            System.out.println(s + " (int) => " + f(Locale.US, s, 5));
            System.out.println(s + " (none) => " + f(Locale.US, s));
        }
        System.out.println("-- order of errors");
        System.out.println(f(Locale.US, "%tH", d));
        System.out.println(f(Locale.US, "%#tH", 5));
        System.out.println(f(Locale.US, "%tq", 5));
        System.out.println(f(Locale.US, "%tq", (Object) null));
        System.out.println(f(Locale.US, "%tc", LocalDateTime.of(2026, 1, 1, 0, 0)));
        System.out.println(f(Locale.US, "%10tc|", LocalDateTime.of(2026, 1, 1, 0, 0)));
        locales(z, cal);
        System.out.println("-- zones");
        for (String id : new String[] {"UTC", "GMT", "Asia/Kolkata", "Australia/Lord_Howe", "GMT+05:30", "EST", "Europe/Dublin", "Etc/GMT+3", "America/Sao_Paulo"}) {
            TimeZone.setDefault(TimeZone.getTimeZone(id));
            System.out.println(id + ": " + f(Locale.US, "%1$tc %1$tz %1$tZ", ms) + " | " + f(Locale.US, "%1$tc %1$tz", 1_782_000_000_000L)
                    + " | " + f(Locale.US, "%1$tc %1$tz", -5_000_000_000_000L));
        }
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        for (ZoneId id : new ZoneId[] {ZoneId.of("Z"), ZoneId.of("UTC"), ZoneId.of("GMT"), ZoneId.of("UT"), ZoneId.of("GMT+2"), ZoneId.of("UTC-03:30"),
                ZoneId.of("+05:45"), ZoneId.of("Europe/Paris"), ZoneId.of("Etc/GMT+3"), ZoneId.of("Asia/Tokyo"), ZoneId.of("Australia/Lord_Howe")}) {
            ZonedDateTime t = ZonedDateTime.of(2026, 1, 5, 4, 7, 9, 0, id);
            System.out.println(id + ": " + f(Locale.US, "%1$tz %1$tZ | %2$tZ", t, t.plusMonths(6)));
        }
        System.out.println("-- extremes");
        for (Object o : new Object[] {Long.MIN_VALUE, Long.MAX_VALUE, -1L, -62_200_000_000_000L, -12_220_000_000_000L,
                new Date(Long.MIN_VALUE), new Date(-62_200_000_000_000L), LocalDate.MIN, LocalDate.MAX, LocalDate.of(0, 1, 1),
                LocalDate.of(-1, 1, 1), LocalDate.of(-101, 3, 4), LocalDate.of(10000, 1, 1), LocalDate.of(5, 1, 1), Instant.MIN, Instant.MAX,
                LocalDateTime.of(-5, 1, 1, 0, 0).atZone(ZoneOffset.UTC), Instant.ofEpochSecond(-1, 1)}) {
            System.out.println(o.getClass().getSimpleName() + " " + (o instanceof Date dd ? dd.getTime() + "" : o.toString()) + ": "
                    + f(Locale.US, "%1$tY|%1$tC|%1$ty|%1$tF|%1$tj", o) + " || " + f(Locale.US, "%1$ts|%1$tQ", o) + " || " + f(Locale.US, "%tc", o));
        }
        System.out.println("-- user TemporalAccessor");
        for (char c : SUFFIXES.toCharArray()) {
            Only o = new Only();
            o.log = true;
            System.out.println(c + ":");
            System.out.println("  => " + f(Locale.US, "%t" + c, o));
        }
        Only full = new Only();
        for (ChronoField cf : ChronoField.values()) full.m.put(cf, 3L);
        full.zone = ZoneId.of("Europe/Paris");
        all("user all 3", full);
        full.log = true;
        System.out.println(f(Locale.US, "%tc", full));
        System.out.println(f(Locale.US, "%tZ", full));
        System.out.println(f(Locale.US, "%tz", full));
        full.log = false;
        for (long v : new long[] {-1, 0, 13, 99, 12345, Long.MAX_VALUE}) {
            for (ChronoField cf : ChronoField.values()) full.m.put(cf, v);
            System.out.println("v=" + v + " " + f(Locale.US, "%1$tH %1$tI %1$tk %1$tl %1$tM %1$tS %1$tL %1$tN %1$tY %1$ty %1$tC %1$tj %1$tm %1$td %1$te %1$ts %1$tQ", full));
            for (char c : "pBbAaz".toCharArray()) System.out.println("  " + c + " " + f(Locale.US, "%t" + c, full));
        }
        System.out.println("-- user Calendar and Date");
        for (char c : SUFFIXES.toCharArray()) {
            System.out.println(c + ":");
            System.out.println("  => " + f(Locale.US, "%t" + c, new Cal()));
        }
        System.out.println(f(Locale.US, "%tF %<ts %<tQ", new Dt()));
        GregorianCalendar bc = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        bc.clear();
        bc.set(Calendar.ERA, GregorianCalendar.BC);
        bc.set(44, 2, 15);
        System.out.println("BC " + f(Locale.US, "%1$tY|%1$tC|%1$ty|%1$tF|%1$tc", bc));
        GregorianCalendar lax = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        lax.setLenient(false);
        lax.clear();
        lax.set(2026, 12, 40);
        System.out.println("nonlenient " + f(Locale.US, "%tF", lax));
        GregorianCalendar pend = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        pend.clear();
        pend.set(2026, 12, 40);
        System.out.println("pending " + f(Locale.US, "%tF", pend) + " isSet " + pend.isSet(Calendar.DAY_OF_YEAR));
    }

    static void locales(ZonedDateTime z, Calendar cal) {
        System.out.println("-- locales");
        for (Locale l : new Locale[] {Locale.ENGLISH, Locale.US, null}) {
            System.out.println(l + ": " + f(l, "%1$tA %1$ta %1$tB %1$tb %1$th %1$tp %1$TA %1$TB %1$Tp", z));
            System.out.println(l + ": " + f(l, "%1$tY-%1$tm %1$tF %1$tD %1$tr %1$tR %1$tz %1$tZ %1$tc %1$ts %1$tQ %1$tN %1$tj %1$tC %1$ty %1$te %1$tk %1$tl", z));
            System.out.println(l + " long: " + f(l, "%tc", 0L));
            System.out.println(l + " cal: " + f(l, "%tc", cal));
        }
        System.out.println("root: " + f(Locale.ROOT, "%1$tA %1$ta %1$tB %1$tp %1$TB %1$tD %1$tr %1$tz", z));
        Object[] values = {-1L, ZonedDateTime.of(-5, 1, 2, 3, 4, 5, 6, ZoneOffset.ofHours(-5))};
        for (String tag : new String[] {"und", "en-US"}) {
            for (Object o : values) {
                StringBuilder line = new StringBuilder(tag);
                for (char c : "HIklMSLNzsQCYyjmdeDFRT".toCharArray()) {
                    line.append(' ').append(f(Locale.forLanguageTag(tag), "%t" + c, o));
                }
                System.out.println(line);
            }
        }
        Locale.setDefault(Locale.FRANCE);
        System.out.println("null locale, fr default: " + f(null, "%1$tA %1$TB %1$tp %1$tc", 0L));
        Locale.setDefault(Locale.US);
    }

    static void more() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
        ChronoField[] fields = {HOUR_OF_DAY, CLOCK_HOUR_OF_AMPM, MINUTE_OF_HOUR, SECOND_OF_MINUTE, MILLI_OF_SECOND, NANO_OF_SECOND,
            AMPM_OF_DAY, OFFSET_SECONDS, MONTH_OF_YEAR, DAY_OF_WEEK, YEAR_OF_ERA, DAY_OF_YEAR, DAY_OF_MONTH};
        String[] suffix = {"HkRT", "Ilr", "M", "S", "LN", "N", "p", "z", "Bbhm", "Aa", "CYyF", "j", "de"};
        long[] values = {Long.MIN_VALUE, -64801, -64800, -100, -1, 0, 1, 2, 7, 8, 12, 13, 23, 24, 31, 32, 59, 60, 366, 367, 999, 1000,
            64800, 64801, 999999999, 1000000000, 1000000001, 4294967297L, Long.MAX_VALUE};
        System.out.println("-- ranges");
        for (int i = 0; i < fields.length; i++) {
            for (char c : suffix[i].toCharArray()) {
                StringBuilder line = new StringBuilder(fields[i] + " " + c + ":");
                for (long v : values) {
                    T t = new T();
                    for (ChronoField cf : fields) if (cf != NANO_OF_SECOND) t.m.put(cf, 1L);
                    t.m.put(fields[i], v);
                    String s = f(Locale.US, "%t" + c, t);
                    if (!s.startsWith("!")) line.append(' ').append(v).append('=').append(s);
                    else if (!s.startsWith("!IllegalFormatConversionException")) line.append(' ').append(v).append(s);
                }
                System.out.println(line);
            }
        }
        System.out.println("-- F year");
        for (Object chrono : new Object[] {null, IsoChronology.INSTANCE, ThaiBuddhistChronology.INSTANCE}) {
            for (long[] y : new long[][] {{-5, 6}, {2026, 7}, {12345, 5}, {0, 1}, {1000000000000L, 3}}) {
                for (int which = 0; which < 3; which++) {
                    T t = new T();
                    t.chrono = chrono;
                    t.m.put(MONTH_OF_YEAR, 1L); t.m.put(DAY_OF_MONTH, 2L);
                    if (which != 1) t.m.put(YEAR, y[0]);
                    if (which != 0) t.m.put(YEAR_OF_ERA, y[1]);
                    System.out.println(chrono + " year=" + (which != 1 ? y[0] : "-") + " yoe=" + (which != 0 ? y[1] : "-") + " => " + f(Locale.US, "%tF", t));
                }
            }
        }
        System.out.println("-- call order");
        for (char c : "sQNFZzpCB".toCharArray()) {
            for (int which = 0; which < 4; which++) {
                T t = new T();
                if (which >= 1) t.m.put(INSTANT_SECONDS, -5L);
                if (which >= 2) { t.m.put(MILLI_OF_SECOND, 7L); t.m.put(YEAR_OF_ERA, 3L); t.m.put(YEAR, 3L); t.m.put(MONTH_OF_YEAR, 3L); t.m.put(DAY_OF_MONTH, 3L); t.m.put(OFFSET_SECONDS, 3600L); t.m.put(AMPM_OF_DAY, 1L); }
                if (which == 3) t.m.put(NANO_OF_SECOND, 5L);
                t.log = true;
                System.out.print(c + "/" + which + ":");
                String s = f(Locale.US, "%t" + c, t);
                System.out.println(" => " + s);
            }
        }
        System.out.println("-- zone");
        for (ZoneId z : new ZoneId[] {ZoneId.of("Europe/Paris"), ZoneOffset.ofHours(2), ZoneId.of("GMT+2")}) {
            for (int which = 0; which < 3; which++) {
                T t = new T();
                t.zone = z;
                if (which >= 1) t.m.put(INSTANT_SECONDS, 1783220829L);
                if (which >= 2) t.m.put(NANO_OF_SECOND, 1L);
                t.log = true;
                System.out.print(z + "/" + which + ":");
                String s = f(Locale.US, "%tZ", t);
                System.out.println(" => " + s);
            }
        }
        T only = new T();
        only.offset = ZoneOffset.ofHours(-7);
        System.out.println("offset only " + f(Locale.US, "%tZ", only));
        System.out.println("-- user Calendar values");
        for (int v : new int[] {-1, 0, 1, 7, 8, 11, 12, 13, 24, 99, 12345}) {
            StringBuilder line = new StringBuilder(v + ":");
            for (char c : "HIklMSLNpzBbAaCYyjmde".toCharArray()) line.append(' ').append(c).append('=').append(f(Locale.US, "%t" + c, new Fixed(v)));
            System.out.println(line.toString().replaceAll("!(\\w+Exception)[^ ]*( [^=]*?)?(?= \\w=|$)", "!$1"));
        }
        for (String s : new String[] {"%-tq", "%--tq", "%#-tq", "%#-tF", "%0$tq", "%99999999999tq", "%<tq", "%2$tq", "%-.2tF", "%.2tq"}) {
            System.out.println(s + " => " + f(Locale.US, s, 1));
        }
        for (char c : "cRTrDFHZs".toCharArray()) {
            System.out.println(c + " " + f(Locale.US, "%t" + c, "x") + " " + f(Locale.US, "%t" + c, 1));
        }
        Formatter partial = new Formatter(Locale.US);
        try {
            partial.format("ab %tF cd %tH", 0L, LocalDate.of(1, 1, 1));
        } catch (IllegalFormatException e) {
            System.out.println("[" + partial + "] " + e.getMessage());
        }
        TemporalAccessor throwing = new TemporalAccessor() {
            public boolean isSupported(TemporalField field) {
                return true;
            }

            public long getLong(TemporalField field) {
                throw new DateTimeException("boom " + field);
            }
        };
        System.out.println(f(Locale.US, "%tY", throwing));
        System.out.println(f(Locale.US, "%tZ", throwing));
        System.setProperty("user.timezone", "Asia/Kathmandu");
        TimeZone.setDefault(null);
        System.out.println("user.timezone " + f(Locale.US, "%1$tc %1$tz", 0L) + " | " + f(Locale.US, "%tc", new Date(0)));
        Number number = new java.util.concurrent.atomic.AtomicLong(1);
        System.out.println(f(Locale.US, "%tY", number));
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        category();
        more();
    }
}
