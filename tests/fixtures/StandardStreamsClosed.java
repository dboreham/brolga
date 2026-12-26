import java.io.*;

/**
 * Closes System.out and then System.err: every stream on either descriptor fails from then on, and
 * a file opened afterwards gets none of what they are given.
 */
public class StandardStreamsClosed {
    static final StringBuilder log = new StringBuilder();

    interface Action {
        void run() throws Exception;
    }

    static void attempt(String name, Action action) {
        try {
            action.run();
            log.append(name).append(": ok\n");
        } catch (Exception e) {
            log.append(name + ": " + e.getClass().getName() + ": " + e.getMessage() + "\n");
        }
    }

    static void close(String which, FileDescriptor descriptor, PrintStream standard) throws Exception {
        PrintStream second = new PrintStream(new FileOutputStream(descriptor), true);
        FileOutputStream raw = new FileOutputStream(descriptor);
        standard.println(which + " before");
        log.append(which + " valid " + descriptor.valid() + "\n");
        standard.close();
        log.append(which + " valid " + descriptor.valid() + "\n");
        standard.println("after");
        log.append("standard error " + standard.checkError() + "\n");
        second.println("after");
        log.append("second error " + second.checkError() + "\n");
        attempt("int", () -> raw.write('x'));
        attempt("array", () -> raw.write(new byte[] {'y'}));
        attempt("empty", () -> raw.write(new byte[0]));
        attempt("flush", () -> raw.flush());
        attempt("new stream", () -> new FileOutputStream(descriptor).write('z'));
        // The number stays taken (on Linux, where this path exists), so no later open gets it.
        int number = descriptor == FileDescriptor.out ? 1 : 2;
        log.append("number taken " + new File("/proc/self/fd/" + number).exists() + "\n");
        File file = new File(which + ".txt");
        try (FileOutputStream later = new FileOutputStream(file)) {
            standard.println("late");
            standard.write('!');
            standard.flush();
            second.println("late");
            attempt("late raw", () -> raw.write('q'));
            later.write("own".getBytes());
        }
        try (FileInputStream in = new FileInputStream(file)) {
            log.append("file [" + new String(in.readAllBytes()) + "]\n");
        }
        attempt("close raw", () -> raw.close());
        attempt("close again", () -> standard.close());
    }

    public static void main(String[] args) throws Exception {
        close("out", FileDescriptor.out, System.out);
        System.err.print(log);
        String expected = log.toString().replace("out valid", "err valid");
        log.setLength(0);
        close("err", FileDescriptor.err, System.err);
        // Nothing can be printed now, so the exit status says whether System.err behaved alike.
        boolean alike = log.toString().equals(expected);
        try (FileOutputStream file = new FileOutputStream("last.txt")) {
            // What the runtime writes of an uncaught exception must not land here.
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try (FileInputStream in = new FileInputStream("last.txt")) {
                    if (in.readAllBytes().length != 3) {
                        Runtime.getRuntime().halt(3);
                    }
                } catch (IOException e) {
                    Runtime.getRuntime().halt(4);
                }
                Runtime.getRuntime().halt(alike ? 5 : 6);
            }));
            file.write("own".getBytes());
            throw new IllegalStateException("uncaught");
        }
    }
}
