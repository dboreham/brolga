/** Missing: {@code StackFrame.getByteCodeIndex}. */
public class StackWalkByteCodeIndex {
    public static void main(String[] args) {
        int index = StackWalker.getInstance()
                .walk(s -> s.findFirst().get().getByteCodeIndex());
        System.out.println(index);
    }
}
