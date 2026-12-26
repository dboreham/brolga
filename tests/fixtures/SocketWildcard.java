import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;

/**
 * Connects to the wildcard address, which goes to the address of the machine's name. With
 * arguments, the test names the machine hold-a.invalid in `resolver.c`, so that the lookup waits.
 */
public class SocketWildcard {
    interface Call {
        Object run() throws Exception;
    }

    static String answer(Call c) {
        try {
            return String.valueOf(c.run());
        } catch (UnknownHostException e) {
            // The JVM's message here holds the hash code of one of its own objects.
            return "!UnknownHostException";
        } catch (Exception e) {
            return "!" + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    static void p(String label, Call c) {
        System.out.println(label + " = " + answer(c));
    }

    static String ends(Socket s) {
        return s.getInetAddress() + " from " + s.getLocalAddress();
    }

    static void connects(String bound) throws Exception {
        for (String to : new String[] {"0.0.0.0", "::"}) {
            InetAddress any = InetAddress.ofLiteral(to);
            try (ServerSocket server = new ServerSocket(0, 50, InetAddress.ofLiteral(bound))) {
                int port = server.getLocalPort();
                p(bound + " made to " + to, () -> {
                    try (Socket s = new Socket(any, port)) {
                        return ends(s);
                    }
                });
                Socket s = new Socket();
                p(bound + " connect to " + to, () -> {
                    s.connect(new InetSocketAddress(any, port), 10_000);
                    return ends(s);
                });
                System.out.println("closed " + s.isClosed() + " connected " + s.isConnected());
                p("again", () -> {
                    s.connect(new InetSocketAddress(any, port));
                    return ends(s);
                });
                s.close();
            }
        }
    }

    static void plain() throws Exception {
        connects("127.0.0.1");
        connects("::1");
        connects("0.0.0.0");
        String own;
        try {
            own = InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException unknown) {
            System.out.println("no address of its own");
            return;
        }
        connects(own);
        try (ServerSocket server = new ServerSocket(0)) {
            try (Socket s = new Socket("::", server.getLocalPort())) {
                System.out.println(s.getInetAddress() == InetAddress.getLocalHost());
                System.out.println(s.getRemoteSocketAddress().toString().replaceAll("\\d+$", "P"));
            }
        }
    }

    static void held(String what, boolean virtual) throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            var to = new InetSocketAddress(InetAddress.ofLiteral("0.0.0.0"), server.getLocalPort());
            Socket s = new Socket();
            int limit = what.equals("timeout") ? 100 : 0;
            String[] result = new String[1];
            Runnable r = () -> result[0] = answer(() -> {
                s.connect(to, limit);
                return s.getInetAddress();
            }) + (Thread.currentThread().isInterrupted() ? " (interrupted)" : "");
            Thread t = virtual ? Thread.ofVirtual().start(r) : Thread.ofPlatform().start(r);
            // An open of a FIFO with no partner stops every thread of a compiled program, so the
            // lookup has to have begun.
            Thread.sleep(200);
            var fifo = new FileOutputStream("a");
            Thread.sleep(300);
            System.out.println("alive " + t.isAlive() + " " + t.getState() + " connected " + s.isConnected()
                    + " closed " + s.isClosed() + " " + s);
            p("option meanwhile", () -> s.getTcpNoDelay());
            if (what.equals("close")) {
                s.close();
                Thread.sleep(200);
                System.out.println("after close: alive " + t.isAlive() + " closed " + s.isClosed());
            }
            if (what.equals("interrupt")) {
                t.interrupt();
                Thread.sleep(200);
                System.out.println("after interrupt: alive " + t.isAlive() + " closed " + s.isClosed());
            }
            fifo.close();
            t.join();
            System.out.println(result[0] + " closed " + s.isClosed());
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            plain();
        } else {
            held(args[0], args[1].equals("virtual"));
        }
    }
}
