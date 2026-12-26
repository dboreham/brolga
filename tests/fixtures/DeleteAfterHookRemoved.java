import java.io.File;
import java.io.IOException;

/**
 * Registers a file for deletion, adds and removes a shutdown hook, and waits to be signalled. The
 * file still has to go when the signal stops the program.
 */
public class DeleteAfterHookRemoved {
    public static void main(String[] args) throws IOException, InterruptedException {
        File file = new File("gone");
        System.out.println("created: " + file.createNewFile());
        file.deleteOnExit();
        Thread hook = new Thread(() -> System.out.println("removed hook ran"));
        Runtime.getRuntime().addShutdownHook(hook);
        System.out.println("removed: " + Runtime.getRuntime().removeShutdownHook(hook));
        System.out.println("ready");
        Thread.sleep(60_000);
    }
}
