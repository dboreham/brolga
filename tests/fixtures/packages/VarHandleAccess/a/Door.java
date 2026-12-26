package a;

public class Door {
    /** A class that only this package can name. */
    public static Class<?> unseen() {
        return Unseen.class;
    }
}
