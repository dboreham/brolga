package a;

public class Closed {
    static int sf = 1;
    int f = 2;

    static int sm() {
        return 3;
    }

    int im() {
        return 4;
    }

    Closed(int x) {}

    public Closed() {}

    public static Closed make() {
        return new Closed();
    }
}
