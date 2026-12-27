package p;

class Out extends Base {
    static class Inner {
        static class Deeper {}

        static void local() {
            class L {}
        }
    }

    static void local() {
        class L {
            class In {}
        }
    }

    static Object anonymous() {
        return new Object() {};
    }
}
