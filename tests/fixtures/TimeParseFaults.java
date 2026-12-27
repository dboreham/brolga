import java.text.ParsePosition;
import java.time.format.*;
import java.time.temporal.*;
import java.time.temporal.ChronoField;
import java.util.*;
import java.util.function.Consumer;
import static java.time.temporal.ChronoField.*;

// Where a parse fails and what it says: fraction digits beside numbers, several invalid time fields,
// a day period against the hour, quarter names, and zone offsets past 18 hours.
public class TimeParseFaults {
    static final class Fractions {
      static String read(DateTimeFormatter f, String t) {
        ParsePosition p = new ParsePosition(0);
        try { TemporalAccessor a = f.parseUnresolved(t, p); if (p.getErrorIndex() >= 0) return "E" + p.getErrorIndex();
          String s = p.getIndex() + ""; for (ChronoField c : new ChronoField[] {ChronoField.YEAR, ChronoField.HOUR_OF_DAY, ChronoField.SECOND_OF_MINUTE, ChronoField.NANO_OF_SECOND}) s += "," + (a.isSupported(c) ? a.getLong(c) : "-"); return s; }
        catch (Exception e) { return e.getClass().getSimpleName(); }
      }
      static Consumer<DateTimeFormatterBuilder> frac(int min, int max, boolean dp) { return b -> b.appendFraction(ChronoField.NANO_OF_SECOND, min, max, dp); }
      static void run(String[] x) {
        Map<String, Consumer<DateTimeFormatterBuilder>> pre = new LinkedHashMap<>(), post = new LinkedHashMap<>(), mid = new LinkedHashMap<>();
        pre.put("-", b -> {}); pre.put("var", b -> b.appendValue(ChronoField.YEAR)); pre.put("H2", b -> b.appendValue(ChronoField.HOUR_OF_DAY, 2));
        pre.put("H12", b -> b.appendValue(ChronoField.HOUR_OF_DAY, 1, 2, SignStyle.NOT_NEGATIVE)); pre.put("varlit", b -> b.appendValue(ChronoField.YEAR).appendLiteral('.'));
        pre.put("frac22", frac(2, 2, false)); pre.put("red", b -> b.appendValueReduced(ChronoField.YEAR, 2, 2, 2000));
        post.put("-", b -> {}); post.put("s2", b -> b.appendValue(ChronoField.SECOND_OF_MINUTE, 2)); post.put("frac22", frac(2, 2, false));
        post.put("var", b -> b.appendValue(ChronoField.YEAR)); post.put("lit", b -> b.appendLiteral('x')); post.put("s2s2", b -> b.appendValue(ChronoField.SECOND_OF_MINUTE, 2).appendValue(ChronoField.HOUR_OF_DAY, 2));
        mid.put("f33", frac(3, 3, false)); mid.put("f11", frac(1, 1, false)); mid.put("f13", frac(1, 3, false)); mid.put("f03", frac(0, 3, false)); mid.put("f33.", frac(3, 3, true)); mid.put("f03.", frac(0, 3, true)); mid.put("f23.", frac(2, 3, true));
        String[] texts = {"", "1", "12", "123", "1234", "12345", "123456", "1234567", "12345678", "1234567890", "12x", "1x3", "x", ".", ".1", ".12", ".123", ".1234", ".x", "1.23", "12.345", "123x", "-12", "+12", "12-3", "1234x56", "2024.12345"};
        for (var m : mid.entrySet()) for (var a : pre.entrySet()) for (var z : post.entrySet()) for (int mode = 0; mode < 3; mode++) {
          DateTimeFormatterBuilder b = new DateTimeFormatterBuilder(); if (mode == 1) b.parseLenient();
          a.getValue().accept(b); if (mode == 2) b.parseLenient(); m.getValue().accept(b); z.getValue().accept(b);
          DateTimeFormatter f = b.toFormatter();
          StringBuilder s = new StringBuilder(m.getKey() + " " + a.getKey() + " " + z.getKey() + " " + mode + " " + f);
          for (String t : texts) s.append(' ').append(t).append('>').append(read(f, t));
          System.out.println(s);
        }
      }
    }

    static final class FieldOrder {
      static void run(String[] x) {
        ChronoField[] F = {HOUR_OF_DAY, MINUTE_OF_HOUR, SECOND_OF_MINUTE, NANO_OF_SECOND};
        for (ResolverStyle st : ResolverStyle.values()) for (int present = 1; present < 16; present++) for (int bad = 0; bad < 16; bad++) for (int period = 0; period < 2; period++) for (int badVal : new int[] {94, 24}) {
          if ((bad & present) != bad) continue;
          // Left out: with no hour, a JVM names the minute or the second from run to run.
          if ((present & 1) == 0 && (bad & 6) == 6) continue;
          // Left out: with a nanosecond the day period is still checked, as documented; a JVM skips it.
          if (present == 15 && period == 1 && st != ResolverStyle.LENIENT) continue;
          var b = new DateTimeFormatterBuilder(); StringBuilder t = new StringBuilder();
          for (int i = 0; i < 4; i++) if ((present >> i & 1) != 0) { b.appendValue(F[i], 1, 10, SignStyle.NORMAL).appendLiteral(' ');
            long v = (bad >> i & 1) != 0 ? (i == 3 ? 2_000_000_000L : badVal) : (i == 0 ? 13 : 5); t.append(v).append(' '); }
          if (period == 1) { b.appendPattern("B"); t.append("in the morning"); }
          var f = b.toFormatter(java.util.Locale.US).withResolverStyle(st);
          String r; try { r = java.util.Objects.toString(f.parse(t.toString())); r = r.replaceAll("\\{[^}]*\\}", "{}"); } catch (DateTimeParseException e) { r = e.getMessage(); }
          System.out.println(st + " " + present + " " + bad + " " + period + " " + t + " | " + r);
        }
      }
    }

