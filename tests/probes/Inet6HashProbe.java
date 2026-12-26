import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Random;
import java.util.function.ToIntFunction;

/** What OpenJDK's Inet6Address.hashCode() gives, against the formula and its neighbours. */
public class Inet6HashProbe {
    static final int COUNT = 100_000;

    static int sum(byte[] bytes, ToIntFunction<Integer> weightShift, boolean signed) {
        int total = 0;
        for (int i = 0; i < 16; i++) {
            int value = signed ? bytes[i] : bytes[i] & 0xff;
            total += value * (1 << weightShift.applyAsInt(i));
        }
        return total;
    }

    static Inet6Address make(byte[] bytes, int scope) throws Exception {
        return Inet6Address.getByAddress(null, bytes, scope);
    }

    public static void main(String[] args) throws Exception {
        Random random = new Random(20261224);
        int highFirst = 0;
        int lowFirst = 0;
        int unsigned = 0;
        int arrays = 0;
        int scopeMoves = 0;
        for (int n = 0; n < COUNT; n++) {
            byte[] bytes = new byte[16];
            random.nextBytes(bytes);
            int hash = make(bytes, -1).hashCode();
            if (hash != sum(bytes, i -> 24 - 8 * (i % 4), true)) highFirst++;
            if (hash != sum(bytes, i -> 8 * (i % 4), true)) lowFirst++;
            if (hash != sum(bytes, i -> 24 - 8 * (i % 4), false)) unsigned++;
            if (hash != Arrays.hashCode(bytes)) arrays++;
            if (hash != make(bytes, random.nextInt(Integer.MAX_VALUE)).hashCode()) scopeMoves++;
        }
        System.out.println("mismatches of " + COUNT + ": first byte 2^24 " + highFirst
                + ", first byte 2^0 " + lowFirst + ", unsigned " + unsigned
                + ", Arrays.hashCode " + arrays + ", changed by a numeric scope " + scopeMoves);

        // One byte set, at each place, with each extreme.
        for (int value : new int[] {1, 127, -128, -1}) {
            StringBuilder line = new StringBuilder("one byte " + value + ":");
            for (int place = 0; place < 16; place++) {
                byte[] bytes = new byte[16];
                bytes[place] = (byte) value;
                line.append(' ').append(make(bytes, -1).hashCode());
            }
            System.out.println(line);
        }
        for (int value : new int[] {0, 127, -128, -1}) {
            byte[] bytes = new byte[16];
            Arrays.fill(bytes, (byte) value);
            System.out.println("all " + value + ": " + make(bytes, -1).hashCode());
        }

        for (String literal : new String[] {"fe80::1", "fe80::1%0", "fe80::1%1", "fe80::1%lo"}) {
            try {
                InetAddress a = InetAddress.ofLiteral(literal);
                System.out.println(literal + ": " + a.getClass().getSimpleName() + " " + a.hashCode()
                        + " equals unscoped " + a.equals(InetAddress.ofLiteral("fe80::1")));
            } catch (IllegalArgumentException refused) {
                System.out.println(literal + ": " + refused.getMessage());
            }
        }
        byte[] mapped = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 10, 1, 2, 3};
        Inet6Address kept = make(mapped, 3);
        System.out.println("mapped with a scope: " + kept.getClass().getSimpleName() + " " + kept.hashCode()
                + " formula " + sum(mapped, i -> 24 - 8 * (i % 4), true));
    }
}
