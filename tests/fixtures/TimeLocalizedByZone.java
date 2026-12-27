import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** localizedBy applies the zone a locale's -u-tz- key names; withLocale does not. */
public class TimeLocalizedByZone {
    static Locale locale(String key) {
        return Locale.forLanguageTag("en-US-u-tz-" + key);
    }

    public static void main(String[] args) {
        DateTimeFormatter offset = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
        ZonedDateTime time = ZonedDateTime.of(2020, 7, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        // Listed, deprecated, POSIX and unlisted keys.
        for (String key : new String[] {"jptyo", "usnyc", "gblon", "utc", "gmt", "utcw05", "inccu", "uaiev", "aqams",
                "usnavajo", "gaza", "cnckg", "cst6cdt", "est5edt", "mst7mdt", "pst8pdt", "usest", "zzzzz"}) {
            DateTimeFormatter formatter = offset.localizedBy(locale(key));
            System.out.println(key + " " + formatter.getZone() + " " + formatter.format(time));
        }
        try {
            System.out.println(offset.localizedBy(locale("unk")).getZone());
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getSimpleName() + " " + e.getMessage());
        }
        DateTimeFormatter paris = offset.withZone(ZoneId.of("Europe/Paris"));
        System.out.println(paris.localizedBy(Locale.US).getZone());
        System.out.println(paris.localizedBy(locale("jptyo")).getZone());
        System.out.println(paris.localizedBy(locale("zzzzz")).getZone());
        DateTimeFormatter tokyo = offset.localizedBy(locale("jptyo"));
        System.out.println(tokyo.localizedBy(Locale.US).getZone());
        System.out.println(tokyo.localizedBy(locale("jptyo")) == tokyo);
        System.out.println(tokyo.withLocale(locale("usnyc")).getZone());
    }
}
