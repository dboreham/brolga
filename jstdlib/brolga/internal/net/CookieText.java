package brolga.internal.net;

import java.net.HttpCookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads the value of a {@code Set-Cookie} or {@code Set-Cookie2} field. The API page of
 * {@code HttpCookie.parse} names the three syntaxes; probes `HcCookie` and `HcCookie5` settle how
 * each form is read.
 */
public final class CookieText {
    private static final String[] DAYS = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday",
            "Saturday", "Sunday"};
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"};

    private CookieText() {}

    public static List<HttpCookie> parse(String header) {
        String lower = header.toLowerCase(Locale.ROOT);
        boolean two = lower.startsWith("set-cookie2:");
        String body = two ? header.substring(12)
                : lower.startsWith("set-cookie:") ? header.substring(11) : header;
        // The spelling of the header decides the version, not the value of an attribute.
        int version = lower.contains("expires=") ? 0
                : lower.contains("version=") || lower.contains("max-age") || two ? 1 : 0;
        List<HttpCookie> cookies = new ArrayList<>();
        if (version == 0) {
            cookies.add(one(body, 0));
            return cookies;
        }
        // Version 1 lists cookies with commas, which a quoted value may hold.
        boolean quoted = false;
        int from = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == ',' && !quoted) {
                cookies.add(one(body.substring(from, i), 1));
                from = i + 1;
            }
        }
        cookies.add(one(body.substring(from), 1));
        return cookies;
    }

    private static HttpCookie one(String text, int version) {
        HttpCookie cookie = null;
        for (int from = 0, end; from < text.length(); from = end + 1) {
            end = text.indexOf(';', from);
            if (end < 0) {
                end = text.length();
            }
            if (end == from) {
                continue;
            }
            // Looked for in this attribute only: a long header has many that have none.
            int equals = from;
            while (equals < end && text.charAt(equals) != '=') {
                equals++;
            }
            boolean valued = equals < end;
            String name = text.substring(from, valued ? equals : end).trim();
            String value = valued ? unquoted(text.substring(equals + 1, end).trim()) : null;
            if (cookie == null) {
                if (!valued) {
                    throw new IllegalArgumentException("Invalid cookie name-value pair");
                }
                cookie = new HttpCookie(name, value);
                cookie.setVersion(version);
            } else {
                attribute(cookie, name.toLowerCase(Locale.ROOT), value);
            }
        }
        if (cookie == null) {
            throw new IllegalArgumentException("Empty cookie header string");
        }
        return cookie;
    }

    /** Quotes of one kind around something are taken off. */
    private static String unquoted(String value) {
        int length = value.length();
        if (length > 2) {
            char first = value.charAt(0);
            if ((first == '"' || first == '\'') && value.charAt(length - 1) == first) {
                return value.substring(1, length - 1);
            }
        }
        return value;
    }

    /** The first of a repeated attribute counts. An unknown one is passed over. */
    private static void attribute(HttpCookie cookie, String name, String value) {
        switch (name) {
            case "comment" -> {
                if (cookie.getComment() == null) {
                    cookie.setComment(value);
                }
            }
            case "commenturl" -> {
                if (cookie.getCommentURL() == null) {
                    cookie.setCommentURL(value);
                }
            }
            case "discard" -> cookie.setDiscard(true);
            case "secure" -> cookie.setSecure(true);
            case "httponly" -> cookie.setHttpOnly(true);
            case "domain" -> {
                if (cookie.getDomain() == null) {
                    cookie.setDomain(value);
                }
            }
            case "path" -> {
                if (cookie.getPath() == null) {
                    cookie.setPath(value);
                }
            }
            case "port" -> {
                if (cookie.getPortlist() == null) {
                    cookie.setPortlist(value == null ? "" : value);
                }
            }
            case "max-age" -> {
                long age;
                try {
                    age = Long.parseLong(value == null ? "" : value.trim());
                } catch (NumberFormatException bad) {
                    throw new IllegalArgumentException("Illegal cookie max-age attribute");
                }
                if (cookie.getMaxAge() == -1) {
                    cookie.setMaxAge(age);
                }
            }
            case "expires" -> {
                if (cookie.getMaxAge() == -1) {
                    long left = value == null ? 0
                            : (instant(value) - System.currentTimeMillis()) / 1000;
                    cookie.setMaxAge(Math.max(left, 0));
                }
            }
            case "version" -> {
                if (value != null) {
                    int named;
                    try {
                        named = Integer.parseInt(value.trim());
                    } catch (NumberFormatException ignored) {
                        return;
                    }
                    if (named != 0 && named != 1) {
                        throw new IllegalArgumentException("cookie version should be 0 or 1");
                    }
                }
            }
            default -> {
            }
        }
    }

    /**
     * The milliseconds of a date written {@code Sun, 09-Jun-2030 10:18:14 GMT}, with spaces for
     * the dashes or two digits for the year, or a very early instant for anything else. The day
     * of the week must be the date's.
     */
    private static long instant(String date) {
        Cursor at = new Cursor(date);
        int weekday = at.name(DAYS);
        at.one(',');
        at.spaces();
        int day = at.number();
        char separator = at.peek() == '-' ? '-' : ' ';
        at.one(separator);
        int month = at.name(MONTHS) + 1;
        at.one(separator);
        int digits = at.position;
        int year = at.number();
        if (at.position - digits == 2) {
            year += year < 70 ? 2000 : 1900;
        }
        at.spaces();
        int hour = at.number();
        at.one(':');
        int minute = at.number();
        at.one(':');
        int second = at.number();
        at.spaces();
        at.one('G');
        at.one('M');
        at.one('T');
        if (at.failed || year > 9999 || hour > 23 || minute > 59 || second > 59 || day < 1
                || day > length(year, month)) {
            return Long.MIN_VALUE / 2;
        }
        // Days since 1970-01-01, counted in years that begin in March.
        int y = month > 2 ? year : year - 1;
        int m = month > 2 ? month - 3 : month + 9;
        long days = 365L * y + y / 4 - y / 100 + y / 400 + (153 * m + 2) / 5 + day - 1 - 719468;
        if (Math.floorMod(days + 3, 7) != weekday) {
            return Long.MIN_VALUE / 2;
        }
        return ((days * 24 + hour) * 60 + minute) * 60_000 + second * 1000L;
    }

    private static int length(int year, int month) {
        if (month == 2) {
            return year % 4 == 0 && (year % 100 != 0 || year % 400 == 0) ? 29 : 28;
        }
        return month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31;
    }

    /** A place in a date; {@code failed} once something expected is not there. */
    private static final class Cursor {
        private final String text;
        int position;
        boolean failed;

        Cursor(String text) {
            this.text = text;
        }

        char peek() {
            return position < text.length() ? text.charAt(position) : 0;
        }

        void one(char expected) {
            if (peek() == expected) {
                position++;
            } else {
                failed = true;
            }
        }

        void spaces() {
            one(' ');
            while (peek() == ' ') {
                position++;
            }
        }

        int number() {
            int value = 0;
            int from = position;
            while (peek() >= '0' && peek() <= '9' && position - from < 6) {
                value = value * 10 + (text.charAt(position++) - '0');
            }
            failed |= position == from;
            return value;
        }

        /** The index of the name that is here in full or by its first three letters. */
        int name(String[] names) {
            for (int i = 0; i < names.length; i++) {
                String full = names[i];
                if (text.startsWith(full, position)) {
                    position += full.length();
                    return i;
                }
                if (text.regionMatches(position, full, 0, 3)) {
                    position += 3;
                    return i;
                }
            }
            failed = true;
            return 0;
        }
    }
}
