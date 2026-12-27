package a;

public interface Itf {
    private int m() {
        return 1;
    }

    private static int sm() {
        return 2;
    }

    static Itf of() {
        return new Itf() {};
    }
}
