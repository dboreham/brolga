import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** A supervisor stops each timed operation, makes it ready, and resumes it past its deadline. */
public class SocketDeadline {
    static volatile long started;
    static volatile String result;

    public static void main(String[] args) throws Exception {
        var control = new BufferedReader(new InputStreamReader(System.in));
        for (String kind : new String[] {"read", "connect", "accept"}) {
            for (boolean busy : new boolean[] {false, true}) {
                boolean again;
                do {
                    System.out.println("prepare " + kind + " " + busy);
                    int port = Integer.parseInt(control.readLine());
                    try (Socket socket = new Socket(); ServerSocket listener = new ServerSocket(0)) {
                        if (kind.equals("read")) socket.connect(new InetSocketAddress("127.0.0.1", port));
                        socket.setSoTimeout(1000);
                        listener.setSoTimeout(1000);
                        result = null;
                        started = 0;
                        Thread operation = Thread.ofVirtual().start(() -> {
                            try {
                                started = System.currentTimeMillis();
                                switch (kind) {
                                    case "read" -> result = "read " + socket.getInputStream().read();
                                    case "connect" -> {
                                        socket.connect(new InetSocketAddress("127.0.0.1", port), 1000);
                                        result = "connected";
                                    }
                                    default -> {
                                        try (Socket accepted = listener.accept()) {
                                            result = "accepted " + accepted.getInputStream().read();
                                        }
                                    }
                                }
                            } catch (Exception e) {
                                result = e.getClass().getSimpleName();
                            }
                        });
                        // A timed virtual socket wait is visible before the supervisor stops us.
                        while (operation.isAlive() && operation.getState() != Thread.State.TIMED_WAITING) {
                            Thread.yield();
                        }
                        System.out.println("armed " + started + " " + listener.getLocalPort());
                        System.out.flush();
                        if (busy) {
                            while (operation.isAlive()) Thread.yield();
                        }
                        operation.join();
                        System.out.println("result " + kind + " " + busy + " " + result);
                        System.out.flush();
                        again = control.readLine().equals("retry");
                    }
                } while (again);
            }
        }
    }
}
