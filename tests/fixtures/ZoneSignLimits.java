import java.text.*;
import java.util.*;

// Every zone letter of SimpleDateFormat and TimeZone's names, for offsets on each side of a second,
// a minute, an hour, a day and 100 hours, with the JDK's names and with a caller's zone strings.
public class ZoneSignLimits {
    static final class Letters {
      static String run(java.util.concurrent.Callable<Object> c) { try { return String.valueOf(c.call()); } catch (Exception e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); } }
      static void run(String[] a) {
        int[] bases = {0, 1, 999, 1000, 1001, 30_000, 59_999, 60_000, 60_001, 90_000, 599_999, 600_000, 3_599_999, 3_600_000, 3_630_000, 19_800_000, 35_999_999, 36_000_000, 86_399_999, 86_400_000, 359_999_000, 360_000_000, Integer.MAX_VALUE};
        TreeSet<Integer> off = new TreeSet<>(); for (int b : bases) { off.add(b); off.add(-b); } off.add(Integer.MIN_VALUE);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        for (int ms : off) {
          TimeZone z = new SimpleTimeZone(ms, "Odd");
          System.out.println(ms + " id=" + z.getID() + " " + z);
          for (boolean d : new boolean[] {false, true}) for (int s : new int[] {TimeZone.SHORT, TimeZone.LONG}) System.out.println(ms + " name " + d + s + " " + run(() -> z.getDisplayName(d, s, Locale.US)));
          System.out.println(ms + " date " + run(() -> { TimeZone.setDefault(z); try { return new Date(0).toString(); } finally { TimeZone.setDefault(TimeZone.getTimeZone("UTC")); } }));
          for (String p : new String[] {"Z","ZZ","ZZZ","ZZZZ","ZZZZZ","X","XX","XXX","z","zz","zzz","zzzz","zzzzz"}) {
            for (Locale l : new Locale[] {Locale.US, Locale.ROOT}) {
              SimpleDateFormat f = new SimpleDateFormat(p, l); f.setTimeZone(z);
              String s = run(() -> f.format(new Date(0)));
              String back = run(() -> { SimpleDateFormat g = new SimpleDateFormat(p, l); g.setTimeZone(TimeZone.getTimeZone("UTC")); ParsePosition q = new ParsePosition(0); Date r = g.parse(s, q); return (r == null ? "err " + q.getErrorIndex() : r.getTime() + " at " + q.getIndex()) + " " + g.getTimeZone().getID(); });
              if (l == Locale.US || p.startsWith("z")) System.out.println(ms + " " + p + " " + l + " [" + s + "] " + back);
            }
          }
        }
        for (String id : new String[] {"GMT+00:00:00", "GMT-00:00", "GMT-00:00:01", "GMT-0:00:59", "GMT+00:00:30", "GMT-00:01", "GMT-23:59:59", "GMT+5:45"}) {
          TimeZone z = TimeZone.getTimeZone(id);
          System.out.println(id + " " + z.getID() + " " + z.getRawOffset() + " " + z.getDisplayName(false, 0, Locale.US) + " " + z.getDisplayName(true, 1, Locale.US));
          for (String p : new String[] {"Z","X","XX","XXX","z","zzzz"}) { SimpleDateFormat f = new SimpleDateFormat(p, Locale.US); f.setTimeZone(z); System.out.println(id + " " + p + " " + f.format(new Date(0))); }
        }
        for (String p : new String[] {"Z","X","XX","XXX","z"})
          for (String t : new String[] {"+00", "-00", "+0000", "-0000", "-00:00", "-00:01", "GMT-0:00", "GMT-00:00", "GMT-00:00:30", "GMT+00:00:01", "-000030", "+2359", "-2360", "+24", "GMT-00:01", " -0001", "Z", "z"}) {
            SimpleDateFormat f = new SimpleDateFormat(p, Locale.US); f.setTimeZone(TimeZone.getTimeZone("UTC")); ParsePosition q = new ParsePosition(0);
            System.out.println(p + " <" + t + "> " + run(() -> { Date r = f.parse(t, q); return r == null ? "err " + q.getErrorIndex() : r.getTime() + " at " + q.getIndex() + " " + f.getTimeZone().getID(); }));
          }
      }
    }

    static final class CallerNames {
      static void run(String[] a) {
        for (int ms : new int[] {-1, -999, -1000, -30_000, -59_999, -60_000, -90_000, 1, 1000, 30_000, -360_000_000, 360_000_000, Integer.MIN_VALUE, Integer.MAX_VALUE})
          for (String p : new String[] {"z", "zzzz"}) {
            DateFormatSymbols s = new DateFormatSymbols(Locale.US);
            s.setZoneStrings(new String[][] {{"Other", "a", "b", "c", "d"}});
            SimpleDateFormat f = new SimpleDateFormat(p, s); f.setTimeZone(new SimpleTimeZone(ms, "Odd"));
            System.out.println(ms + " " + p + " " + f.format(new Date(0)));
            SimpleDateFormat g = new SimpleDateFormat(p, new Locale("en", "US")); g.setTimeZone(new SimpleTimeZone(ms, "Odd", 0, 1, 0, 0, 11, 31, 0, 86_399_999, 1));
            try { System.out.println(ms + " dst " + g.format(new Date(1000L*86400*100)) + " " + g.getTimeZone().getDisplayName(true, 0, Locale.US)); } catch (Exception e) { System.out.println(e.getClass().getName()); }
          }
      }
    }

    public static void main(String[] args) {
        Letters.run(args);
        CallerNames.run(args);
    }
}
