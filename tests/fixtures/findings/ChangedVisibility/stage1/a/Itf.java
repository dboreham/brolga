package a;

public interface Itf {
    default int m() {
        return 1;
    }

    public static int sm() {
        return 2;
    }

    static Itf of() {
        return new Itf() {};
    }
}
