import java.lang.reflect.Array;
import java.util.Arrays;
public class ReflectArray {
    interface R { void run(); }
    static void t(String label, R r) {
        try { r.run(); System.out.println(label + " ok"); }
        catch (Throwable e) { System.out.println(label + " " + e.getClass().getName() + " : " + e.getMessage()); }
    }
    public static void main(String[] args) {
        t("len null", () -> Array.getLength(null));
        t("len str", () -> Array.getLength("x"));
        t("get null", () -> Array.get(null, 0));
        t("get str", () -> Array.get("x", -1));
        t("get neg", () -> Array.get(new int[2], -1));
        t("get big", () -> Array.get(new Object[2], 2));
        t("getInt obj[]", () -> Array.getInt(new Integer[]{1}, 0));
        t("getInt obj[] badindex", () -> Array.getInt(new Integer[]{1}, 5));
        t("getInt long[]", () -> Array.getInt(new long[1], 0));
        t("getInt long[] badindex", () -> Array.getInt(new long[1], 5));
        t("getInt bool[]", () -> Array.getInt(new boolean[1], 0));
        t("getByte char[]", () -> Array.getByte(new char[1], 0));
        t("getShort char[]", () -> Array.getShort(new char[1], 0));
        t("getChar short[]", () -> Array.getChar(new short[1], 0));
        t("getBoolean int[]", () -> Array.getBoolean(new int[1], 0));
        t("getInt str", () -> Array.getInt("x", 0));
        t("getInt null", () -> Array.getInt(null, 0));
        t("set null", () -> Array.set(null, 0, 1));
        t("set str", () -> Array.set("x", 0, 1));
        t("set wrong ref", () -> Array.set(new String[1], 0, 1));
        t("set wrong ref badindex", () -> Array.set(new String[1], 7, 1));
        t("set prim null", () -> Array.set(new int[1], 0, null));
        t("set prim null badindex", () -> Array.set(new int[1], 7, null));
        t("set prim str", () -> Array.set(new int[1], 0, "s"));
        t("set prim str badindex", () -> Array.set(new int[1], 7, "s"));
        t("set prim long", () -> Array.set(new int[1], 0, 1L));
        t("set prim long badindex", () -> Array.set(new int[1], 7, 1L));
        t("set prim badindex", () -> Array.set(new int[1], 7, 1));
        t("set ref badindex", () -> Array.set(new String[1], -1, "a"));
        t("set ref null", () -> Array.set(new String[1], 0, null));
        t("setInt obj[]", () -> Array.setInt(new Object[1], 0, 1));
        t("setInt Integer[] bad", () -> Array.setInt(new Integer[1], 9, 1));
        t("setInt short[]", () -> Array.setInt(new short[1], 0, 1));
        t("setInt short[] bad", () -> Array.setInt(new short[1], 9, 1));
        t("setInt str", () -> Array.setInt("x", 0, 1));
        t("setInt null", () -> Array.setInt(null, 0, 1));
        t("setBoolean int[]", () -> Array.setBoolean(new int[1], 0, true));
        t("new null", () -> Array.newInstance((Class<?>) null, 1));
        t("new null neg", () -> Array.newInstance((Class<?>) null, -1));
        t("new void", () -> Array.newInstance(void.class, 1));
        t("new void neg", () -> Array.newInstance(void.class, -1));
        t("new neg", () -> Array.newInstance(int.class, -1));
        t("new neg ref", () -> Array.newInstance(String.class, -5));
        t("multi empty", () -> Array.newInstance(int.class, new int[0]));
        t("multi null dims", () -> Array.newInstance(int.class, (int[]) null));
        t("multi null type", () -> Array.newInstance((Class<?>) null, new int[0]));
        t("multi void", () -> Array.newInstance(void.class, new int[]{1}));
        t("multi void empty", () -> Array.newInstance(void.class, new int[0]));
        t("multi neg after zero", () -> Array.newInstance(int.class, 0, -1));
        t("multi neg first", () -> Array.newInstance(int.class, -2, -1));
        t("multi 255", () -> System.out.println(Array.newInstance(int.class, new int[255]).getClass().getName().length()));
        t("multi 256", () -> Array.newInstance(int.class, new int[256]));
        Class<?> c = int.class;
        for (int i = 0; i < 254; i++) c = Array.newInstance(c, 0).getClass();
        Class<?> d254 = c;
        t("single to 255", () -> System.out.println(Array.newInstance(d254, 0).getClass().getName().length()));
        Class<?> d255 = Array.newInstance(d254, 0).getClass();
        t("single past 255", () -> Array.newInstance(d255, 0));
        t("single past 255 neg", () -> Array.newInstance(d255, -1));
        t("multi past 255", () -> Array.newInstance(d254, 1, 1));
        t("multi past 255 neg", () -> Array.newInstance(d254, -1, 1));
        System.out.println(Array.newInstance(String.class, 2, 3).getClass().getSimpleName() + " " + Arrays.deepToString((Object[]) Array.newInstance(int.class, 2, 3)));
        System.out.println(Array.get(new char[]{'a'}, 0).getClass() + " " + Array.getFloat(new long[]{Long.MAX_VALUE}, 0) + " " + Array.getDouble(new char[]{'a'}, 0));
        Object[] same = {new float[1], new double[1], new long[1]};
        t("setChar float", () -> { Array.setChar(same[0], 0, 'a'); System.out.println(Array.get(same[0], 0)); });
        t("set double char box", () -> { Array.set(same[1], 0, 'a'); System.out.println(Array.get(same[1], 0)); });
        t("set long byte box", () -> { Array.set(same[2], 0, (byte) -1); System.out.println(Array.get(same[2], 0)); });
        t("set short byte", () -> Array.set(new short[1], 0, (byte) 1));
        t("set char short", () -> Array.set(new char[1], 0, (short) 1));
        t("set bool bool", () -> Array.set(new boolean[1], 0, true));
        t("identity", () -> System.out.println(Array.newInstance(String.class, 1).getClass() == String[].class));
        Object[] arrays = {
            new boolean[] {true}, new byte[] {-2}, new char[] {'b'}, new short[] {-3},
            new int[] {4}, new long[] {5}, new float[] {6.5f}, new double[] {7.5},
            new String[] {"s"}, "not an array", null,
        };
        Object[] values = {
            true, (byte) 8, 'c', (short) 9, 10, 11L, 12.5f, 13.5, "text", null,
        };
        for (Object array : arrays) {
            String name = array == null ? "null" : array.getClass().getSimpleName();
            t(name + " getLength", () -> System.out.println(Array.getLength(array)));
            for (int index : new int[] {0, 1}) {
                String at = name + "@" + index;
                t(at + " get", () -> System.out.println(Array.get(array, index)));
                t(at + " getBoolean", () -> System.out.println(Array.getBoolean(array, index)));
                t(at + " getByte", () -> System.out.println(Array.getByte(array, index)));
                t(at + " getChar", () -> System.out.println((int) Array.getChar(array, index)));
                t(at + " getShort", () -> System.out.println(Array.getShort(array, index)));
                t(at + " getInt", () -> System.out.println(Array.getInt(array, index)));
                t(at + " getLong", () -> System.out.println(Array.getLong(array, index)));
                t(at + " getFloat", () -> System.out.println(Array.getFloat(array, index)));
                t(at + " getDouble", () -> System.out.println(Array.getDouble(array, index)));
                t(at + " setBoolean", () -> Array.setBoolean(array, index, false));
                t(at + " setByte", () -> Array.setByte(array, index, (byte) 14));
                t(at + " setChar", () -> Array.setChar(array, index, 'd'));
                t(at + " setShort", () -> Array.setShort(array, index, (short) 15));
                t(at + " setInt", () -> Array.setInt(array, index, 16));
                t(at + " setLong", () -> Array.setLong(array, index, 17L));
                t(at + " setFloat", () -> Array.setFloat(array, index, 18.5f));
                t(at + " setDouble", () -> Array.setDouble(array, index, 19.5));
                for (Object value : values) {
                    t(at + " set " + value, () -> {
                        Array.set(array, index, value);
                        System.out.println(Array.get(array, index));
                    });
                }
            }
        }
        t("multi void negative", () -> Array.newInstance(void.class, new int[] {-1}));
    }
}
