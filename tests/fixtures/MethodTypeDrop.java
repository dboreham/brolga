import java.lang.invoke.MethodType;

/** What dropParameterTypes says of a range that does not fit. */
public class MethodTypeDrop {
    public static void main(String[] args) {
        MethodType type = MethodType.methodType(void.class, int.class, long.class, String.class);
        System.out.println(type.dropParameterTypes(1, 2) + " " + type.dropParameterTypes(3, 3));
        int[][] ranges = {{2, 1}, {-1, 1}, {0, 4}, {4, 4}, {-1, -2}, {3, 2}, {0, -1}, {1, 9}};
        for (int[] range : ranges) {
            try {
                System.out.println(type.dropParameterTypes(range[0], range[1]));
            } catch (IndexOutOfBoundsException e) {
                System.out.println(e.getClass().getSimpleName() + " " + e.getMessage());
            }
        }
    }
}
