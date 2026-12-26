/** A parameter written only where the method then throws keeps its name in the message. */
public class NullParameterAfterThrow {
    static int length(String text, boolean drop) {
        if (drop) {
            text = null;
            throw new IllegalStateException("dropped");
        }
        return text.length();
    }

    public static void main(String[] args) {
        try {
            length(null, args.length > 0);
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
    }
}
