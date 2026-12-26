/** Missing: {@code StackFrame.getMethodType}. */
public class StackWalkMethodType {
    public static void main(String[] args) {
        Object type = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE)
                .walk(s -> s.findFirst().get().getMethodType());
        System.out.println(type);
    }
}
