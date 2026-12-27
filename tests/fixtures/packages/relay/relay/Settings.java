package relay;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;

/**
 * A relay's arguments: upstream port, file for the listening port, then {@code --idle MS},
 * {@code --wait MS}, {@code --head MS}, {@code --body MS}, {@code --drain MS},
 * {@code --connections N}, {@code --backlog N}, {@code --log}.
 *
 * <p>{@code idle} and {@code waitLimit} bound one read from a client and from upstream.
 * {@code head}, {@code body} and {@code drain} bound the whole of a request's head, of a body and
 * of what is read off after a last answer; {@code waitLimit} bounds the whole of a reply's head.
 */
record Settings(InetSocketAddress upstream, Path portFile, int idle, int waitLimit, int head,
        int body, int drain, int connections, int backlog, boolean logging) {
    static Settings of(String[] args) {
        int idle = 30_000;
        int wait = 10_000;
        int head = 10_000;
        int body = 30_000;
        int drain = 2_000;
        int connections = 10_000;
        int backlog = 1024;
        boolean logging = false;
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--idle" -> idle = Integer.parseInt(args[++i]);
                case "--wait" -> wait = Integer.parseInt(args[++i]);
                case "--head" -> head = Integer.parseInt(args[++i]);
                case "--body" -> body = Integer.parseInt(args[++i]);
                case "--drain" -> drain = Integer.parseInt(args[++i]);
                case "--connections" -> connections = Integer.parseInt(args[++i]);
                case "--backlog" -> backlog = Integer.parseInt(args[++i]);
                case "--log" -> logging = true;
                default -> throw new IllegalArgumentException(args[i]);
            }
        }
        InetSocketAddress upstream = new InetSocketAddress(
                InetAddress.getLoopbackAddress(), Integer.parseInt(args[0]));
        return new Settings(upstream, Path.of(args[1]), idle, wait, head, body, drain, connections,
                backlog, logging);
    }

    /** Waits a little before another accept, so that a failure that lasts does not spin. */
    void acceptFailed() {
        log("accept failed");
        try {
            Thread.sleep(100);
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        }
    }

    void log(String line) {
        if (logging) {
            System.out.println(line);
        }
    }
}
