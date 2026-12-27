package b;

public class Main {
    static void ask(Class<?> nested) {
        try {
            System.out.println(nested.getEnclosingClass());
        } catch (Throwable t) {
            System.out.println(t);
        }
        try {
            System.out.println(nested.getCanonicalName());
        } catch (Throwable t) {
            System.out.println(t);
        }
    }

    public static void main(String[] args) {
        ask(Extends.In.class);
        ask(Implements.In.class);
    }
}

class Extends extends a.Up {
    static class In {}
}

class Implements implements a.UpItf {
    static class In {}
}
