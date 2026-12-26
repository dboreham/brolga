import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// A callback from C waits for sockets while another thread is ready to run all the time.
public class ForeignUpcallSockets {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());
    static final FunctionDescriptor UNARY = FunctionDescriptor.of(JAVA_LONG, JAVA_LONG);

    static ServerSocket server;
    static volatile boolean over;

    static long serve(long port) {
        try (Socket peer = server.accept()) {
            InputStream in = peer.getInputStream();
            System.out.println("read " + (char) in.read() + (char) in.read() + " then " + in.read());
        } catch (IOException e) {
            System.out.println("serve: " + e);
        }
        return port;
    }

    static long timeOut(long millis) {
        long start = System.nanoTime();
        try {
            server.setSoTimeout((int) millis);
            server.accept();
        } catch (SocketTimeoutException e) {
            System.out.println("accept: " + e.getMessage());
        } catch (IOException e) {
            System.out.println("accept: " + e);
        }
        try (Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
                Socket accepted = server.accept()) {
            client.setSoTimeout((int) millis);
            client.getInputStream().read();
        } catch (SocketTimeoutException e) {
            System.out.println("read: " + e.getMessage());
        } catch (IOException e) {
            System.out.println("read: " + e);
        }
        return System.nanoTime() - start >= 2 * millis * 1_000_000 ? 1 : 0;
    }

    static long lookUpAndLinger(long seconds) {
        try (Socket client = new Socket(InetAddress.getByName("localhost"), server.getLocalPort());
                Socket accepted = server.accept()) {
            System.out.println("localhost " + client.getInetAddress().isLoopbackAddress());
            client.setSoLinger(true, (int) seconds);
            client.getOutputStream().write(7);
            client.close();
            System.out.println("lingered " + accepted.getInputStream().read());
        } catch (IOException e) {
            System.out.println("linger: " + e);
        }
        return seconds;
    }

    static long call(Arena arena, String function, String target, long value) throws Throwable {
        MethodHandle java = MethodHandles.lookup()
                .findStatic(ForeignUpcallSockets.class, target, MethodType.methodType(long.class, long.class));
        MethodHandle c = LINKER.downcallHandle(
                LIB.find(function).orElseThrow(), FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
        return (long) c.invokeExact(LINKER.upcallStub(java, UNARY, arena), value);
    }

    public static void main(String[] args) throws Throwable {
        switch (args.length == 0 ? "" : args[0]) {
            case "virtual" -> onAVirtualThread();
            case "queued" -> behindAnotherRead(0);
            case "queued-with-a-limit" -> behindAnotherRead(30);
            default -> sockets();
        }
    }

    static void sockets() throws Throwable {
        Thread ready = new Thread(() -> {
            while (!over) {
                Thread.yield();
            }
        });
        ready.start();
        try (Arena arena = Arena.ofShared()) {
            server = new ServerSocket(0);
            int port = server.getLocalPort();
            System.out.println("served " + (call(arena, "apply_with_a_peer", "serve", port) == port));
            System.out.println("waited " + call(arena, "apply", "timeOut", 30));
            server.setSoTimeout(0);
            System.out.println("closed " + call(arena, "apply", "lookUpAndLinger", 5));
            server.close();
        }
        over = true;
        ready.join();
        System.out.println("done");
    }

    // A JVM needs a second carrier for this: the callback keeps the one that its thread runs on.
    static void onAVirtualThread() throws Exception {
        server = new ServerSocket(0);
        int port = server.getLocalPort();
        Thread.ofVirtual().start(() -> {
            try (Arena arena = Arena.ofShared()) {
                System.out.println("on a virtual thread "
                        + (call(arena, "apply_with_a_peer", "serve", port) == port));
            } catch (Throwable e) {
                throw new AssertionError(e);
            }
        }).join();
        server.close();
    }

    static Socket silent;

    static long readSilent(long value) {
        try {
            return silent.getInputStream().read();
        } catch (IOException e) {
            System.out.println("queued: " + e.getMessage());
            return -value;
        }
    }

    // The first read of the socket belongs to a thread that can't run during the callback.
    static void behindAnotherRead(int timeout) throws Throwable {
        server = new ServerSocket(0);
        silent = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
        Thread first = new Thread(() -> readSilent(1));
        first.setDaemon(true);
        first.start();
        // Its state says RUNNABLE while it reads, so time has to do.
        Thread.sleep(100);
        silent.setSoTimeout(timeout);
        try (Arena arena = Arena.ofShared()) {
            System.out.println("read " + call(arena, "apply", "readSilent", 2));
        }
    }
}
