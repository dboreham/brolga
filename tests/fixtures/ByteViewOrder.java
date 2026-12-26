import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Fields of the program that have the names of {@code ByteOrder}'s constants and hold the other
 * order, one pair final and one that changes. A view takes the order the field holds.
 */
public class ByteViewOrder {
    static final ByteOrder BIG_ENDIAN = ByteOrder.LITTLE_ENDIAN;
    static final ByteOrder LITTLE_ENDIAN = ByteOrder.BIG_ENDIAN;
    private static final VarHandle FROM_BIG =
            MethodHandles.byteArrayViewVarHandle(int[].class, BIG_ENDIAN);
    private static final VarHandle FROM_LITTLE =
            MethodHandles.byteArrayViewVarHandle(int[].class, LITTLE_ENDIAN);

    static final class Changing {
        static ByteOrder BIG_ENDIAN = ByteOrder.BIG_ENDIAN;
        static ByteOrder LITTLE_ENDIAN = ByteOrder.LITTLE_ENDIAN;

        static void swap() {
            ByteOrder held = BIG_ENDIAN;
            BIG_ENDIAN = LITTLE_ENDIAN;
            LITTLE_ENDIAN = held;
        }
    }

    static final class Later {
        static final VarHandle FROM_BIG =
                MethodHandles.byteArrayViewVarHandle(int[].class, Changing.BIG_ENDIAN);
        static final VarHandle FROM_LITTLE =
                MethodHandles.byteArrayViewVarHandle(int[].class, Changing.LITTLE_ENDIAN);
    }

    private static void use(String name, VarHandle handle) {
        byte[] a = {1, 2, 3, 4};
        int read = (int) handle.get(a, 0);
        handle.set(a, 0, 0x12345678);
        System.out.println(name + " " + read + " " + Arrays.toString(a));
    }

    public static void main(String[] args) {
        byte[] a = {1, 2, 3, 4};
        System.out.println((int) FROM_BIG.get(a, 0));
        FROM_BIG.set(a, 0, 0x12345678);
        System.out.println(Arrays.toString(a));
        System.out.println((int) FROM_LITTLE.get(a, 0));
        FROM_LITTLE.set(a, 0, 0x12345678);
        System.out.println(Arrays.toString(a));
        Changing.swap();
        System.out.println((int) Later.FROM_BIG.get(a, 0));
        Later.FROM_BIG.set(a, 0, 0x0a0b0c0d);
        System.out.println(Arrays.toString(a));
        System.out.println((int) Later.FROM_LITTLE.get(a, 0));
        Later.FROM_LITTLE.set(a, 0, 0x0a0b0c0d);
        System.out.println(Arrays.toString(a));
        use("big", FROM_BIG);
        use("little", Later.FROM_LITTLE);
    }
}
