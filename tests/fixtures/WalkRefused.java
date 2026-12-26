import java.io.File;

public class WalkRefused {
    public static void main(String[] args) {
        ask();
    }

    static void ask() {
        StackWalker walker =
                StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
        new File("refuse-allocations").exists();
        String said;
        try {
            said = walker.getCallerClass().getSimpleName();
        } catch (Throwable e) {
            said = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        new File("allow-allocations").exists();
        System.out.println(said);
        System.out.println(walker.getCallerClass().getSimpleName());
    }
}
