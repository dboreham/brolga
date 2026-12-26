import java.io.IOException;
import java.net.InetAddress;

/**
 * Lookups that never end, which hold up nothing. The test preloads `resolver.c` without a folder
 * for its FIFOs, so that a lookup of hold-X.invalid, and the reverse lookup of 127.0.0.5, never
 * return.
 */
public class SocketStuck {
    static void look(boolean reverse) {
        try {
            if (reverse) {
                InetAddress.getByName("127.0.0.5").getHostName();
            } else {
                InetAddress.getByName("hold-stuck.invalid");
            }
            System.out.println("answered");
        } catch (IOException e) {
            System.out.println("failed");
        }
    }

    static Thread stuck(boolean virtual, boolean daemon, boolean reverse) throws InterruptedException {
        Thread.Builder builder = virtual ? Thread.ofVirtual() : Thread.ofPlatform().daemon(daemon);
        Thread thread = builder.start(() -> look(reverse));
        Thread.sleep(200);
        return thread;
    }

    static void hook() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "signalInMain" -> {
                hook();
                System.out.println("ready");
                look(false);
            }
            case "signalInThread" -> {
                hook();
                Thread thread = stuck(false, false, false);
                System.out.println("ready");
                thread.join();
            }
            case "exit" -> {
                hook();
                stuck(false, false, false);
                stuck(true, true, false);
                stuck(false, false, true);
                System.out.println("exiting " + InetAddress.getByName("two.invalid"));
                System.exit(3);
            }
            case "mainEnds" -> {
                stuck(false, true, false);
                stuck(true, true, false);
                stuck(false, true, true);
                System.out.println("ending " + InetAddress.getByName("two.invalid"));
            }
            case "others" -> {
                Thread thread = stuck(false, true, false);
                Thread second = stuck(true, true, false);
                int[] sum = new int[1];
                Thread worker = Thread.ofPlatform().start(() -> {
                    for (int i = 0; i < 1000; i++) {
                        sum[0] += i;
                        Thread.yield();
                    }
                });
                worker.join();
                System.gc();
                System.out.println(sum[0] + " " + thread.getState() + " " + second.getState());
            }
            default -> throw new IllegalArgumentException(args[0]);
        }
    }
}
