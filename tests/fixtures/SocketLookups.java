import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;

/**
 * What a thread in a lookup looks like, and what others do meanwhile. The test preloads
 * `resolver.c`, whose lookups of hold-X.invalid wait until the FIFO X is opened and closed.
 */
public class SocketLookups {
    interface Call {
        Object run() throws Exception;
    }

    /** A lookup on its own thread, whose result `main` prints once the thread has ended. */
    static final class Lookup {
        final String label;
        final Thread thread;
        private String result;

        Lookup(boolean virtual, String label, Call c) {
            this.label = label;
            Runnable r = () -> result = answer(c)
                    + (Thread.currentThread().isInterrupted() ? " (interrupted)" : "");
            thread = virtual ? Thread.ofVirtual().start(r) : Thread.ofPlatform().start(r);
        }

        void print() throws InterruptedException {
            thread.join();
            System.out.println(label + " = " + result);
        }
    }

    static String answer(Call c) {
        try {
            Object o = c.run();
            return o instanceof Object[] a ? Arrays.toString(a) : String.valueOf(o);
        } catch (Exception e) {
            return "!" + e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static void p(String label, Call c) {
        System.out.println(label + " = " + answer(c));
    }

    /** Returns once a lookup waits on the FIFO. Closing it lets the lookup go on. */
    static FileOutputStream held(String name) throws IOException, InterruptedException {
        // An open of a FIFO with no partner stops every thread of a compiled program, so the
        // lookup has to have begun.
        Thread.sleep(200);
        return new FileOutputStream(name);
    }

    static void note(String s) {
        System.out.println(s);
    }

    static void held(boolean v) throws Exception {
        String name = v ? "av" : "a";
        Lookup t = new Lookup(v, "lookup", () -> InetAddress.getByName("hold-" + name + ".invalid"));
        var fifo = held(name);
        Thread.sleep(200);
        note("state " + t.thread.getState());
        t.thread.interrupt();
        Thread.sleep(200);
        note("after interrupt: alive " + t.thread.isAlive() + " interrupted " + t.thread.isInterrupted()
                + " state " + t.thread.getState());
        Lookup other = new Lookup(v, "same name", () -> InetAddress.getByName("hold-" + name + ".invalid"));
        Thread.sleep(200);
        note("second state " + other.thread.getState());
        other.thread.interrupt();
        Thread.sleep(200);
        note("second after interrupt: alive " + other.thread.isAlive() + " state " + other.thread.getState());
        p("another name meanwhile", () -> InetAddress.getByName("two.invalid"));
        p("a literal meanwhile", () -> InetAddress.getByName("1.2.3.4"));
        p("local host meanwhile", () -> InetAddress.getLocalHost());
        Lookup all = new Lookup(v, "all same name", () -> InetAddress.getAllByName("hold-" + name + ".invalid"));
        new Lookup(v, "other case", () -> InetAddress.getByName("Two.invalid")).print();
        fifo.close();
        t.print();
        other.print();
        all.print();
    }

    static void failing(boolean v) throws Exception {
        String name = v ? "fv" : "f";
        Lookup first = new Lookup(v, "first", () -> InetAddress.getByName("holdfail-" + name + ".invalid"));
        var fifo = held(name);
        Lookup second = new Lookup(v, "second", () -> InetAddress.getByName("holdfail-" + name + ".invalid"));
        Thread.sleep(200);
        fifo.close();
        first.print();
        second.print();
    }

    static void constructor(boolean v) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            String name = v ? "cv" : "c";
            Lookup z = new Lookup(v, "Socket(name)", () -> {
                try (Socket s = new Socket("hold-" + name + ".invalid", server.getLocalPort())) {
                    return s.getInetAddress();
                }
            });
            var fifo = held(name);
            Thread.sleep(200);
            note("state " + z.thread.getState());
            z.thread.interrupt();
            Thread.sleep(200);
            note("alive " + z.thread.isAlive());
            fifo.close();
            z.print();
        }
    }

    public static void main(String[] args) throws Exception {
        // A virtual thread in a lookup keeps its carrier on a JVM, so the others need more.
        System.setProperty("jdk.virtualThreadScheduler.parallelism", "8");
        System.setProperty("jdk.virtualThreadScheduler.maxPoolSize", "8");
        for (boolean v : new boolean[] {false, true}) {
            note("-- virtual " + v);
            held(v);
            new Lookup(v, "status set before", () -> {
                Thread.currentThread().interrupt();
                return InetAddress.getByName("one.invalid" + (v ? "." : ""));
            }).print();
            failing(v);
            constructor(v);
        }
        note("-- reverse");
        InetAddress five = InetAddress.getByName("127.0.0.5");
        Lookup r = new Lookup(false, "getHostName", () -> five.getHostName());
        var fifo = held("reverse");
        Thread.sleep(200);
        note("state " + r.thread.getState());
        Lookup r2 = new Lookup(false, "getHostName 2", () -> five.getHostName());
        p("toString meanwhile", () -> five);
        Thread.sleep(200);
        note("second state " + r2.thread.getState());
        p("another reverse meanwhile", () -> InetAddress.getByName("127.0.0.2").getHostName());
        fifo.close();
        // The name the reverse lookup gives is looked up in turn, which waits on the FIFO too.
        Thread.sleep(200);
        held("reverse").close();
        r.print();
        r2.print();
        p("after", () -> five);
    }
}
