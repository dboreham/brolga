package brolga.internal;

import java.util.Arrays;
import java.util.Objects;

import com.sun.net.httpserver.HttpServer;

/** The JVM side of the library's {@code TestHooks}, which brolgac backs with a runtime entry. */
public final class TestHooks {
    private TestHooks() {
    }

    /** Only {@code HttpServerFloor} calls it, which never runs on the JVM. */
    public static void shortenHttpWaits(long nanos) {}

    /** Only {@code HttpServerHolds} calls these two, which never runs on the JVM. */
    public static String httpServerHolds(HttpServer server) {
        throw new UnsupportedOperationException();
    }

    public static void pauseHttpEnds(long millis) {}

    public static int yieldThenFill(int[] array, int value) {
        Objects.requireNonNull(array);
        Thread.yield();
        Arrays.fill(array, value);
        int sum = 0;
        for (int v : array) {
            sum += v;
        }
        return sum;
    }
}
