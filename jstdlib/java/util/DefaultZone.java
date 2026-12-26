package java.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import brolga.internal.NativeFiles;
import brolga.internal.ZoneTable;

/**
 * The ID of the default time zone, found as OpenJDK 25 finds it. Every rule here comes
 * from a probe of the JDK (tests/probes/DefaultZone.sh, and tests/probes/MacZone.sh for macOS),
 * except the custom ID grammar, which the {@code java.util.TimeZone} Javadoc gives.
 *
 * <ol>
 * <li>A set, non-empty {@code user.timezone} property (a {@code -Duser.timezone} option sets it)
 * gives an ID, and otherwise a set, non-empty {@code TZ} does, without one leading {@code :} and
 * then one leading {@code posix/}. On macOS {@code posix/} stays, and names no zone.
 * <li>Otherwise {@code /etc/localtime} does. A symbolic link gives the part of its cleaned-up text
 * after the first {@code zoneinfo/}, without one leading {@code posix/}. A link without
 * {@code zoneinfo/}, or a regular file, gives the name of the first file under
 * {@code /usr/share/zoneinfo} with the same content.
 * <li>The ID is kept when it is a key of {@code ZoneId.SHORT_IDS}, for which
 * {@link TimeZone#getTimeZone(String)} prints a deprecation warning, or a built-in region ID; the
 * class path's zone providers do not count, as on the JDK. A custom ID
 * such as {@code GMT+5} gives its normalized form.
 * <li>Otherwise the ID is the offset the C library gives for now, or GMT when that offset is zero,
 * as it is for a name the C library does not know, or a day or more. With no ID at all, it is GMT.
 * </ol>
 */
final class DefaultZone {
    private static final String ZONEINFO = "/usr/share/zoneinfo";

    private DefaultZone() {
    }

    private static native int utcOffset(long epochSecond);

    /** 1 in a program built for macOS, where the JVM keeps {@code posix/} in {@code TZ}, else 0. */
    private static native int onMacOS();

    static String id() {
        String tz = System.getProperty("user.timezone");
        if (tz == null || tz.isEmpty()) {
            tz = System.getenv("TZ");
        }
        String id;
        if (tz == null || tz.isEmpty()) {
            id = fromLocaltime();
        } else {
            id = tz.startsWith(":") ? tz.substring(1) : tz;
            if (onMacOS() == 0) {
                id = withoutPosix(id);
            }
        }
        if (id == null) {
            return "GMT";
        }
        String named = named(id);
        return named != null ? named : fromOffset(utcOffset(Math.floorDiv(System.currentTimeMillis(), 1000L)));
    }

    private static String withoutPosix(String id) {
        return id.startsWith("posix/") ? id.substring("posix/".length()) : id;
    }

    /** The time zone ID that {@code id} names, or null. */
    private static String named(String id) {
        if (ZoneId.SHORT_IDS.containsKey(id) || ZoneTable.ids().contains(id)) {
            return id;
        }
        return customId(id);
    }

    /**
     * A custom ID in the TimeZone Javadoc's normalized form, {@code GMT} Sign TwoDigitHours
     * {@code :} Minutes, then {@code :} Seconds when they are not zero; null when {@code id} does
     * not match its CustomID syntax: {@code GMT} Sign Hours, optionally followed by Minutes or by
     * {@code :} Minutes and optionally {@code :} Seconds. Hours are one or two digits up to 23;
     * minutes and seconds two digits up to 59.
     */
    static String customId(String id) {
        if (!id.startsWith("GMT+") && !id.startsWith("GMT-")) {
            return null;
        }
        String[] parts = id.substring(4).split(":", -1);
        int hours;
        int minutes = 0;
        int seconds = 0;
        if (parts.length == 1) {
            String digits = parts[0];
            if (digits.length() < 1 || digits.length() > 4 || !digits(digits)) {
                return null;
            }
            int hourDigits = digits.length() <= 2 ? digits.length() : digits.length() - 2;
            hours = Integer.parseInt(digits.substring(0, hourDigits));
            minutes = hourDigits == digits.length() ? 0 : Integer.parseInt(digits.substring(hourDigits));
        } else if (parts.length <= 3) {
            if (parts[0].isEmpty() || parts[0].length() > 2 || !digits(parts[0])) {
                return null;
            }
            for (int i = 1; i < parts.length; i++) {
                if (parts[i].length() != 2 || !digits(parts[i])) {
                    return null;
                }
            }
            hours = Integer.parseInt(parts[0]);
            minutes = Integer.parseInt(parts[1]);
            seconds = parts.length == 3 ? Integer.parseInt(parts[2]) : 0;
        } else {
            return null;
        }
        if (hours > 23 || minutes > 59 || seconds > 59) {
            return null;
        }
        return "GMT" + id.charAt(3) + twoDigits(hours) + ":" + twoDigits(minutes)
                + (seconds == 0 ? "" : ":" + twoDigits(seconds));
    }

