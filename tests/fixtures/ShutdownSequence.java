import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.LineNumberReader;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;

/**
 * The shutdown sequence a signal, {@code exit} or the end of the last thread begins: the hooks
 * run beside the program's threads, which keep running, and the process ends when the hooks
 * end, as {@code Runtime.addShutdownHook} documents. The mode comes from {@code MODE}. Every
 * wait between threads is a handshake, so the output does not depend on timing.
 */
public class ShutdownSequence {
    static volatile boolean hookStarted;
    static volatile boolean releaseHook;
    static volatile boolean daemonAdvanced;
    static volatile boolean mainDone;
    static final Object LOCK = new Object();
    static int first;
    static int second;

    static void hook(String name, Runnable body) {
        Runtime.getRuntime().addShutdownHook(new Thread(body, name));
    }

    static void awaitHook() {
        while (!hookStarted) {
            Thread.onSpinWait();
        }
    }

    static void awaitMain() {
        while (!mainDone) {
            Thread.onSpinWait();
        }
    }

    static void spin() {
        while (true) {
            Thread.onSpinWait();
        }
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    interface Transfer {
        void run() throws IOException;
    }

    /** Runs {@code transfer} and prints how it ended. */
    static void report(String name, Transfer transfer) {
        String end = "returned";
        try {
            transfer.run();
        } catch (IOException e) {
            end = e.toString();
        }
        synchronized (LOCK) {
            System.out.println(name + ": " + end);
        }
    }

    static Thread start(boolean daemon, Runnable body) {
        Thread thread = new Thread(body);
        thread.setDaemon(daemon);
        thread.start();
        return thread;
    }

    /** How many of the next {@code length} bytes of {@code in} are {@code wanted}. */
    static int count(RandomAccessFile in, int length, char wanted) {
        byte[] read = new byte[length];
        try {
            in.readFully(read);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int found = 0;
        for (byte b : read) {
            if (b == wanted) {
                found++;
            }
        }
        return found;
    }

    /** Opens {@code path} while a hook does {@code rest} over and over until main is done. */
    static void opensFor(Runnable rest, String path) throws IOException {
        hook("hook", () -> {
            hookStarted = true;
            while (!mainDone) {
                rest.run();
            }
            System.out.println("hook-end");
        });
        System.out.println("ready");
        awaitHook();
        try (FileOutputStream out = new FileOutputStream(path)) {
            out.write(1);
        }
        System.out.println("main-opened");
        mainDone = true;
    }

    public static void main(String[] args) throws Exception {
        switch (System.getenv("MODE")) {
            // A hook that waits for main, while main keeps running beside it.
            case "continues" -> {
                hook("hook", () -> {
                    System.out.println("hook-start");
                    hookStarted = true;
                    while (!releaseHook) {
                        Thread.onSpinWait();
                    }
                    System.out.println("hook-end");
                });
                System.out.println("ready");
                awaitHook();
                System.out.println("main-during-hook");
                releaseHook = true;
                spin();
            }
            // main returns while a hook is still running.
            case "mainReturns" -> {
                hook("hook", () -> {
                    System.out.println("hook-start");
                    hookStarted = true;
                    sleep(400);
                    System.out.println("hook-end");
                });
                System.out.println("ready");
                awaitHook();
                System.out.println("main-return");
            }
            // The signal comes while main sleeps holding a lock between two writes.
            case "synchronized" -> {
                hook("hook", () -> {
                    synchronized (LOCK) {
                        System.out.println("hook-values " + first + " " + second);
                    }
                });
                synchronized (LOCK) {
                    first = 1;
                    System.out.println("ready");
                    sleep(400);
                    second = 1;
                }
                spin();
            }
            // A hook waits for a lock main holds through a long library call.
            case "longLibrary" -> {
                int[] values = new int[5_000_000];
                for (int i = 0; i < values.length; i++) {
                    values[i] = values.length - i;
                }
                hook("hook", () -> {
                    System.out.println("hook-enter");
                    hookStarted = true;
                    synchronized (LOCK) {
                        System.out.println("hook-sorted "
                                + (values[0] == 1 && values[values.length - 1] == values.length));
                    }
                });
                synchronized (LOCK) {
                    System.out.println("ready");
                    awaitHook();
                    Arrays.sort(values);
                    System.out.println("sort-finished");
                }
                spin();
            }
            // main holds the lock a hook wants for good: only SIGKILL ends the process.
            case "lockForever" -> {
                hook("hook", () -> {
                    System.out.println("hook-enter");
                    synchronized (LOCK) {
                        System.out.println("hook-got-lock");
                    }
                });
                synchronized (LOCK) {
                    System.out.println("ready");
                    spin();
                }
            }
            // A hook that calls exit blocks for good, so the shutdown never finishes.
            case "hookExit" -> {
                hook("exit-hook", () -> {
                    System.out.println("exit-hook");
                    hookStarted = true;
                    System.exit(7);
                });
                hook("other-hook", () -> {
                    awaitHook();
                    System.out.println("other-hook");
                });
                System.out.println("ready");
                spin();
            }
            // exit during the shutdown blocks its caller, and the first cause sets the status.
            case "mainExit" -> {
                hook("hook", () -> {
                    System.out.println("hook-start");
                    hookStarted = true;
                    sleep(400);
                    System.out.println("hook-end");
                });
                System.out.println("ready");
                awaitHook();
                System.out.println("main-exit");
                System.exit(7);
            }
            case "hookHalt" -> {
                hook("hook", () -> {
                    System.out.println("hook-halt");
                    Runtime.getRuntime().halt(7);
                });
                System.out.println("ready");
                spin();
            }
            // halt ends the process while a hook sleeps.
            case "mainHalt" -> {
                hook("hook", () -> {
                    System.out.println("hook-start");
                    hookStarted = true;
                    sleep(1000);
                    System.out.println("hook-end");
                });
                System.out.println("ready");
                awaitHook();
                System.out.println("main-halt");
                Runtime.getRuntime().halt(9);
            }
            // The test signals again once the hook has started; nothing changes.
            case "secondSignal" -> {
                hook("hook", () -> {
                    System.out.println("hook-start");
                    hookStarted = true;
                    sleep(600);
                    System.out.println("hook-end");
                });
                System.out.println("ready");
                spin();
            }
            // A daemon thread runs beside the hook, and the process does not wait for it.
            case "daemon" -> {
                start(true, () -> {
                    awaitHook();
                    daemonAdvanced = true;
                    spin();
                });
                hook("hook", () -> {
                    System.out.println("hook-start");
                    hookStarted = true;
                    long until = System.nanoTime() + 2_000_000_000L;
                    while (!daemonAdvanced && System.nanoTime() < until) {
                        Thread.onSpinWait();
                    }
                    System.out.println("daemon-advanced " + daemonAdvanced);
                });
                System.out.println("ready");
                spin();
            }
            // exit while another thread is ready and never blocks.
            case "exitSpinning" -> {
                CountDownLatch go = new CountDownLatch(1);
                hook("hook", () -> System.out.println("hook"));
                start(false, () -> {
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    spin();
                });
                System.out.println("exit");
                go.countDown();
                System.exit(7);
            }
            // A worker is the last thread to end, while a daemon never blocks.
            case "workerLastDaemonSpins" -> {
                CountDownLatch go = new CountDownLatch(1);
                hook("hook", () -> System.out.println("hook"));
                start(true, () -> {
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    spin();
                });
                start(false, () -> {
                    sleep(200);
                    System.out.println("worker-end");
                    go.countDown();
                });
                System.out.println("main-return");
            }
            // The signal comes while main waits for a line that never comes.
            case "prompt" -> {
                hook("hook", () -> System.out.println("hook"));
                BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
                System.out.println("ready");
                System.out.println("read " + in.readLine());
            }
            // A hook closes the stream main waits to read and opens another file. main still reads
            // the FIFO, and the other file is whole.
            case "closedWhileReading" -> {
                String fifo = System.getenv("FIFO");
                File other = new File(fifo + ".other");
                try (FileOutputStream out = new FileOutputStream(other)) {
                    out.write("other".getBytes());
                }
                // It holds both ends, so no open of the FIFO waits.
                RandomAccessFile ends = new RandomAccessFile(fifo, "rw");
                FileInputStream in = new FileInputStream(fifo);
                hook("hook", () -> {
                    try {
                        in.close();
                        FileInputStream otherIn = new FileInputStream(other);
                        sleep(100);
                        ends.write("fifo".getBytes());
                        awaitMain();
                        System.out.println("hook " + new String(otherIn.readAllBytes()));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                System.out.println("ready");
                byte[] bytes = new byte[64];
                int count = in.read(bytes);
                System.out.println("main " + new String(bytes, 0, count));
                mainDone = true;
            }
            // The same for a write that waits for room: every byte reaches the FIFO.
            case "closedWhileWriting" -> {
                String fifo = System.getenv("FIFO");
                File other = new File(fifo + ".other");
                RandomAccessFile ends = new RandomAccessFile(fifo, "rw");
                FileOutputStream out = new FileOutputStream(fifo);
                byte[] bytes = new byte[100_000];
                Arrays.fill(bytes, (byte) 'x');
                hook("hook", () -> {
                    try {
                        out.close();
                        FileOutputStream otherOut = new FileOutputStream(other);
                        sleep(100);
                        byte[] read = new byte[bytes.length];
                        ends.readFully(read);
                        awaitMain();
                        otherOut.close();
                        System.out.println("hook " + Arrays.equals(read, bytes)
                                + " " + other.length());
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                System.out.println("ready");
                out.write(bytes);
                System.out.println("main wrote");
                mainDone = true;
            }
            // The same for the standard streams, which a hook closes through another stream on them.
            case "closedStandardIn" -> {
                FileInputStream in = new FileInputStream(FileDescriptor.in);
                hook("hook", () -> {
                    try {
                        new FileInputStream(FileDescriptor.in).close();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    awaitMain();
                });
                System.out.println("ready");
                byte[] bytes = new byte[64];
                int count = in.read(bytes);
                System.out.println("main " + new String(bytes, 0, count));
                mainDone = true;
            }
            case "closedStandardOut" -> {
                byte[] bytes = new byte[1_000_000];
                Arrays.fill(bytes, (byte) 'x');
                hook("hook", () -> {
                    try {
                        new FileOutputStream(FileDescriptor.out).close();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    awaitMain();
                });
                System.out.println("ready");
                System.out.write(bytes, 0, bytes.length);
                mainDone = true;
            }
            // close returns at once, but a transfer under way keeps its end of the FIFO open: the
            // hook's write still has a reader until main's read ends.
            case "closedOnlyReader" -> {
                RandomAccessFile ends = new RandomAccessFile(System.getenv("FIFO"), "rw");
                FileInputStream in = new FileInputStream(System.getenv("FIFO"));
                FileOutputStream out = new FileOutputStream(System.getenv("FIFO"));
                ends.close();
                hook("hook", () -> {
                    report("close", () -> in.close());
                    report("read after close", () -> in.read());
                    report("write", () -> out.write("fifo".getBytes()));
                    hookStarted = true;
                    awaitMain();
                });
                System.out.println("ready");
                byte[] bytes = new byte[64];
                int count = in.read(bytes);
                awaitHook();
                System.out.println("main " + new String(bytes, 0, count));
                report("main's next read", () -> in.read());
                mainDone = true;
            }
            // The same for the only writer: the reader gets every byte, then the end.
            case "closedOnlyWriter" -> {
                RandomAccessFile ends = new RandomAccessFile(System.getenv("FIFO"), "rw");
                FileInputStream in = new FileInputStream(System.getenv("FIFO"));
                FileOutputStream out = new FileOutputStream(System.getenv("FIFO"));
                ends.close();
                byte[] bytes = new byte[100_000];
                hook("hook", () -> {
                    report("close", () -> out.close());
                    report("write after close", () -> out.write(1));
                    try {
                        int count = in.readNBytes(bytes.length).length;
                        awaitMain();
                        System.out.println("hook " + count + ", then " + in.read());
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                System.out.println("ready");
                report("main's write", () -> out.write(bytes));
                report("main's next write", () -> out.write(1));
                mainDone = true;
            }
            // main waits for room in a write while the hook changes its array. The FIFO gets what
            // the array held when the write began.
            case "arrayChangedWhileWriting" -> {
                RandomAccessFile ends = new RandomAccessFile(System.getenv("FIFO"), "rw");
                FileOutputStream out = new FileOutputStream(System.getenv("FIFO"));
                byte[] bytes = new byte[100_000];
                Arrays.fill(bytes, (byte) 'x');
                hook("hook", () -> {
                    Arrays.fill(bytes, (byte) 'y');
                    System.out.println("x " + count(ends, bytes.length, 'x'));
                    awaitMain();
                });
                System.out.println("ready");
                out.write(bytes);
                mainDone = true;
            }
            // Two threads wait for room in write(int) on one object: each byte arrives once.
            case "twoWriters" -> {
                RandomAccessFile ends = new RandomAccessFile(System.getenv("FIFO"), "rw");
                RandomAccessFile out = new RandomAccessFile(System.getenv("FIFO"), "rw");
                int count = 70_000;
                hook("writer", () -> {
                    try {
                        hookStarted = true;
                        out.write('y');
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                hook("reader", () -> {
                    awaitHook();
                    sleep(100);
                    System.out.println("x " + count(ends, count + 1, 'x'));
                    awaitMain();
                });
                System.out.println("ready");
                for (int i = 0; i < count; i++) {
                    out.write('x');
                }
                mainDone = true;
            }
            // A hook reads from the reader main is skipping through. It gets the char after them.
            case "readsWhileMainSkips" -> {
                RandomAccessFile ends = new RandomAccessFile(System.getenv("FIFO"), "rw");
                LineNumberReader in = new LineNumberReader(
                        new InputStreamReader(new FileInputStream(System.getenv("FIFO"))));
                hook("reader", () -> {
                    try {
                        hookStarted = true;
                        int c = in.read();
                        awaitMain();
                        System.out.println("hook " + (char) c);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                hook("feeder", () -> {
                    awaitHook();
                    for (char c : "cde".toCharArray()) {
                        sleep(100);
                        try {
                            ends.write(c);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                });
                ends.write("ab".getBytes());
                System.out.println("ready");
                System.out.println("main skipped " + in.skip(4));
                mainDone = true;
            }
            // A hook that never sleeps waits for what main does after it opens a file.
            case "opensWhileHookSpins" -> opensFor(Thread::onSpinWait, System.getenv("FIFO") + ".file");
            case "opensWhileHookYields" -> opensFor(Thread::yield, System.getenv("FIFO") + ".file");
            // The same with a FIFO that has its other end, so the open does not wait.
            case "opensFifoWhileHookYields" -> {
                RandomAccessFile ends = new RandomAccessFile(System.getenv("FIFO"), "rw");
                opensFor(Thread::yield, System.getenv("FIFO"));
                ends.close();
            }
            // The hook waits for a file that a daemon thread opens.
            case "daemonOpens" -> {
                start(true, () -> {
                    awaitHook();
                    try (FileOutputStream out = new FileOutputStream(System.getenv("FIFO") + ".file")) {
                        out.write(1);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    daemonAdvanced = true;
                });
                hook("hook", () -> {
                    hookStarted = true;
                    while (!daemonAdvanced) {
                        Thread.yield();
                    }
                    System.out.println("hook-end");
                });
                System.out.println("main-return");
            }
            // main opens a FIFO that nobody else opens while a hook is busy for a while.
            case "opensFifoWhileHookWorks" -> {
                hook("hook", () -> {
                    hookStarted = true;
                    long until = System.nanoTime() + 300_000_000L;
                    while (System.nanoTime() < until) {
                        Thread.onSpinWait();
                    }
                    System.out.println("hook-end");
                });
                System.out.println("ready");
                awaitHook();
                new FileInputStream(System.getenv("FIFO"));
            }
            // A signal comes before a long library call, so the hook is no longer removable.
            case "removesAfterSignal" -> {
                int[] values = new int[10_000_000];
                int next = 1;
                for (int i = 0; i < values.length; i++) {
                    next ^= next << 13;
                    next ^= next >>> 17;
                    next ^= next << 5;
                    values[i] = next;
                }
                boolean awaitHookFirst = System.getenv("AWAIT_HOOK") != null;
                File marker = new File(System.getenv("MARKER"));
                Thread hook = new Thread(() -> {
                    hookStarted = true;
                    awaitMain();
                    System.out.println("hook");
                });
                Runtime.getRuntime().addShutdownHook(hook);
                System.out.println("ready");
                // The test of the compiled program raises the signal inside this look.
                marker.exists();
                Arrays.sort(values);
                // The JVM starts its shutdown on another thread.
                if (awaitHookFirst) {
                    awaitHook();
                }
                try {
                    System.out.println("removed " + Runtime.getRuntime().removeShutdownHook(hook));
                } catch (IllegalStateException e) {
                    System.out.println(e);
                }
                mainDone = true;
                spin();
            }
            default -> throw new AssertionError(System.getenv("MODE"));
        }
    }
}
