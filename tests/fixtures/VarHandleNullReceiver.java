import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/** A field access with no object and one value of the wrong class: which failure comes first. */
public class VarHandleNullReceiver {
    String name = "old";

    public static void main(String[] args) throws Throwable {
        VarHandle name = MethodHandles.lookup().findVarHandle(VarHandleNullReceiver.class, "name", String.class);
        Object number = 1;
        try {
            System.out.println(name.compareAndSet((VarHandleNullReceiver) null, "old", number));
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getName());
        }
        try {
            System.out.println(name.compareAndSet((VarHandleNullReceiver) null, number, "new"));
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getName());
        }
    }
}
