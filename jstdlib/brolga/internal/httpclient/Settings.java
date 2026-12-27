package brolga.internal.httpclient;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import brolga.internal.http.Grammar;

/** The system properties the {@code java.net.http} module page lists, as far as they are used. */
final class Settings {
    private Settings() {}

    /** The property's number, or {@code ordinary} when there is none that parses. */
    static long number(String name, long ordinary) {
        String text = System.getProperty(name);
        if (text == null) {
            return ordinary;
        }
        try {
            return Long.parseLong(text.strip());
        } catch (NumberFormatException ignored) {
            return ordinary;
        }
    }

    /** As {@link #number}, where 0 or less means that there is no limit. */
    static long limit(String name, long ordinary) {
        long value = number(name, ordinary);
        return value <= 0 ? Long.MAX_VALUE : value;
    }

    private static final Set<String> RESTRICTED =
            Set.of("connection", "content-length", "expect", "host", "upgrade");

    /** Read once, as the property is not for a running program to change. */
    private static final Set<String> ALLOWED = allowed();

    private static Set<String> allowed() {
        Set<String> names = new HashSet<>();
        String text = System.getProperty("jdk.httpclient.allowRestrictedHeaders");
        if (text != null) {
            for (String name : Grammar.split(text, ',')) {
                names.add(name.strip().toLowerCase(Locale.ROOT));
            }
        }
        // The publisher alone says how long a body is.
        names.remove("content-length");
        return names;
    }

    static boolean isRestricted(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return RESTRICTED.contains(lower) && !ALLOWED.contains(lower);
    }
}
