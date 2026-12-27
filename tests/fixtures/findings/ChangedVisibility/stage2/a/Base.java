package a;

public class Base {
    protected static int sf = 1;
    protected int f = 2;

    protected static int sm() {
        return 3;
    }

    protected int im() {
        return 4;
    }

    protected Base(int x) {}

    public Base() {}

    public static Base make() {
        return new Base();
    }
}
