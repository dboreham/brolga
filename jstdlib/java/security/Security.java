package java.security;

import java.util.concurrent.ConcurrentHashMap;

import brolga.internal.SecuritySettings;

/**
 * Security properties. The provider and algorithm members are omitted.
 * A program has no {@code java.security} file, so none is preset.
 */
public final class Security {
    private static final ConcurrentHashMap<String, String> properties = new ConcurrentHashMap<>();

    private Security() {}

    // The map and trim() throw the NullPointerException for a null key or value.
    public static String getProperty(String key) {
        requireUnreserved(key);
        return properties.get(key);
    }

    public static void setProperty(String key, String datum) {
        requireUnreserved(key);
        // The JVM gives a value back trimmed, its key as written (fixture SecurityProperties).
        properties.put(key, datum.trim());
        if (SecuritySettings.current == null) {
            SecuritySettings.current = new PropertySettings();
        }
    }

    // The reserved name is refused even with a null value (fixture SecurityProperties).
    private static void requireUnreserved(String key) {
        if ("include".equals(key)) {
            throw new IllegalArgumentException(
                    "Key 'include' is reserved and cannot be used as a Security property name.");
        }
    }
}
