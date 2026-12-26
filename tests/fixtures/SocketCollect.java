import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;

/**
 * Collections that run while threads wait in socket calls, each with arrays that nothing but
 * the call refers to.
 */
public class SocketCollect {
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

    static Object kept;

    /** Lets the other threads reach their waits, then allocates and collects. */
    static void churn() {
        for (int i = 0; i < 20; i++) {
            Thread.yield();
        }
        for (int i = 0; i < 100; i++) {
            byte[] bytes = new byte[64];
            Arrays.fill(bytes, (byte) 0x55);
            int[] ints = new int[3];
            ints[0] = i;
            kept = new Object[] {bytes, ints, new byte[16]};
        }
        System.gc();
    }

    static byte[] pattern(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (i % 251);
        }
        return bytes;
    }

    static void waits(boolean virtual) throws Exception {
        InetAddress loop = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, loop)) {
            Socket[] accepted = new Socket[1];
            Thread acceptor = start(virtual, () -> accepted[0] = server.accept());
            churn();
            Socket client = new Socket(loop, server.getLocalPort());
            acceptor.join();
            System.out.println("accepted " + accepted[0].getInetAddress());

            InputStream in = accepted[0].getInputStream();
            Thread reader = start(virtual, () -> {
                byte[] into = new byte[8];
                int count = in.read(into);
                System.out.println("read " + count + " " + Arrays.toString(into));
            });
            churn();
            client.getOutputStream().write(new byte[] {1, 2, 3});
            reader.join();

            Thread writer =
                    start(virtual, () -> client.getOutputStream().write(pattern(16 << 20)));
            churn();
            byte[] got = in.readNBytes(16 << 20);
            writer.join();
            System.out.println("written " + Arrays.equals(got, pattern(16 << 20)));
            client.close();
            accepted[0].close();
        }
    }

    public static void main(String[] args) throws Exception {
        waits(false);
        waits(true);
    }
}
