package a;

public class Closed {
    public static int sf = 1;
    public int f = 2;

    public static int sm() {
        return 3;
    }

    public int im() {
        return 4;
    }

    public Closed(int x) {}

    public Closed() {}

    public static Closed make() {
        return new Closed();
    }
}
