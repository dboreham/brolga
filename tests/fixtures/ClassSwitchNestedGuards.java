/** A pattern {@code switch} in a loop whose guards run a {@code switch} of their own on the same object. */
public class ClassSwitchNestedGuards {
    static class A {
        int x = 17;
    }

    static class B extends A {
        int y = 29;
    }

    static class C {
        int z = 41;
    }

    static class D {}

    static int guards;

    static boolean guard(Object o, int n) {
        guards++;
        return switch (o) {
            case B b when n % 3 == 0 -> false;
            case A a when n % 3 == 1 -> true;
            case C c -> n % 2 == 0;
            default -> n % 3 == 2;
        };
    }

    static int choose(Object o, int n) {
        int sum = 0;
        for (int i = 0; i < 7; i++) {
            int k = i;
            sum += switch (o) {
                case null -> -11;
                case B b when guard(o, n + k) -> b.y;
                case A a when guard(o, n + k + 1) -> a.x;
                case B b when guard(o, n + k + 2) -> b.x + b.y;
                case C c when guard(o, n + k) -> c.z;
                case B b -> b.y + 100;
                case A a -> a.x + 200;
                case C c -> c.z + 300;
                default -> 400;
            };
        }
        return sum;
    }

    public static void main(String[] args) {
        Object[] objects = {new A(), new B(), new C(), new D(), new int[1], new Object[1], null};
        for (Object o : objects) {
            for (int n = -3; n < 9; n++) {
                System.out.println(choose(o, n) + " after " + guards + " guards");
            }
        }
    }
}
