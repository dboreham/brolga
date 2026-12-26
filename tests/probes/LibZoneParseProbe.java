import java.text.*;
import java.util.*;

/** What the pattern letters z and Z read: the GMT form, offsets, names, errors and the zone left. */
public class LibZoneParseProbe {
    static String parse(SimpleDateFormat f, String in, int at) {
        ParsePosition p = new ParsePosition(at);
        TimeZone before = f.getTimeZone();
        Date d = f.parse(in, p);
        TimeZone after = f.getTimeZone();
        String r = (d == null ? "null" : Long.toString(d.getTime() / 60000)) + " " + p.getIndex() + "/" + p.getErrorIndex() + " " + after.getID() + (after == before ? " same" : " new");
        f.setTimeZone(before);
        return r;
    }
    static SimpleDateFormat make(String pattern, String zone, String[][] rows) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        if (rows != null) { DateFormatSymbols s = new DateFormatSymbols(Locale.US); s.setZoneStrings(rows); f.setDateFormatSymbols(s); }
        f.setTimeZone(TimeZone.getTimeZone(zone));
        return f;
    }
    static void rows(String label, String zone, String dflt, String[][] rows, String... inputs) {
        TimeZone.setDefault(TimeZone.getTimeZone(dflt));
        for (String in : inputs) {
            System.out.println(label + " [" + in + "] Jan " + parse(make("yyyy-MM-dd z", zone, rows), "2024-01-05 " + in, 0)
                + " | Jul " + parse(make("yyyy-MM-dd z", zone, rows), "2024-07-05 " + in, 0));
        }
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }
    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String[] forms = {"G", "GM", "GMT", "gmt", "GmT+1:00", "GMTx", "GMT ", "GMT 1", "GMT+", "GMT-", "GMT+x", "GMT+1", "GMT+1x", "GMT+12", "GMT+123", "GMT+1234", "GMT+123:00", "GMT+1:", "GMT+:00", "GMT+1:0", "GMT+1:0x", "GMT+1:x0", "GMT+1:60", "GMT+1:006", "GMT+23:59", "GMT+24:00", "GMT+30:00", "GMT+3:00", "GMT-12:34x", "GMT+1.00", "+", "-", "+x", "+1", "+1x", "+12", "+12x", "+123", "+12:3", "+12:30", "+1230", "+12305", "-0800", "+0160", "+0199", "+2359", "+2400", "+3000", "+1:30", "Z", "x", "XYZ", "?", "1", "", " ", "  ", "\t+0100", "  GMT+1:00", "  x", "  +x", "  GMT+x", "\nPST", "  PST", "PSTx", "America/Los_Angeles", "UTC", "UT", "PT", "Pacific Time", "ET", "Central European Time", "GMT+Z", "GMT++1:00"};
        for (String in : forms) {
            for (String letter : new String[] {"z", "Z"}) {
                SimpleDateFormat f = make(letter, "America/Los_Angeles", null);
                System.out.println(letter + " [" + in.replace("\t", "\\t").replace("\n", "\\n") + "] " + parse(f, in, 0) + " | at1 " + parse(f, "#" + in, 1));
            }
            SimpleDateFormat f = make("z", "Asia/Tokyo", null); f.setLenient(false);
            System.out.println("strict [" + in + "] " + parse(f, in, 0));
        }
        String[][] dup = {{"Asia/Tokyo", "Alpha", "AA", "Alpha Day", "AD"}, {"Europe/Paris", "Alpha", "AA", "Alpha Day", "AD"}, {"America/Denver", "Alpha", "AA", "Alpha Day", "AD"}};
        rows("dup own", "America/Denver", "Europe/Paris", dup, "Alpha", "AA", "AD");
        rows("dup default", "America/Chicago", "Europe/Paris", dup, "Alpha", "AD");
        rows("dup order", "America/Chicago", "UTC", dup, "Alpha", "alpha day", "aD");
        String[][] pre = {{"Asia/Tokyo", "AB", "ABCD", "A", "ABC"}};
        rows("prefix1", "UTC", "UTC", pre, "ABCD", "ABCE", "AE", "abcd");
        String[][] pre2 = {{"Asia/Tokyo", "A", "AB", "ABC", "ABCD"}};
        rows("prefix2", "UTC", "UTC", pre2, "ABCD");
        String[][] pre3 = {{"Asia/Tokyo", "ABCD", "ABC", "AB", "A"}};
        rows("prefix3", "UTC", "UTC", pre3, "ABCD");
        String[][] pre4 = {{"Asia/Tokyo", "Q", "R", "A", "AB"}};
        rows("prefix4", "UTC", "UTC", pre4, "AB");
        String[][] across = {{"Asia/Tokyo", "A", "B", "C", "D"}, {"Europe/Paris", "ABCD", "E", "F", "G"}};
        rows("across", "UTC", "UTC", across, "ABCD");
        rows("across own", "Europe/Paris", "UTC", across, "ABCD");
        rows("across default", "UTC", "Europe/Paris", across, "ABCD");
        String[][] seven = {{"Asia/Tokyo", "Std", "S", "Day", "D", "Generic", "Gen"}};
        rows("seven", "UTC", "UTC", seven, "Generic", "Gen", "Asia/Tokyo");
        String[][] odd = {{"Asia/Tokyo", "GMT Special", "+X", "-Y", "Zed"}, {"My/Zone", "Mine", "M1", "Mine Day", "M2"}};
        rows("odd", "UTC", "UTC", odd, "GMT Special", "+X", "-Y", "Zed", "Mine", "M2");
        String[][] sym = {{"America/Los_Angeles", "Std", "S", "Day", "D"}, {"Asia/Kolkata", "IStd", "IS", "IDay", "ID"}, {"Australia/Lord_Howe", "LStd", "LS", "LDay", "LD"},
            {"Europe/Paris", "Same", "SM", "Same", "SM"}, {"America/Denver", "X1", "X2", "X2", "X1"}, {"America/Chicago", "K", "L", "M", "K"}};
        for (String zone : new String[] {"UTC", "America/Los_Angeles"}) rows("sym " + zone, zone, "UTC", sym, "Std", "Day", "IStd", "IDay", "LStd", "LDay", "Same", "SM", "X1", "X2", "K", "M", "L");
        for (String in : new String[] {"PST", "PDT", "Pacific Standard Time", "Pacific Daylight Time", "JST", "JDT", "IST", "IDT", "CET", "CEST", "EST", "EDT", "MST", "Coordinated Universal Time", "GMT", "LHST", "LHDT"}) {
            for (String zone : new String[] {"UTC", "America/Los_Angeles", "Asia/Tokyo"}) rows("us " + zone, zone, "UTC", null, in);
        }
        for (String order : new String[] {"Z z", "z Z"}) {
            for (String[] pair : new String[][] {{"Std", "America/Los_Angeles"}, {"Day", "America/Los_Angeles"}, {"IStd", "Asia/Kolkata"}, {"IDay", "Asia/Kolkata"}, {"LStd", "Australia/Lord_Howe"}, {"LDay", "Australia/Lord_Howe"}, {"Same", "Europe/Paris"}, {"SM", "Europe/Paris"}, {"X1", "America/Denver"}, {"X2", "America/Denver"}, {"K", "America/Chicago"}}) {
                for (String month : new String[] {"01", "07"}) {
                    String in = order.equals("Z z") ? "+0200 " + pair[0] : pair[0] + " +0200";
                    System.out.println(order + " " + month + " [" + in + "] other " + parse(make("yyyy-MM-dd " + order, "UTC", sym), "2024-" + month + "-05 " + in, 0)
                        + " | own " + parse(make("yyyy-MM-dd " + order, pair[1], sym), "2024-" + month + "-05 " + in, 0));
                }
            }
        }
        // A zone object of the caller's own, under an ID a name can give.
        for (int saving : new int[] {1800000, 3600000}) {
            for (String id : new String[] {"America/Los_Angeles", "Own"}) {
                SimpleTimeZone own = new SimpleTimeZone(5 * 3600000, id, Calendar.MARCH, 1, 0, 0, Calendar.OCTOBER, 1, 0, 0, saving);
                for (String in : new String[] {"Std", "Day"}) {
                    for (String month : new String[] {"01", "07"}) {
                        SimpleDateFormat f = make("yyyy-MM-dd z", "UTC", sym);
                        f.setTimeZone(own);
                        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
                        System.out.println("own " + id + " " + saving + " " + month + " " + in + " " + parse(f, "2024-" + month + "-05 " + in, 0));
                    }
                }
            }
        }
        SimpleDateFormat f = make("z 'q'", "UTC", sym);
        TimeZone z = f.getTimeZone();
        f.parse("Std y", new ParsePosition(0));
        System.out.println("after failure " + f.getTimeZone().getID());
        f = make("z z", "UTC", sym);
        System.out.println("two names " + parse(f, "Std IStd", 0) + " | " + parse(f, "Day Std", 0));
        f = make("yyyy z", "UTC", sym);
        f.setLenient(false);
        System.out.println("strict name " + parse(f, "2024 Day", 0) + " | " + parse(f, "2024 Std", 0));
        System.out.println("strict Z " + parse(make("yyyy-MM-dd Z z", "UTC", sym), "2024-07-05 +0200 Std", 0));
    }
}
