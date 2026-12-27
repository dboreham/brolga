package a;

public interface ItfAbsentHidden {
    static void s() {}

    default void i() {}
}
