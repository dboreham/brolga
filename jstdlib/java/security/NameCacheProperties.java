package java.security;

import java.util.HashMap;

import brolga.internal.NameCacheSettings;

/**
 * The name cache's times. An unset or unreadable lifetime is the JVM's, a negative one has no end,
 * and stale addresses are used until lifetime and stale time have both passed since their lookup
 * (fixture SecurityNameCache).
 */
final class NameCacheProperties implements NameCacheSettings {
    /** A lifetime that no run outlasts. */
    private static final long FOREVER = Long.MAX_VALUE / 2;

    private static final long SECOND = 1_000_000_000L;

    private record Usable(Object[] addresses, long until) {
        boolean still() {
            return System.nanoTime() - until < 0;
        }
    }

    private final long kept = lifetime("networkaddress.cache.ttl", 30, 30);
    private final long failureKept = lifetime("networkaddress.cache.negative.ttl", 10, 0);

    // A negative stale time, unlike the others, means none, as does a lifetime of zero.
    private final long staleKept = kept == 0
            ? 0
            : Math.max(0, seconds("networkaddress.cache.stale.ttl", 0, 0)) * SECOND;

    private final HashMap<String, Usable> usable = new HashMap<>();

    /** The size at which entries that are over are next removed. */
    private int sweepAt = 64;

    @Override
    public long lifetime(boolean found) {
        return found ? kept : failureKept;
    }

    @Override
    public void found(String name, Object[] addresses) {
        if (staleKept == 0) {
            return;
        }
        if (usable.size() >= sweepAt) {
            usable.values().removeIf(old -> !old.still());
            sweepAt = Math.max(64, 2 * usable.size());
        }
        usable.put(name, new Usable(addresses, System.nanoTime() + kept + staleKept));
    }

    @Override
    public Object[] stale(String name) {
        Usable held = usable.get(name);
        return held != null && held.still() ? held.addresses() : null;
    }

    @Override
    public long retryAfter(String name) {
        Usable held = usable.get(name);
        long left = held == null ? 0 : held.until() - System.nanoTime();
        return Math.min(kept, left);
    }

    @Override
    public void forget(String name) {
        usable.remove(name);
    }

    private static long lifetime(String property, int unset, int unreadable) {
        int seconds = seconds(property, unset, unreadable);
        return seconds < 0 ? FOREVER : seconds * SECOND;
    }

    private static int seconds(String property, int unset, int unreadable) {
        String value = Security.getProperty(property);
        if (value == null) {
            return unset;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException notANumber) {
            return unreadable;
        }
    }
}
