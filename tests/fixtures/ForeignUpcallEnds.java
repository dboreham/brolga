import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.util.concurrent.locks.LockSupport;
import static java.lang.foreign.ValueLayout.*;

// One way for a callback to end or to wait, picked by the arguments: what it does, what is
// registered for the shutdown, what the other thread does, and which stop signals come.
public class ForeignUpcallEnds {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());

    static String op;
    static String registered;
    static String others;
    static String signals;

    static final Object HELD = new Object();
    static ServerSocket server;
    static Socket peer;

    static void daemon(Runnable body) {
        Thread thread = new Thread(body);
        thread.setDaemon(true);
        thread.start();
    }

    static void forGood() {
        try {
            Thread.sleep(1_000_000_000L);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static class Slow {
        static {
            forGood();
        }

        static void touch() {
        }
    }

    static ServerSocket listen() throws IOException {
        return new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
    }

    static void startOther() throws Exception {
        switch (others) {
            case "none" -> {}
            case "sleeps" -> daemon(ForeignUpcallEnds::forGood);
            case "io" -> {
                ServerSocket idle = listen();
                daemon(() -> {
                    try {
                        idle.accept();
                    } catch (IOException e) {
                        throw new AssertionError(e);
                    }
                });
            }
            case "waits" -> daemon(() -> {
                Object never = new Object();
                synchronized (never) {
                    try {
                        never.wait();
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                }
            });
            default -> throw new AssertionError(others);
        }
    }

    // What a case needs before the callback.
    static void prepare() throws Exception {
        switch (op) {
            case "monitor" -> daemon(() -> {
                synchronized (HELD) {
                    forGood();
                }
            });
            case "class-init" -> daemon(Slow::touch);
            case "accept", "accept-limit" -> {
                server = listen();
                server.setSoTimeout(op.equals("accept") ? 0 : 20);
                if (op.equals("accept")) {
                    peer = new Socket(server.getInetAddress(), server.getLocalPort());
                }
            }
            case "socket-read" -> {
                ServerSocket one = listen();
                Socket from = new Socket(one.getInetAddress(), one.getLocalPort());
                peer = one.accept();
                peer.setSoTimeout(20);
            }
            default -> {}
        }
    }

    static String waited(long start) {
        return System.nanoTime() - start >= 20_000_000 ? "waited" : "early";
    }

    static String act() throws Exception {
        Thread current = Thread.currentThread();
        long start = System.nanoTime();
        switch (op) {
            case "halt" -> Runtime.getRuntime().halt(4);
            case "exit" -> System.exit(3);
            case "uncaught" -> throw new IllegalStateException("from the callback");
            case "sleep" -> {
                Thread.sleep(20);
                return waited(start);
            }
            case "yield" -> Thread.yield();
            case "wait" -> {
                synchronized (current) {
                    current.notifyAll();
                    new Object[0].clone();
                }
                Object never = new Object();
                synchronized (never) {
                    never.wait();
                }
            }
            case "wait-limit" -> {
                Object never = new Object();
                synchronized (never) {
                    never.wait(20);
                }
                return waited(start);
            }
            case "park" -> LockSupport.park();
            case "park-limit" -> LockSupport.parkNanos(20_000_000);
            // A permit ends both at once, and only one of them.
            case "park-permit" -> {
                LockSupport.unpark(current);
                LockSupport.park();
                LockSupport.unpark(current);
                LockSupport.parkNanos(20_000_000_000L);
                LockSupport.parkNanos(20_000_000);
                long millis = (System.nanoTime() - start) / 1_000_000;
                return millis >= 20 && millis < 10_000 ? "in time" : "after " + millis + " ms";
            }
            case "join" -> current.join();
            case "join-limit" -> {
                current.join(20);
                return waited(start);
            }
            case "monitor" -> {
                synchronized (HELD) {
                    return "entered";
                }
            }
            case "class-init" -> Slow.touch();
            case "queue" -> new ReferenceQueue<>().remove();
            // The collection that the wait makes clears the reference and ends it.
            case "queue-cleared" -> {
                ReferenceQueue<Object> queue = new ReferenceQueue<>();
                WeakReference<Object> weak = new WeakReference<>(new Object(), queue);
                return queue.remove() == weak ? "cleared" : "another";
            }
            case "queue-limit" -> {
                return new ReferenceQueue<>().remove(20) + ", " + waited(start);
            }
            case "accept", "accept-limit" -> {
                try {
                    server.accept();
                } catch (SocketTimeoutException e) {
                    return "timed out";
                }
                return "accepted";
            }
            case "socket-read" -> {
                try {
                    peer.getInputStream().read();
                } catch (SocketTimeoutException e) {
                    return "timed out";
                }
                return "read";
            }
            case "read-nonblocking" -> {
                call("nonblocking_input");
                try {
                    System.in.read();
                } catch (IOException e) {
                    return "refused";
                }
                return "read";
            }
            // Descriptor 0, which holds the pipe by then.
            case "write-nonblocking" -> {
                call("full_input");
                try {
                    new FileOutputStream(FileDescriptor.in).write('x');
                } catch (IOException e) {
                    return "refused";
                }
                return "wrote";
            }
            default -> throw new AssertionError(op);
        }
        return "returned";
    }

    static void call(String function) {
        try {
            LINKER.downcallHandle(LIB.find(function).orElseThrow(), FunctionDescriptor.ofVoid())
                    .invokeExact(); // the signal's call
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static void stopSignal() {
        call("raise_term");
    }

    static void callback() {
        System.out.println("in");
        if (!signals.equals("none")) {
            stopSignal();
        }
        String result;
        try {
            result = act();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        if (signals.equals("two")) {
            stopSignal();
        }
        System.out.println(result);
    }

    static void callC() {
        try {
            MethodHandle target = MethodHandles.lookup().findStatic(
                    ForeignUpcallEnds.class, "callback", MethodType.methodType(void.class));
            MemorySegment stub =
                    LINKER.upcallStub(target, FunctionDescriptor.ofVoid(), Arena.global());
            LINKER.downcallHandle(LIB.find("run").orElseThrow(), FunctionDescriptor.ofVoid(ADDRESS))
                    .invokeExact(stub);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Exception {
        op = args[0];
        registered = args[1];
        others = args[2];
        signals = args[3];
        switch (registered) {
            case "hook" -> Runtime.getRuntime()
                    .addShutdownHook(new Thread(() -> System.out.println("hook")));
            case "in-hook" -> Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                System.out.println("hook");
                callC();
            }));
            case "deletion" -> new File(args[4]).deleteOnExit();
            case "nothing" -> {}
            default -> throw new AssertionError(registered);
        }
        prepare();
        startOther();
        // The other threads get to where they wait.
        Thread.sleep(20);
        if (registered.equals("in-hook")) {
            return;
        }
        callC();
        // The shutdown of a pending signal begins here.
        while (!signals.equals("none")) {
            Thread.sleep(10);
        }
    }
}
