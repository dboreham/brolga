package a;

public class Source {
    public static Object hidden() {
        return new Hidden();
    }

    public static Hidden typed() {
        return new Hidden();
    }

    public static Hidden[] array() {
        return new Hidden[1];
    }

    public static HiddenItf itf() {
        return () -> 1;
    }

    public static void take(Hidden h) {}
}
