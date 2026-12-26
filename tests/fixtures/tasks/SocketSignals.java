import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

/** Waits on a socket until a stop signal or an exit ends it. */
public class SocketSignals {
    static final InetAddress LOOP = InetAddress.getLoopbackAddress();

    interface Action {
        void run() throws IOException;
    }

    static void start(Action action) {
        Thread thread = new Thread(() -> {
            try {
                action.run();
            } catch (IOException ended) {
                // A call that a close ended has nothing to say.
            }
        });
        // The launcher runs main on a virtual thread, whose threads are daemons unless told.
        thread.setDaemon(false);
        thread.start();
    }

    static void turns() {
        for (int i = 0; i < 100; i++) {
            Thread.yield();
        }
    }

    static void addHook() {
        hook(() -> {});
    }

    /** A hook that does {@code action} and then says that it ran. */
    static void hook(Action action) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                action.run();
            } catch (IOException failed) {
                System.out.println("hook failed " + failed);
            }
            System.out.println("hook ran");
        }));
    }

    /** Prints "ready" once the thread that calls this waits, or has had the turns to. */
    static void readyOnceWaiting() {
        start(() -> {
            turns();
            System.out.println("ready");
        });
    }

    static void join(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static void main(String[] args) throws IOException {
        String mode = args[0];
        if (mode.endsWith("-hook")) {
            addHook();
        }
        ServerSocket server = new ServerSocket(0, 50, LOOP);
        Thread main = Thread.currentThread();
        switch (mode) {
            case "main-accept-hook" -> {
                readyOnceWaiting();
                server.accept();
                System.out.println("unreached");
            }
            case "hook-closes" -> {
                // The close ends main's accept, and main goes on beside the hook.
                hook(() -> {
                    server.close();
                    join(main);
                });
                readyOnceWaiting();
                try {
                    server.accept();
                } catch (SocketException closed) {
                    System.out.println("main: " + closed.getMessage());
                }
            }
            case "hook-connects" -> {
                // Main serves the hook.
                hook(() -> {
                    try (Socket client = new Socket(LOOP, server.getLocalPort())) {
                        System.out.println("hook got " + client.getInputStream().read());
                    }
                    join(main);
                });
                readyOnceWaiting();
                try (Socket peer = server.accept()) {
                    peer.getOutputStream().write(5);
                }
            }
            case "write-hook" -> {
                Socket client = new Socket(LOOP, server.getLocalPort());
                readyOnceWaiting();
                // Nothing reads, so this stays.
                client.getOutputStream().write(new byte[32 << 20]);
                System.out.println("unreached");
            }
            case "connect-hook" -> {
                ServerSocket full = new ServerSocket(0, 1, LOOP);
                InetSocketAddress at = new InetSocketAddress(LOOP, full.getLocalPort());
                List<Socket> queued = new ArrayList<>();
                while (queued.size() < 20) {
                    Socket next = new Socket();
                    try {
                        next.connect(at, 200);
                        queued.add(next);
                    } catch (SocketTimeoutException waits) {
                        break;
                    }
                }
                readyOnceWaiting();
                new Socket().connect(at);
                System.out.println("unreached " + queued.size());
            }
            case "daemon-write" -> {
                Socket client = new Socket(LOOP, server.getLocalPort());
                Thread writer = new Thread(() -> {
                    try {
                        client.getOutputStream().write(new byte[32 << 20]);
                        System.out.println("unreached");
                    } catch (IOException ended) {
                        System.out.println("unreached " + ended);
                    }
                });
                writer.setDaemon(true);
                writer.start();
                turns();
                System.out.println("main ends");
            }
            case "accept", "accept-hook" -> {
                // One thread that is not a daemon, in a wait that nothing here ends.
                start(() -> server.accept());
                turns();
                System.out.println("ready");
            }
            case "read", "read-hook" -> {
                Socket client = new Socket(LOOP, server.getLocalPort());
                System.out.println("ready");
                System.out.println("unreached " + client.getInputStream().read());
            }
            case "linger-hook" -> {
                Socket client = new Socket(LOOP, server.getLocalPort());
                Socket peer = server.accept();
                client.setSoLinger(true, 600);
                // The peer reads nothing, so this fills both ends and stays.
                start(() -> client.getOutputStream().write(new byte[32 << 20]));
                turns();
                start(() -> {
                    turns();
                    System.out.println("ready");
                });
                client.close();
                server.accept();
                System.out.println("unreached " + peer);
            }
            case "exit" -> {
                addHook();
                Socket client = new Socket(LOOP, server.getLocalPort());
                start(() -> System.out.println("unreached " + client.getInputStream().read()));
                start(() -> {
                    server.accept();
                    server.accept();
                    System.out.println("unreached");
                });
                turns();
                System.out.println("exiting");
                System.exit(7);
            }
            default -> throw new IllegalArgumentException(mode);
        }
    }
}
