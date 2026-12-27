import java.lang.reflect.Array;

public class ReflectArrayWrites {
    static final class Item {
        final String name;

        Item(String name) {
            this.name = name;
        }

        public String toString() {
            return name;
        }
    }

    static final class Holder {
        final int[] numbers = new int[4];
        final Item[] items = new Item[4];
    }

    static final int[] CONSTANT = {1, 2, 3, 4};
    static final long[] WIDE = new long[4];
    static final boolean[] FLAGS = new boolean[4];
    static final Item[] ITEMS = {new Item("first"), new Item("second")};

    static int constant(int round) {
        int before = CONSTANT[1];
        Array.set(CONSTANT, 1, round);
        int middle = CONSTANT[1];
        Array.setInt(CONSTANT, 1, round + 1);
        return before * 10000 + middle * 100 + CONSTANT[1];
    }

    static long wide(int round) {
        long before = WIDE[2];
        Array.setByte(WIDE, 2, (byte) round);
        return before * 100 + WIDE[2];
    }

    static String flags() {
        boolean before = FLAGS[0];
        Array.setBoolean(FLAGS, 0, !before);
        return before + " " + FLAGS[0];
    }

    static String field(Holder holder, int round) {
        int before = holder.numbers[3];
        Array.set(holder.numbers, 3, round);
        Item old = holder.items[3];
        Array.set(holder.items, 3, new Item("round " + round));
        return before + " " + holder.numbers[3] + " " + old + " " + holder.items[3];
    }

    static String known() {
        Item before = ITEMS[0];
        Array.set(ITEMS, 0, new Item(before.name + "+"));
        return before + " " + ITEMS[0];
    }

    static void refused() {
        Object before = ITEMS[1];
        try {
            Array.set(ITEMS, 1, "not an item");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage() + " " + (ITEMS[1] == before));
        }
    }

    static int loop(int[] numbers) {
        int sum = 0;
        for (int i = 0; i < numbers.length; i++) {
            int before = numbers[0];
            Array.setInt(numbers, 0, before + 1);
            sum += numbers[0] + Array.getLength(numbers);
        }
        return sum;
    }

    public static void main(String[] args) {
        Holder holder = new Holder();
        for (int round = 1; round <= 3; round++) {
            System.out.println(constant(round));
            System.out.println(wide(round));
            System.out.println(flags());
            System.out.println(field(holder, round));
            System.out.println(known());
            refused();
        }
        System.out.println(loop(new int[50]));
    }
}
