import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Threads that wait in socket calls beside threads that run. Every step follows an event: a
 * count the ticker has reached, bytes that have arrived, or a thread that has ended.
 */
public class SocketThreads {
    static volatile long ticks;
    /** Written by another thread while this one waits, and deliberately not volatile. */
    static int plain;
    static volatile boolean stopped;

    /** Returns once the ticker has ticked {@code times} more. */
    static void afterTicks(long times) {
        long end = ticks + times;
        while (ticks < end) {
            Thread.yield();
        }
    }

    interface Action {
        void run() throws IOException;
    }

    static Thread start(boolean virtual, Action action) {
        Runnable body = () -> {
            try {
                action.run();
            } catch (IOException failed) {
                System.out.println("failed " + failed);
            }
        };
        return virtual ? Thread.ofVirtual().start(body) : Thread.ofPlatform().start(body);
    }

    /** A ticker keeps ticking while one thread is in accept, read or write. */
    static void beside(boolean virtual, InetAddress loop) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, loop)) {
            Socket[] accepted = new Socket[1];
            Thread acceptor = start(virtual, () -> accepted[0] = server.accept());
            afterTicks(200);
            System.out.println("accept waits " + acceptor.isAlive());
            Socket client = new Socket(loop, server.getLocalPort());
            acceptor.join();

            int[] got = new int[1];
            Thread reader = start(virtual, () -> got[0] = accepted[0].getInputStream().read());
            afterTicks(200);
            System.out.println("read waits " + reader.isAlive());
            client.getOutputStream().write(42);
            reader.join();
            System.out.println("read " + got[0]);

            // More than the two ends can hold, so the write cannot end before the reads.
            byte[] large = new byte[32 << 20];
            for (int i = 0; i < large.length; i++) {
                large[i] = (byte) (i % 251);
            }
            Thread writer = start(virtual, () -> client.getOutputStream().write(large));
            afterTicks(200);
            System.out.println("write waits " + writer.isAlive());
            InputStream in = accepted[0].getInputStream();
            byte[] piece = new byte[1 << 16];
            int total = 0;
            boolean same = true;
            while (total < large.length) {
                int count = in.read(piece);
                for (int i = 0; i < count; i++) {
                    same &= piece[i] == large[total + i];
                }
                total += count;
            }
            writer.join();
            System.out.println("written " + total + " " + same);
            client.close();
            accepted[0].close();
        }
    }

    /** A reader that always finds data still lets the ticker run. */
    static void flooded(InetAddress loop) throws IOException {
        try (ServerSocket server = new ServerSocket(0, 50, loop);
                Socket client = new Socket(loop, server.getLocalPort());
                Socket accepted = server.accept()) {
            OutputStream out = client.getOutputStream();
            InputStream in = accepted.getInputStream();
            byte[] chunk = new byte[30_000];
            long during = 0;
            for (int round = 0; round < 30; round++) {
                out.write(chunk);
                while (in.available() < chunk.length) {
                    Thread.yield();
                }
                // Every byte is here, so none of these reads waits.
                long before = ticks;
                for (int i = 0; i < chunk.length; i++) {
                    in.read();
                }
                during += ticks - before;
            }
            System.out.println("ticked beside a full reader " + (during > 0));
        }
    }

    /** Two readers of one socket, with two bytes that arrive at once: each gets one. */
    static void twoReaders(boolean virtual, InetAddress loop) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, loop);
                Socket client = new Socket(loop, server.getLocalPort());
                Socket accepted = server.accept()) {
            InputStream in = accepted.getInputStream();
            OutputStream out = client.getOutputStream();
            int[] got = new int[2];
            Thread first = start(virtual, () -> got[0] = in.read());
            Thread second = start(virtual, () -> got[1] = in.read());
            afterTicks(100);
            out.write(new byte[] {3, 4});
            first.join();
            second.join();
            System.out.println("two readers " + (got[0] + got[1]) + " " + (got[0] * got[1]));

            // And many bytes, one at a time, until the end of the stream.
            long[] sums = new long[2];
            int[] counts = new int[2];
            Thread[] readers = new Thread[2];
            for (int r = 0; r < 2; r++) {
                int me = r;
                readers[r] = start(virtual, () -> {
                    for (int b = in.read(); b >= 0; b = in.read()) {
                        sums[me] += b;
                        counts[me]++;
                    }
                });
            }
            for (int i = 0; i < 2000; i++) {
                out.write(i);
                if (i % 7 == 0) {
                    Thread.yield();
                }
            }
            client.close();
            readers[0].join();
            readers[1].join();
            System.out.println("shared " + (counts[0] + counts[1]) + " " + (sums[0] + sums[1]));
        }
    }

    /** Two writers of one socket: what one call writes is not mixed with the other's. */
    static void twoWriters(boolean virtual, InetAddress loop) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, loop);
                Socket client = new Socket(loop, server.getLocalPort());
                Socket accepted = server.accept()) {
            OutputStream out = client.getOutputStream();
            Thread[] writers = new Thread[2];
            for (int w = 0; w < 2; w++) {
                byte[] bytes = new byte[4 << 20];
                java.util.Arrays.fill(bytes, (byte) (w + 1));
                writers[w] = start(virtual, () -> out.write(bytes));
            }
            InputStream in = accepted.getInputStream();
            byte[] piece = new byte[1 << 16];
            int total = 0;
            int runs = 0;
            byte last = 0;
            while (total < 8 << 20) {
                int count = in.read(piece);
                for (int i = 0; i < count; i++) {
                    if (piece[i] != last) {
                        runs++;
                        last = piece[i];
                    }
                }
                total += count;
            }
            writers[0].join();
            writers[1].join();
            System.out.println("two writers " + total + " in " + runs + " runs");
        }
    }

    /** A field that another thread writes while this one waits in a socket call is read again. */
    static void readAfresh(boolean virtual, InetAddress loop) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, loop);
                Socket client = new Socket(loop, server.getLocalPort());
                Socket accepted = server.accept()) {
            InputStream in = accepted.getInputStream();
            OutputStream out = accepted.getOutputStream();
            InputStream far = client.getInputStream();
            plain = 0;
            // Writes the field only once this thread has read it and written a byte.
            Thread other = start(virtual, () -> {
                far.read();
                plain = 1;
                client.getOutputStream().write(0);
            });
            int before = plain;
            out.write(0);
            in.read();
            int after = plain;
            other.join();
            System.out.println("around a read " + before + " " + after);

            plain = 0;
            byte[] large = new byte[32 << 20];
            other = start(virtual, () -> {
                far.read();
                plain = 1;
                far.skipNBytes(large.length - 1);
            });
            before = plain;
            out.write(large);
            after = plain;
            other.join();
            System.out.println("around a write " + before + " " + after);
        }
    }

    /** Several connections at once, each served by its own thread. */
    static void echo(boolean virtual, InetAddress loop) throws Exception {
        int connections = 20;
        try (ServerSocket server = new ServerSocket(0, 50, loop)) {
            Thread[] servants = new Thread[connections];
            Thread acceptor = start(virtual, () -> {
                for (int i = 0; i < connections; i++) {
                    Socket peer = server.accept();
                    servants[i] = start(virtual, () -> {
                        try (peer) {
                            peer.getInputStream().transferTo(peer.getOutputStream());
                        }
                    });
                }
            });
            Thread[] clients = new Thread[connections];
            String[] replies = new String[connections];
            for (int i = 0; i < connections; i++) {
                int me = i;
                clients[i] = start(virtual, () -> {
                    try (Socket socket = new Socket(loop, server.getLocalPort())) {
                        InputStream in = socket.getInputStream();
                        StringBuilder reply = new StringBuilder();
                        for (int round = 0; round < 5; round++) {
                            byte[] line = ("client " + me + " round " + round + ";").getBytes();
                            socket.getOutputStream().write(line);
                            reply.append(new String(in.readNBytes(line.length)));
                        }
                        replies[me] = reply.toString();
                    }
                });
            }
            for (Thread client : clients) {
                client.join();
            }
            acceptor.join();
            for (Thread servant : servants) {
                servant.join();
            }
            for (String reply : replies) {
                System.out.println(reply);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress loop = InetAddress.getLoopbackAddress();
        Thread ticker = new Thread(() -> {
            while (!stopped) {
                ticks++;
                Thread.yield();
            }
        });
        ticker.setDaemon(true);
        ticker.start();
        for (boolean virtual : new boolean[] {false, true}) {
            System.out.println("virtual " + virtual);
            beside(virtual, loop);
            twoReaders(virtual, loop);
            twoWriters(virtual, loop);
            readAfresh(virtual, loop);
            echo(virtual, loop);
        }
        flooded(loop);
        stopped = true;
        ticker.join();
    }
}
