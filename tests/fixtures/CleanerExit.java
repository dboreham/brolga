import java.lang.ref.Cleaner;

/**
 * A cleaner does not keep a program from ending, whether {@code main} returns or calls
 * {@code exit}, and a hook may register and clean. Which actions run unasked at the end is not
 * specified, so every action that prints is run by a call.
 */
public class CleanerExit {
    static final Object KEPT = new Object();

    public static void main(String[] args) throws InterruptedException {
        Cleaner cleaner = Cleaner.create();
        Cleaner.Cleanable held = cleaner.register(KEPT, () -> System.out.println("held, cleaned by the hook"));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            held.clean();
            cleaner.register(new Object(), () -> System.out.println("registered by the hook")).clean();
            cleaner.register(new Object(), () -> { });
            System.gc();
            Cleaner.create();
            System.out.println("hook done");
        }));
        cleaner.register(new Object(), () -> { });
        switch (args.length == 0 ? "return" : args[0]) {
            case "exit" -> System.exit(3);
            case "exit-in-action" -> {
                cleaner.register(new Object(), () -> System.exit(4));
                System.gc();
                Thread.sleep(60_000);
                System.out.println("not reached");
            }
            case "exit-in-clean" -> cleaner.register(KEPT, () -> System.exit(5)).clean();
            case "blocked-action" -> {
                cleaner.register(new Object(), () -> {
                    System.out.println("blocks");
                    try {
                        Thread.sleep(60_000);
                    } catch (InterruptedException e) {
                        System.out.println("not reached");
                    }
                });
                System.gc();
                Thread.sleep(200);
            }
            default -> { }
        }
        System.out.println("main ends");
    }
}