    static final class DayPeriods {
      static void run(String[] x) {
        var h = new DateTimeFormatterBuilder().appendValue(HOUR_OF_DAY, 1, 3, SignStyle.NORMAL).appendLiteral(' ').appendPattern("B").toFormatter(java.util.Locale.US);
        var m = new DateTimeFormatterBuilder().appendValue(HOUR_OF_DAY, 1, 3, SignStyle.NORMAL).appendLiteral(':').appendValue(MINUTE_OF_HOUR, 1, 3, SignStyle.NORMAL).appendLiteral(' ').appendPattern("B").toFormatter(java.util.Locale.US);
        for (ResolverStyle st : ResolverStyle.values()) for (String p : new String[] {"at night", "midnight", "noon", "in the morning", "in the evening"}) for (int hod : new int[] {-1, 0, 3, 6, 11, 12, 13, 21, 23, 24, 25, 30, 94}) {
          System.out.println(st + " " + hod + " " + p + " | " + run(h.withResolverStyle(st), hod + " " + p));
          for (int min : new int[] {-1, 0, 1, 60, 94}) System.out.println(st + " " + hod + ":" + min + " " + p + " | " + run(m.withResolverStyle(st), hod + ":" + min + " " + p));
        }
      }
      static String run(DateTimeFormatter f, String t) { try { var a = f.parse(t); return a.query(java.time.temporal.TemporalQueries.localTime()) + " " + a.query(DateTimeFormatter.parsedExcessDays()); } catch (DateTimeParseException e) { return e.getMessage(); } }
    }

    static final class LargeFields {
      static void run(String[] x) {
        var m = new DateTimeFormatterBuilder().appendValue(HOUR_OF_DAY, 1, 19, SignStyle.NORMAL).appendLiteral(':').appendValue(MINUTE_OF_HOUR, 1, 19, SignStyle.NORMAL).appendLiteral(' ').appendPattern("B").toFormatter(java.util.Locale.US);
        for (ResolverStyle st : ResolverStyle.values()) for (String p : new String[] {"at night", "midnight", "in the morning"}) for (String h : new String[] {"9223372036854775807", "-9223372036854775808", "153722867280912931", "307445734561825861", "13"}) for (String min : new String[] {"0", "9223372036854775807", "-9223372036854775808"}) {
          try { var a = m.withResolverStyle(st).parse(h + ":" + min + " " + p); System.out.println(a.query(java.time.temporal.TemporalQueries.localTime())); } catch (Exception e) { System.out.println(e.getMessage()); }
        }
      }
    }

    static final class Quarters {
      static void run(String[] x) {
        for (Locale l : new Locale[] {Locale.US, Locale.UK, Locale.ROOT}) for (boolean len : new boolean[] {false, true}) for (TextStyle s : TextStyle.values()) {
          var b = new DateTimeFormatterBuilder(); if (len) b.parseLenient(); var f = b.appendText(IsoFields.QUARTER_OF_YEAR, s).toFormatter(l);
          StringBuilder o = new StringBuilder("[" + l + "] " + len + " " + s + " =" + f.format(java.time.LocalDate.of(2024, 11, 1)));
          for (String t : new String[] {"1", "4", "5", "01", "04", "10", "0", "Q1", "q1", "1st quarter", "2nd quarterx", "Q5", "x", "-1", "19st"}) {
            ParsePosition p = new ParsePosition(0);
            try { var a = f.parseUnresolved(t, p); o.append(" " + t + ">" + (p.getErrorIndex() >= 0 ? "E" + p.getErrorIndex() : p.getIndex() + "=" + a.getLong(IsoFields.QUARTER_OF_YEAR))); } catch (Exception e) { o.append(" " + t + ">" + e.getClass().getSimpleName()); }
          }
          System.out.println(o);
        }
      }
    }

    static final class ZoneRanges {
      static void run(String[] x) {
        for (boolean len : new boolean[] {false, true}) for (String p : new String[] {"VV", "z"}) {
          var b = new DateTimeFormatterBuilder(); if (len) b.parseLenient(); var f = b.appendLiteral("ab").appendPattern(p).toFormatter(java.util.Locale.US);
          for (String pre : new String[] {"", "GMT", "UTC", "UT"}) for (String o : new String[] {"+18", "+18:00", "-18:00", "+18:01", "-18:00:01", "+19", "+19:00", "+20", "-2024", "+23:59", "+24", "+24:00", "+60", "+99"}) {
            ParsePosition q = new ParsePosition(0); String t = "ab" + pre + o;
            try { var a = f.parseUnresolved(t, q); System.out.println(len + p + " " + t + " " + (q.getErrorIndex() >= 0 ? "E" + q.getErrorIndex() : q.getIndex() + " " + a.query(java.time.temporal.TemporalQueries.zoneId()))); }
            catch (Exception e) { System.out.println(len + p + " " + t + " " + e.getClass().getSimpleName() + " " + e.getMessage()); }
          }
        }
      }
    }

    public static void main(String[] args) {
        Fractions.run(args);
        FieldOrder.run(args);
        DayPeriods.run(args);
        LargeFields.run(args);
        Quarters.run(args);
        ZoneRanges.run(args);
    }
}
