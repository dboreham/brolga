package brolga.internal;

import java.util.Objects;

import com.sun.net.httpserver.HttpServer;

import brolga.internal.httpserver.Pace;
import brolga.internal.httpserver.Server;

/** Entries into the library and runtime that only the tests call. */
public final class TestHooks {
    private TestHooks() {
    }

    /**
     * Yields, then stores {@code value} into every element of {@code array} and returns their
     * sum. Tests that the runtime roots an argument across a switch when the call is its last
     * use.
     */
    public static int yieldThenFill(int[] array, int value) {
        return yieldThenFill0(Objects.requireNonNull(array), value);
    }

    /** Shortens how much waiting an HTTP server's transfers save up. */
    public static void shortenHttpWaits(long nanos) {
        Pace.shortenCaps(nanos);
    }

    /** What an HTTP server still holds. */
    public static String httpServerHolds(HttpServer server) {
        return Server.holds(server);
    }

    /** Has every HTTP exchange's connection wake this long before the exchange settles. */
    public static void pauseHttpEnds(long millis) {
        Server.pauseEnds(millis);
    }

    private static native int yieldThenFill0(int[] array, int value);
}
