import java.text.*;
import java.util.*;

/** Which offsets a zone name leaves, when the format keeps its zone object, and which case counts. */
public class LibZoneDetailProbe {
    static String at(SimpleDateFormat f, String in) {
        ParsePosition p = new ParsePosition(0);
        TimeZone before = f.getTimeZone();
        Date d = f.parse(in, p);
        TimeZone after = f.getTimeZone();
        String r = (d == null ? "null" : Long.toString(d.getTime() / 60000)) + " " + p.getIndex() + "/" + p.getErrorIndex() + " " + after.getID() + (after == before ? " same" : " new");
        f.setTimeZone(before);
        return r;
    }
    static SimpleDateFormat make(String pattern, TimeZone zone, String[][] rows) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        if (rows != null) { DateFormatSymbols s = new DateFormatSymbols(Locale.US); s.setZoneStrings(rows); f.setDateFormatSymbols(s); }
        f.setTimeZone(zone);
        return f;
    }
    static class Equal extends SimpleTimeZone {
        Equal(int raw, String id) { super(raw, id); }
        @Override public boolean equals(Object o) { System.out.println("  equals asked"); return true; }
        @Override public boolean hasSameRules(TimeZone o) { System.out.println("  hasSameRules asked"); return true; }
        @Override public int getDSTSavings() { System.out.println("  savings asked"); return super.getDSTSavings(); }
    }
    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        TimeZone utc = TimeZone.getTimeZone("UTC");
        for (String in : new String[] {"2012-07-05 MSK", "2012-01-05 MSK", "1950-07-05 JST", "1950-07-05 JDT", "1943-07-05 IST", "1900-07-05 PST", "1900-07-05 PDT", "1945-02-05 PST", "1945-02-05 PDT", "1970-07-05 BST", "2024-07-05 GMT Standard Time"}) {
            System.out.println("history " + in + " " + at(make("yyyy-MM-dd z", utc, null), in));
        }
        String[][] cases = {{"Europe/Paris", "abc", "de", "ABC", "DE"}};
        for (String in : new String[] {"+0200 abc", "+0200 de"}) System.out.println("case " + in + " " + at(make("yyyy-MM-dd Z z", utc, cases), "2024-07-05 " + in));
        String[][] rows = {{"America/Los_Angeles", "Std", "S", "Day", "D"}};
        TimeZone la = TimeZone.getTimeZone("America/Los_Angeles");
        TimeZone moved = TimeZone.getTimeZone("America/Los_Angeles");
        moved.setRawOffset(3600000);
        SimpleTimeZone plain = new SimpleTimeZone(3600000, "America/Los_Angeles");
        TimeZone other = TimeZone.getTimeZone("US/Pacific");
        for (TimeZone z : new TimeZone[] {la, moved, plain, other}) {
            for (String in : new String[] {"Std", "Day"}) {
                System.out.println("object " + z.getClass().getSimpleName() + " " + z.getID() + " raw " + z.getRawOffset() + " " + in + " " + at(make("yyyy-MM-dd z", z, rows), "2024-07-05 " + in));
            }
        }
        System.out.println("equal object");
        System.out.println(at(make("yyyy-MM-dd z", new Equal(3600000, "America/Los_Angeles"), rows), "2024-07-05 Day"));
        System.out.println("equal object, other id");
        System.out.println(at(make("yyyy-MM-dd z", new Equal(3600000, "Elsewhere"), rows), "2024-07-05 Day"));
        SimpleDateFormat f = make("z 'q'", utc, rows);
        ParsePosition p = new ParsePosition(0);
        System.out.println("failed " + f.parse("Std y", p) + " " + p.getErrorIndex() + " " + f.getTimeZone().getID());
        f = make("yyyy z", utc, rows);
        f.setLenient(false);
        System.out.println("strict " + at(f, "2024 Day") + " | " + at(f, "2024 Std"));
        System.out.println("two " + at(make("yyyy-MM-dd z z", utc, null), "2024-07-05 PST JST") + " | " + at(make("yyyy-MM-dd z z", utc, null), "2024-07-05 PDT JDT"));
        BitSet m = new BitSet();
        m.set(1); m.set(5); m.set(Integer.MAX_VALUE);
        for (int[] r : new int[][] {{0, 10}, {1, 2}, {5, 100}, {0, Integer.MAX_VALUE}, {Integer.MAX_VALUE - 1, Integer.MAX_VALUE}}) {
            BitSet g = m.get(r[0], r[1]);
            System.out.println("top get " + r[0] + " " + r[1] + " " + g + " size " + g.size());
        }
    }
}