    private static boolean digits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    private static String twoDigits(int value) {
        return value < 10 ? "0" + value : Integer.toString(value);
    }

    /**
     * The offset in whole minutes, truncated toward zero, as a custom ID; GMT for a zero offset, as
     * the JDK gives by probe, and when that ID is outside the custom ID syntax, as the TimeZone
     * Javadoc's getDefault makes GMT the last resort.
     */
    private static String fromOffset(int offsetSeconds) {
        if (offsetSeconds == 0) {
            return "GMT";
        }
        int minutes = Math.abs(offsetSeconds / 60);
        String custom = customId("GMT" + (offsetSeconds < 0 ? "-" : "+") + twoDigits(minutes / 60) + ":"
                + twoDigits(minutes % 60));
        return custom == null ? "GMT" : custom;
    }

    /** The ID /etc/localtime gives, or null. */
    private static String fromLocaltime() {
        String link = NativeFiles.readlink("/etc/localtime");
        if (link != null) {
            String clean = cleanUp(link);
            int at = clean.indexOf("zoneinfo/");
            if (at >= 0) {
                return withoutPosix(clean.substring(at + "zoneinfo/".length()));
            }
        }
        byte[] content;
        try {
            content = Files.readAllBytes(Path.of("/etc/localtime"));
        } catch (IOException e) {
            return null;
        }
        String found = find(ZONEINFO, "", content);
        return found == null ? null : withoutPosix(found);
    }

    /**
     * Link text with repeated slashes collapsed, {@code .} components dropped and each name
     * followed by {@code ..} removed with it. A leading {@code ..} stays in a relative path and
     * goes in an absolute one, and a trailing slash stays.
     */
    static String cleanUp(String text) {
        boolean absolute = text.startsWith("/");
        boolean trailingSlash = text.endsWith("/");
        List<String> names = new ArrayList<>();
        for (String name : text.split("/")) {
            if (name.isEmpty() || name.equals(".")) {
                continue;
            }
            if (name.equals("..")) {
                if (!names.isEmpty() && !names.get(names.size() - 1).equals("..")) {
                    names.remove(names.size() - 1);
                } else if (!absolute) {
                    names.add(name);
                }
                continue;
            }
            names.add(name);
        }
        String joined = String.join("/", names);
        return (absolute ? "/" : "") + joined + (trailingSlash && !names.isEmpty() ? "/" : "");
    }

    /**
     * The path under {@code dir}, after {@code prefix}, of the first file with exactly this
     * content, depth first in directory order, following symbolic links; or null. Hidden names,
     * {@code posixrules} and {@code localtime} are skipped at every level.
     */
    private static String find(String dir, String prefix, byte[] content) {
        String[] names = NativeFiles.list(NativeFiles.path(dir), new int[1]);
        if (names == null) {
            return null;
        }
        long[] stat = new long[3];
        for (String name : names) {
            if (name.startsWith(".") || name.equals("posixrules") || name.equals("localtime")) {
                continue;
            }
            String path = dir + "/" + name;
            if (NativeFiles.stat(NativeFiles.path(path), 1, stat) < 0) {
                continue;
            }
            if (stat[NativeFiles.STAT_KIND] == NativeFiles.KIND_DIRECTORY) {
                String found = find(path, prefix + name + "/", content);
                if (found != null) {
                    return found;
                }
            } else if (stat[NativeFiles.STAT_KIND] == NativeFiles.KIND_FILE
                    && stat[NativeFiles.STAT_SIZE] == content.length && sameContent(path, content)) {
                return prefix + name;
            }
        }
        return null;
    }

    private static boolean sameContent(String path, byte[] content) {
        try {
            return Arrays.equals(Files.readAllBytes(Path.of(path)), content);
        } catch (IOException e) {
            return false;
        }
    }
}
