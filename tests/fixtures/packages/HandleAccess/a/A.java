package a;
import java.lang.invoke.*;
public class A {
    static String pkg() { return "pkg"; }
    protected static String pro() { return "pro"; }
    protected String proi() { return "proi"; }
    public static String pub() { return "pub"; }
    public String pubi() { return "pubi"; }
    private static String pri() { return "pri"; }
    public static class Nested { protected static void n() {} }
    public static MethodHandles.Lookup lookup() { return MethodHandles.lookup(); }
    static class Hidden { public static String h() { return "h"; } }
    public static Class<?> hidden() { return Hidden.class; }
    public static class Shows extends Hidden { }
}
