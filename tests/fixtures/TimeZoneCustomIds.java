import java.util.Locale;
import java.util.TimeZone;

// The custom zone ID grammar, through TimeZone.getTimeZone and through user.timezone as the
// default zone, then the names of region zones. The program must link no regex engine.
public class TimeZoneCustomIds {
    private static final String[] TAILS = {
        "", "0", "5", "05", "005", "530", "0530", "00530", "23", "24", "2359", "2360", "99",
        ":", "::", ":::", "5:", ":30", "5:30", "05:30", "005:30", "5:3", "5:300", "24:00", "23:59",
        "23:60", "5::30", "5:30:", "5:30:15", "05:30:00", "5:30:60", "5:30:1", "5:30:150",
        "5:30:15:", "5:30:15:00", "+5", "-5", "5+", "5:+3", "5:-30", " 5", "5 ", "a", "5a",
        "05:3a", "05:30:1a", "05.30", "05/30", "\u0665", "05\uff1a30",
    };

    static String describe(TimeZone zone) {
        return zone.getID() + " " + zone.getRawOffset();
    }

    public static void main(String[] args) {
        for (String sign : new String[] {"+", "-", "", " ", "++", "*"}) {
            for (String tail : TAILS) {
                String id = "GMT" + sign + tail;
                System.out.println("[" + id + "] " + describe(TimeZone.getTimeZone(id)));
                System.setProperty("user.timezone", id);
                TimeZone.setDefault(null);
                System.out.println("  default " + describe(TimeZone.getDefault()));
            }
        }
        for (String id : new String[] {"GMT", "gmt+5", "UTC+5", "Europe/Rome", "Asia/Kolkata", "EST", ""}) {
            System.setProperty("user.timezone", id);
            TimeZone.setDefault(null);
            TimeZone zone = TimeZone.getDefault();
            System.out.println(id + ": " + describe(zone) + " " + zone.toZoneId());
            for (String name : new String[] {id, "America/Sao_Paulo", "Pacific/Auckland"}) {
                TimeZone named = TimeZone.getTimeZone(name);
                for (int style : new int[] {TimeZone.SHORT, TimeZone.LONG}) {
                    System.out.println(named.getDisplayName(false, style, Locale.US) + " / "
                            + named.getDisplayName(true, style, Locale.US));
                }
            }
        }
    }
}
