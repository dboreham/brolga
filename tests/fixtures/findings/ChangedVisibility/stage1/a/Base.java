package a;

public class Base {
    public static int sf = 1;
    public int f = 2;

    public static int sm() {
        return 3;
    }

    public int im() {
        return 4;
    }

    public Base(int x) {}

    public Base() {}

    public static Base make() {
        return new Base();
    }
}
