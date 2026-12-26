package brolga.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The default zone of {@code java.time}, which follows {@code TimeZone.setDefault}, as the JDK's
 * {@code SimpleFormatter} uses it.
 */
final class JavaTimeLogZone extends LogZone {
    @Override
    public int offsetSeconds(long epochSecond) {
        return ZoneId.systemDefault().getRules().getOffset(Instant.ofEpochSecond(epochSecond)).getTotalSeconds();
    }

    /**
     * An offset zone prints its ID. Any other zone prints the short name that
     * {@code TimeZone.getTimeZone} gives for its ID, the daylight one when the rules save daylight
     * at the instant. Both come from probes of {@code String.format("%tZ", zonedDateTime)} on the
     * JDK, over region, custom and offset zones.
     */
    @Override
    public String abbreviation(long epochSecond, int nano, Locale locale) {
        ZoneId zone = ZoneId.systemDefault();
        if (zone instanceof ZoneOffset) {
            return zone.getId();
        }
        boolean daylight = zone.getRules().isDaylightSavings(Instant.ofEpochSecond(epochSecond, nano));
        try {
            return TimeZone.getTimeZone(zone.getId()).getDisplayName(daylight, TimeZone.SHORT, locale);
        } catch (UnsupportedOperationException e) {
            // A locale without zone names in this build: one other than en and en_US (#97).
            String name = locale.toString().isEmpty() ? "ROOT" : locale.toString();
            String variable = LocaleSupport.variableToSet(locale);
            throw new Unavailable("no zone names for " + name + ", using default format\n  fix: "
                    + (variable.isEmpty() ? "" : variable + " or ") + "Locale.setDefault(Locale.US)");
        }
    }

    @Override
    public Object dateTime(long epochSecond, int nano) {
        return ZonedDateTime.ofInstant(Instant.ofEpochSecond(epochSecond, nano), ZoneId.systemDefault());
    }
}
