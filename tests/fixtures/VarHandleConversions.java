import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// The conversions between a site's types and a field's: every pair of types for a set and a get,
// and every class of value for a set through Object.
public class VarHandleConversions {
    static boolean f0;
    static byte f1;
    static char f2;
    static short f3;
    static int f4;
    static long f5;
    static float f6;
    static double f7;
    static Object f8;
    static String f9;
    static Integer f10;
    static Number f11;
    private static final VarHandle H0;
    private static final VarHandle H1;
    private static final VarHandle H2;
    private static final VarHandle H3;
    private static final VarHandle H4;
    private static final VarHandle H5;
    private static final VarHandle H6;
    private static final VarHandle H7;
    private static final VarHandle H8;
    private static final VarHandle H9;
    private static final VarHandle H10;
    private static final VarHandle H11;

    static {
        try {
            MethodHandles.Lookup l = MethodHandles.lookup();
            H0 = l.findStaticVarHandle(VarHandleConversions.class, "f0", boolean.class);
            H1 = l.findStaticVarHandle(VarHandleConversions.class, "f1", byte.class);
            H2 = l.findStaticVarHandle(VarHandleConversions.class, "f2", char.class);
            H3 = l.findStaticVarHandle(VarHandleConversions.class, "f3", short.class);
            H4 = l.findStaticVarHandle(VarHandleConversions.class, "f4", int.class);
            H5 = l.findStaticVarHandle(VarHandleConversions.class, "f5", long.class);
            H6 = l.findStaticVarHandle(VarHandleConversions.class, "f6", float.class);
            H7 = l.findStaticVarHandle(VarHandleConversions.class, "f7", double.class);
            H8 = l.findStaticVarHandle(VarHandleConversions.class, "f8", Object.class);
            H9 = l.findStaticVarHandle(VarHandleConversions.class, "f9", String.class);
            H10 = l.findStaticVarHandle(VarHandleConversions.class, "f10", Integer.class);
            H11 = l.findStaticVarHandle(VarHandleConversions.class, "f11", Number.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private interface Access {
        String run() throws Throwable;
    }

    private static void show(String label, Access access) {
        String outcome;
        try {
            outcome = access.run();
        } catch (NullPointerException e) {
            // A JVM words the null of a conversion with its own internals.
            outcome = "NullPointerException";
        } catch (Throwable e) {
            outcome = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        System.out.println(label + " " + outcome);
    }

    private static void set0() {
        show("set boolean <- boolean", () -> { H0.set(true); return "" + f0; });
        show("set boolean <- byte", () -> { H0.set((byte) 1); return "" + f0; });
        show("set boolean <- char", () -> { H0.set('a'); return "" + f0; });
        show("set boolean <- short", () -> { H0.set((short) 2); return "" + f0; });
        show("set boolean <- int", () -> { H0.set(3); return "" + f0; });
        show("set boolean <- long", () -> { H0.set(4L); return "" + f0; });
        show("set boolean <- float", () -> { H0.set(5f); return "" + f0; });
        show("set boolean <- double", () -> { H0.set(6d); return "" + f0; });
        show("set boolean <- Object", () -> { H0.set((Object) 7); return "" + f0; });
        show("set boolean <- Number", () -> { H0.set((Number) 8); return "" + f0; });
        show("set boolean <- Boolean", () -> { H0.set(Boolean.TRUE); return "" + f0; });
        show("set boolean <- Byte", () -> { H0.set(Byte.valueOf((byte) 1)); return "" + f0; });
        show("set boolean <- Character", () -> { H0.set(Character.valueOf('c')); return "" + f0; });
        show("set boolean <- Short", () -> { H0.set(Short.valueOf((short) 2)); return "" + f0; });
        show("set boolean <- Integer", () -> { H0.set(Integer.valueOf(3)); return "" + f0; });
        show("set boolean <- Long", () -> { H0.set(Long.valueOf(4)); return "" + f0; });
        show("set boolean <- Float", () -> { H0.set(Float.valueOf(5)); return "" + f0; });
        show("set boolean <- Double", () -> { H0.set(Double.valueOf(6)); return "" + f0; });
        show("set boolean <- String", () -> { H0.set("s"); return "" + f0; });
        show("set boolean <- Comparable<?>", () -> { H0.set((Comparable<?>) Integer.valueOf(9)); return "" + f0; });
        show("set boolean <- java.io.Serializable", () -> { H0.set((java.io.Serializable) Integer.valueOf(10)); return "" + f0; });
        show("set boolean <- CharSequence", () -> { H0.set((CharSequence) "t"); return "" + f0; });
        show("set boolean <- null", () -> { H0.set(null); return "" + f0; });
    }

    private static void get0() {
        show("get boolean -> boolean", () -> { boolean x = (boolean) H0.get(); return "" + x; });
        show("get boolean -> byte", () -> { byte x = (byte) H0.get(); return "" + x; });
        show("get boolean -> char", () -> { char x = (char) H0.get(); return "" + x; });
        show("get boolean -> short", () -> { short x = (short) H0.get(); return "" + x; });
        show("get boolean -> int", () -> { int x = (int) H0.get(); return "" + x; });
        show("get boolean -> long", () -> { long x = (long) H0.get(); return "" + x; });
        show("get boolean -> float", () -> { float x = (float) H0.get(); return "" + x; });
        show("get boolean -> double", () -> { double x = (double) H0.get(); return "" + x; });
        show("get boolean -> Object", () -> { Object x = (Object) H0.get(); return "" + x; });
        show("get boolean -> Number", () -> { Number x = (Number) H0.get(); return "" + x; });
        show("get boolean -> Boolean", () -> { Boolean x = (Boolean) H0.get(); return "" + x; });
        show("get boolean -> Byte", () -> { Byte x = (Byte) H0.get(); return "" + x; });
        show("get boolean -> Character", () -> { Character x = (Character) H0.get(); return "" + x; });
        show("get boolean -> Short", () -> { Short x = (Short) H0.get(); return "" + x; });
        show("get boolean -> Integer", () -> { Integer x = (Integer) H0.get(); return "" + x; });
        show("get boolean -> Long", () -> { Long x = (Long) H0.get(); return "" + x; });
        show("get boolean -> Float", () -> { Float x = (Float) H0.get(); return "" + x; });
        show("get boolean -> Double", () -> { Double x = (Double) H0.get(); return "" + x; });
        show("get boolean -> String", () -> { String x = (String) H0.get(); return "" + x; });
        show("get boolean -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H0.get(); return "" + x; });
        show("get boolean -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H0.get(); return "" + x; });
        show("get boolean -> CharSequence", () -> { CharSequence x = (CharSequence) H0.get(); return "" + x; });
    }

    private static void set1() {
        show("set byte <- boolean", () -> { H1.set(true); return "" + f1; });
        show("set byte <- byte", () -> { H1.set((byte) 1); return "" + f1; });
        show("set byte <- char", () -> { H1.set('a'); return "" + f1; });
        show("set byte <- short", () -> { H1.set((short) 2); return "" + f1; });
        show("set byte <- int", () -> { H1.set(3); return "" + f1; });
        show("set byte <- long", () -> { H1.set(4L); return "" + f1; });
        show("set byte <- float", () -> { H1.set(5f); return "" + f1; });
        show("set byte <- double", () -> { H1.set(6d); return "" + f1; });
        show("set byte <- Object", () -> { H1.set((Object) 7); return "" + f1; });
        show("set byte <- Number", () -> { H1.set((Number) 8); return "" + f1; });
        show("set byte <- Boolean", () -> { H1.set(Boolean.TRUE); return "" + f1; });
        show("set byte <- Byte", () -> { H1.set(Byte.valueOf((byte) 1)); return "" + f1; });
        show("set byte <- Character", () -> { H1.set(Character.valueOf('c')); return "" + f1; });
        show("set byte <- Short", () -> { H1.set(Short.valueOf((short) 2)); return "" + f1; });
        show("set byte <- Integer", () -> { H1.set(Integer.valueOf(3)); return "" + f1; });
        show("set byte <- Long", () -> { H1.set(Long.valueOf(4)); return "" + f1; });
        show("set byte <- Float", () -> { H1.set(Float.valueOf(5)); return "" + f1; });
        show("set byte <- Double", () -> { H1.set(Double.valueOf(6)); return "" + f1; });
        show("set byte <- String", () -> { H1.set("s"); return "" + f1; });
        show("set byte <- Comparable<?>", () -> { H1.set((Comparable<?>) Integer.valueOf(9)); return "" + f1; });
        show("set byte <- java.io.Serializable", () -> { H1.set((java.io.Serializable) Integer.valueOf(10)); return "" + f1; });
        show("set byte <- CharSequence", () -> { H1.set((CharSequence) "t"); return "" + f1; });
        show("set byte <- null", () -> { H1.set(null); return "" + f1; });
    }

    private static void get1() {
        show("get byte -> boolean", () -> { boolean x = (boolean) H1.get(); return "" + x; });
        show("get byte -> byte", () -> { byte x = (byte) H1.get(); return "" + x; });
        show("get byte -> char", () -> { char x = (char) H1.get(); return "" + x; });
        show("get byte -> short", () -> { short x = (short) H1.get(); return "" + x; });
        show("get byte -> int", () -> { int x = (int) H1.get(); return "" + x; });
        show("get byte -> long", () -> { long x = (long) H1.get(); return "" + x; });
        show("get byte -> float", () -> { float x = (float) H1.get(); return "" + x; });
        show("get byte -> double", () -> { double x = (double) H1.get(); return "" + x; });
        show("get byte -> Object", () -> { Object x = (Object) H1.get(); return "" + x; });
        show("get byte -> Number", () -> { Number x = (Number) H1.get(); return "" + x; });
        show("get byte -> Boolean", () -> { Boolean x = (Boolean) H1.get(); return "" + x; });
        show("get byte -> Byte", () -> { Byte x = (Byte) H1.get(); return "" + x; });
        show("get byte -> Character", () -> { Character x = (Character) H1.get(); return "" + x; });
        show("get byte -> Short", () -> { Short x = (Short) H1.get(); return "" + x; });
        show("get byte -> Integer", () -> { Integer x = (Integer) H1.get(); return "" + x; });
        show("get byte -> Long", () -> { Long x = (Long) H1.get(); return "" + x; });
        show("get byte -> Float", () -> { Float x = (Float) H1.get(); return "" + x; });
        show("get byte -> Double", () -> { Double x = (Double) H1.get(); return "" + x; });
        show("get byte -> String", () -> { String x = (String) H1.get(); return "" + x; });
        show("get byte -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H1.get(); return "" + x; });
        show("get byte -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H1.get(); return "" + x; });
        show("get byte -> CharSequence", () -> { CharSequence x = (CharSequence) H1.get(); return "" + x; });
    }

    private static void set2() {
        show("set char <- boolean", () -> { H2.set(true); return "" + f2; });
        show("set char <- byte", () -> { H2.set((byte) 1); return "" + f2; });
        show("set char <- char", () -> { H2.set('a'); return "" + f2; });
        show("set char <- short", () -> { H2.set((short) 2); return "" + f2; });
        show("set char <- int", () -> { H2.set(3); return "" + f2; });
        show("set char <- long", () -> { H2.set(4L); return "" + f2; });
        show("set char <- float", () -> { H2.set(5f); return "" + f2; });
        show("set char <- double", () -> { H2.set(6d); return "" + f2; });
        show("set char <- Object", () -> { H2.set((Object) 7); return "" + f2; });
        show("set char <- Number", () -> { H2.set((Number) 8); return "" + f2; });
        show("set char <- Boolean", () -> { H2.set(Boolean.TRUE); return "" + f2; });
        show("set char <- Byte", () -> { H2.set(Byte.valueOf((byte) 1)); return "" + f2; });
        show("set char <- Character", () -> { H2.set(Character.valueOf('c')); return "" + f2; });
        show("set char <- Short", () -> { H2.set(Short.valueOf((short) 2)); return "" + f2; });
        show("set char <- Integer", () -> { H2.set(Integer.valueOf(3)); return "" + f2; });
        show("set char <- Long", () -> { H2.set(Long.valueOf(4)); return "" + f2; });
        show("set char <- Float", () -> { H2.set(Float.valueOf(5)); return "" + f2; });
        show("set char <- Double", () -> { H2.set(Double.valueOf(6)); return "" + f2; });
        show("set char <- String", () -> { H2.set("s"); return "" + f2; });
        show("set char <- Comparable<?>", () -> { H2.set((Comparable<?>) Integer.valueOf(9)); return "" + f2; });
        show("set char <- java.io.Serializable", () -> { H2.set((java.io.Serializable) Integer.valueOf(10)); return "" + f2; });
        show("set char <- CharSequence", () -> { H2.set((CharSequence) "t"); return "" + f2; });
        show("set char <- null", () -> { H2.set(null); return "" + f2; });
    }

    private static void get2() {
        show("get char -> boolean", () -> { boolean x = (boolean) H2.get(); return "" + x; });
        show("get char -> byte", () -> { byte x = (byte) H2.get(); return "" + x; });
        show("get char -> char", () -> { char x = (char) H2.get(); return "" + x; });
        show("get char -> short", () -> { short x = (short) H2.get(); return "" + x; });
        show("get char -> int", () -> { int x = (int) H2.get(); return "" + x; });
        show("get char -> long", () -> { long x = (long) H2.get(); return "" + x; });
        show("get char -> float", () -> { float x = (float) H2.get(); return "" + x; });
        show("get char -> double", () -> { double x = (double) H2.get(); return "" + x; });
        show("get char -> Object", () -> { Object x = (Object) H2.get(); return "" + x; });
        show("get char -> Number", () -> { Number x = (Number) H2.get(); return "" + x; });
        show("get char -> Boolean", () -> { Boolean x = (Boolean) H2.get(); return "" + x; });
        show("get char -> Byte", () -> { Byte x = (Byte) H2.get(); return "" + x; });
        show("get char -> Character", () -> { Character x = (Character) H2.get(); return "" + x; });
        show("get char -> Short", () -> { Short x = (Short) H2.get(); return "" + x; });
        show("get char -> Integer", () -> { Integer x = (Integer) H2.get(); return "" + x; });
        show("get char -> Long", () -> { Long x = (Long) H2.get(); return "" + x; });
        show("get char -> Float", () -> { Float x = (Float) H2.get(); return "" + x; });
        show("get char -> Double", () -> { Double x = (Double) H2.get(); return "" + x; });
        show("get char -> String", () -> { String x = (String) H2.get(); return "" + x; });
        show("get char -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H2.get(); return "" + x; });
        show("get char -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H2.get(); return "" + x; });
        show("get char -> CharSequence", () -> { CharSequence x = (CharSequence) H2.get(); return "" + x; });
    }

    private static void set3() {
        show("set short <- boolean", () -> { H3.set(true); return "" + f3; });
        show("set short <- byte", () -> { H3.set((byte) 1); return "" + f3; });
        show("set short <- char", () -> { H3.set('a'); return "" + f3; });
        show("set short <- short", () -> { H3.set((short) 2); return "" + f3; });
        show("set short <- int", () -> { H3.set(3); return "" + f3; });
        show("set short <- long", () -> { H3.set(4L); return "" + f3; });
        show("set short <- float", () -> { H3.set(5f); return "" + f3; });
        show("set short <- double", () -> { H3.set(6d); return "" + f3; });
        show("set short <- Object", () -> { H3.set((Object) 7); return "" + f3; });
        show("set short <- Number", () -> { H3.set((Number) 8); return "" + f3; });
        show("set short <- Boolean", () -> { H3.set(Boolean.TRUE); return "" + f3; });
        show("set short <- Byte", () -> { H3.set(Byte.valueOf((byte) 1)); return "" + f3; });
        show("set short <- Character", () -> { H3.set(Character.valueOf('c')); return "" + f3; });
        show("set short <- Short", () -> { H3.set(Short.valueOf((short) 2)); return "" + f3; });
        show("set short <- Integer", () -> { H3.set(Integer.valueOf(3)); return "" + f3; });
        show("set short <- Long", () -> { H3.set(Long.valueOf(4)); return "" + f3; });
        show("set short <- Float", () -> { H3.set(Float.valueOf(5)); return "" + f3; });
        show("set short <- Double", () -> { H3.set(Double.valueOf(6)); return "" + f3; });
        show("set short <- String", () -> { H3.set("s"); return "" + f3; });
        show("set short <- Comparable<?>", () -> { H3.set((Comparable<?>) Integer.valueOf(9)); return "" + f3; });
        show("set short <- java.io.Serializable", () -> { H3.set((java.io.Serializable) Integer.valueOf(10)); return "" + f3; });
        show("set short <- CharSequence", () -> { H3.set((CharSequence) "t"); return "" + f3; });
        show("set short <- null", () -> { H3.set(null); return "" + f3; });
    }

    private static void get3() {
        show("get short -> boolean", () -> { boolean x = (boolean) H3.get(); return "" + x; });
        show("get short -> byte", () -> { byte x = (byte) H3.get(); return "" + x; });
        show("get short -> char", () -> { char x = (char) H3.get(); return "" + x; });
        show("get short -> short", () -> { short x = (short) H3.get(); return "" + x; });
        show("get short -> int", () -> { int x = (int) H3.get(); return "" + x; });
        show("get short -> long", () -> { long x = (long) H3.get(); return "" + x; });
        show("get short -> float", () -> { float x = (float) H3.get(); return "" + x; });
        show("get short -> double", () -> { double x = (double) H3.get(); return "" + x; });
        show("get short -> Object", () -> { Object x = (Object) H3.get(); return "" + x; });
        show("get short -> Number", () -> { Number x = (Number) H3.get(); return "" + x; });
        show("get short -> Boolean", () -> { Boolean x = (Boolean) H3.get(); return "" + x; });
        show("get short -> Byte", () -> { Byte x = (Byte) H3.get(); return "" + x; });
        show("get short -> Character", () -> { Character x = (Character) H3.get(); return "" + x; });
        show("get short -> Short", () -> { Short x = (Short) H3.get(); return "" + x; });
        show("get short -> Integer", () -> { Integer x = (Integer) H3.get(); return "" + x; });
        show("get short -> Long", () -> { Long x = (Long) H3.get(); return "" + x; });
        show("get short -> Float", () -> { Float x = (Float) H3.get(); return "" + x; });
        show("get short -> Double", () -> { Double x = (Double) H3.get(); return "" + x; });
        show("get short -> String", () -> { String x = (String) H3.get(); return "" + x; });
        show("get short -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H3.get(); return "" + x; });
        show("get short -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H3.get(); return "" + x; });
        show("get short -> CharSequence", () -> { CharSequence x = (CharSequence) H3.get(); return "" + x; });
    }

    private static void set4() {
        show("set int <- boolean", () -> { H4.set(true); return "" + f4; });
        show("set int <- byte", () -> { H4.set((byte) 1); return "" + f4; });
        show("set int <- char", () -> { H4.set('a'); return "" + f4; });
        show("set int <- short", () -> { H4.set((short) 2); return "" + f4; });
        show("set int <- int", () -> { H4.set(3); return "" + f4; });
        show("set int <- long", () -> { H4.set(4L); return "" + f4; });
        show("set int <- float", () -> { H4.set(5f); return "" + f4; });
        show("set int <- double", () -> { H4.set(6d); return "" + f4; });
        show("set int <- Object", () -> { H4.set((Object) 7); return "" + f4; });
        show("set int <- Number", () -> { H4.set((Number) 8); return "" + f4; });
        show("set int <- Boolean", () -> { H4.set(Boolean.TRUE); return "" + f4; });
        show("set int <- Byte", () -> { H4.set(Byte.valueOf((byte) 1)); return "" + f4; });
        show("set int <- Character", () -> { H4.set(Character.valueOf('c')); return "" + f4; });
        show("set int <- Short", () -> { H4.set(Short.valueOf((short) 2)); return "" + f4; });
        show("set int <- Integer", () -> { H4.set(Integer.valueOf(3)); return "" + f4; });
        show("set int <- Long", () -> { H4.set(Long.valueOf(4)); return "" + f4; });
        show("set int <- Float", () -> { H4.set(Float.valueOf(5)); return "" + f4; });
        show("set int <- Double", () -> { H4.set(Double.valueOf(6)); return "" + f4; });
        show("set int <- String", () -> { H4.set("s"); return "" + f4; });
        show("set int <- Comparable<?>", () -> { H4.set((Comparable<?>) Integer.valueOf(9)); return "" + f4; });
        show("set int <- java.io.Serializable", () -> { H4.set((java.io.Serializable) Integer.valueOf(10)); return "" + f4; });
        show("set int <- CharSequence", () -> { H4.set((CharSequence) "t"); return "" + f4; });
        show("set int <- null", () -> { H4.set(null); return "" + f4; });
    }

    private static void get4() {
        show("get int -> boolean", () -> { boolean x = (boolean) H4.get(); return "" + x; });
        show("get int -> byte", () -> { byte x = (byte) H4.get(); return "" + x; });
        show("get int -> char", () -> { char x = (char) H4.get(); return "" + x; });
        show("get int -> short", () -> { short x = (short) H4.get(); return "" + x; });
        show("get int -> int", () -> { int x = (int) H4.get(); return "" + x; });
        show("get int -> long", () -> { long x = (long) H4.get(); return "" + x; });
        show("get int -> float", () -> { float x = (float) H4.get(); return "" + x; });
        show("get int -> double", () -> { double x = (double) H4.get(); return "" + x; });
        show("get int -> Object", () -> { Object x = (Object) H4.get(); return "" + x; });
        show("get int -> Number", () -> { Number x = (Number) H4.get(); return "" + x; });
        show("get int -> Boolean", () -> { Boolean x = (Boolean) H4.get(); return "" + x; });
        show("get int -> Byte", () -> { Byte x = (Byte) H4.get(); return "" + x; });
        show("get int -> Character", () -> { Character x = (Character) H4.get(); return "" + x; });
        show("get int -> Short", () -> { Short x = (Short) H4.get(); return "" + x; });
        show("get int -> Integer", () -> { Integer x = (Integer) H4.get(); return "" + x; });
        show("get int -> Long", () -> { Long x = (Long) H4.get(); return "" + x; });
        show("get int -> Float", () -> { Float x = (Float) H4.get(); return "" + x; });
        show("get int -> Double", () -> { Double x = (Double) H4.get(); return "" + x; });
        show("get int -> String", () -> { String x = (String) H4.get(); return "" + x; });
        show("get int -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H4.get(); return "" + x; });
        show("get int -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H4.get(); return "" + x; });
        show("get int -> CharSequence", () -> { CharSequence x = (CharSequence) H4.get(); return "" + x; });
    }

    private static void set5() {
        show("set long <- boolean", () -> { H5.set(true); return "" + f5; });
        show("set long <- byte", () -> { H5.set((byte) 1); return "" + f5; });
        show("set long <- char", () -> { H5.set('a'); return "" + f5; });
        show("set long <- short", () -> { H5.set((short) 2); return "" + f5; });
        show("set long <- int", () -> { H5.set(3); return "" + f5; });
        show("set long <- long", () -> { H5.set(4L); return "" + f5; });
        show("set long <- float", () -> { H5.set(5f); return "" + f5; });
        show("set long <- double", () -> { H5.set(6d); return "" + f5; });
        show("set long <- Object", () -> { H5.set((Object) 7); return "" + f5; });
        show("set long <- Number", () -> { H5.set((Number) 8); return "" + f5; });
        show("set long <- Boolean", () -> { H5.set(Boolean.TRUE); return "" + f5; });
        show("set long <- Byte", () -> { H5.set(Byte.valueOf((byte) 1)); return "" + f5; });
        show("set long <- Character", () -> { H5.set(Character.valueOf('c')); return "" + f5; });
        show("set long <- Short", () -> { H5.set(Short.valueOf((short) 2)); return "" + f5; });
        show("set long <- Integer", () -> { H5.set(Integer.valueOf(3)); return "" + f5; });
        show("set long <- Long", () -> { H5.set(Long.valueOf(4)); return "" + f5; });
        show("set long <- Float", () -> { H5.set(Float.valueOf(5)); return "" + f5; });
        show("set long <- Double", () -> { H5.set(Double.valueOf(6)); return "" + f5; });
        show("set long <- String", () -> { H5.set("s"); return "" + f5; });
        show("set long <- Comparable<?>", () -> { H5.set((Comparable<?>) Integer.valueOf(9)); return "" + f5; });
        show("set long <- java.io.Serializable", () -> { H5.set((java.io.Serializable) Integer.valueOf(10)); return "" + f5; });
        show("set long <- CharSequence", () -> { H5.set((CharSequence) "t"); return "" + f5; });
        show("set long <- null", () -> { H5.set(null); return "" + f5; });
    }

    private static void get5() {
        show("get long -> boolean", () -> { boolean x = (boolean) H5.get(); return "" + x; });
        show("get long -> byte", () -> { byte x = (byte) H5.get(); return "" + x; });
        show("get long -> char", () -> { char x = (char) H5.get(); return "" + x; });
        show("get long -> short", () -> { short x = (short) H5.get(); return "" + x; });
        show("get long -> int", () -> { int x = (int) H5.get(); return "" + x; });
        show("get long -> long", () -> { long x = (long) H5.get(); return "" + x; });
        show("get long -> float", () -> { float x = (float) H5.get(); return "" + x; });
        show("get long -> double", () -> { double x = (double) H5.get(); return "" + x; });
        show("get long -> Object", () -> { Object x = (Object) H5.get(); return "" + x; });
        show("get long -> Number", () -> { Number x = (Number) H5.get(); return "" + x; });
        show("get long -> Boolean", () -> { Boolean x = (Boolean) H5.get(); return "" + x; });
        show("get long -> Byte", () -> { Byte x = (Byte) H5.get(); return "" + x; });
        show("get long -> Character", () -> { Character x = (Character) H5.get(); return "" + x; });
        show("get long -> Short", () -> { Short x = (Short) H5.get(); return "" + x; });
        show("get long -> Integer", () -> { Integer x = (Integer) H5.get(); return "" + x; });
        show("get long -> Long", () -> { Long x = (Long) H5.get(); return "" + x; });
        show("get long -> Float", () -> { Float x = (Float) H5.get(); return "" + x; });
        show("get long -> Double", () -> { Double x = (Double) H5.get(); return "" + x; });
        show("get long -> String", () -> { String x = (String) H5.get(); return "" + x; });
        show("get long -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H5.get(); return "" + x; });
        show("get long -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H5.get(); return "" + x; });
        show("get long -> CharSequence", () -> { CharSequence x = (CharSequence) H5.get(); return "" + x; });
    }

    private static void set6() {
        show("set float <- boolean", () -> { H6.set(true); return "" + f6; });
        show("set float <- byte", () -> { H6.set((byte) 1); return "" + f6; });
        show("set float <- char", () -> { H6.set('a'); return "" + f6; });
        show("set float <- short", () -> { H6.set((short) 2); return "" + f6; });
        show("set float <- int", () -> { H6.set(3); return "" + f6; });
        show("set float <- long", () -> { H6.set(4L); return "" + f6; });
        show("set float <- float", () -> { H6.set(5f); return "" + f6; });
        show("set float <- double", () -> { H6.set(6d); return "" + f6; });
        show("set float <- Object", () -> { H6.set((Object) 7); return "" + f6; });
        show("set float <- Number", () -> { H6.set((Number) 8); return "" + f6; });
        show("set float <- Boolean", () -> { H6.set(Boolean.TRUE); return "" + f6; });
        show("set float <- Byte", () -> { H6.set(Byte.valueOf((byte) 1)); return "" + f6; });
        show("set float <- Character", () -> { H6.set(Character.valueOf('c')); return "" + f6; });
        show("set float <- Short", () -> { H6.set(Short.valueOf((short) 2)); return "" + f6; });
        show("set float <- Integer", () -> { H6.set(Integer.valueOf(3)); return "" + f6; });
        show("set float <- Long", () -> { H6.set(Long.valueOf(4)); return "" + f6; });
        show("set float <- Float", () -> { H6.set(Float.valueOf(5)); return "" + f6; });
        show("set float <- Double", () -> { H6.set(Double.valueOf(6)); return "" + f6; });
        show("set float <- String", () -> { H6.set("s"); return "" + f6; });
        show("set float <- Comparable<?>", () -> { H6.set((Comparable<?>) Integer.valueOf(9)); return "" + f6; });
        show("set float <- java.io.Serializable", () -> { H6.set((java.io.Serializable) Integer.valueOf(10)); return "" + f6; });
        show("set float <- CharSequence", () -> { H6.set((CharSequence) "t"); return "" + f6; });
        show("set float <- null", () -> { H6.set(null); return "" + f6; });
    }

    private static void get6() {
        show("get float -> boolean", () -> { boolean x = (boolean) H6.get(); return "" + x; });
        show("get float -> byte", () -> { byte x = (byte) H6.get(); return "" + x; });
        show("get float -> char", () -> { char x = (char) H6.get(); return "" + x; });
        show("get float -> short", () -> { short x = (short) H6.get(); return "" + x; });
        show("get float -> int", () -> { int x = (int) H6.get(); return "" + x; });
        show("get float -> long", () -> { long x = (long) H6.get(); return "" + x; });
        show("get float -> float", () -> { float x = (float) H6.get(); return "" + x; });
        show("get float -> double", () -> { double x = (double) H6.get(); return "" + x; });
        show("get float -> Object", () -> { Object x = (Object) H6.get(); return "" + x; });
        show("get float -> Number", () -> { Number x = (Number) H6.get(); return "" + x; });
        show("get float -> Boolean", () -> { Boolean x = (Boolean) H6.get(); return "" + x; });
        show("get float -> Byte", () -> { Byte x = (Byte) H6.get(); return "" + x; });
        show("get float -> Character", () -> { Character x = (Character) H6.get(); return "" + x; });
        show("get float -> Short", () -> { Short x = (Short) H6.get(); return "" + x; });
        show("get float -> Integer", () -> { Integer x = (Integer) H6.get(); return "" + x; });
        show("get float -> Long", () -> { Long x = (Long) H6.get(); return "" + x; });
        show("get float -> Float", () -> { Float x = (Float) H6.get(); return "" + x; });
        show("get float -> Double", () -> { Double x = (Double) H6.get(); return "" + x; });
        show("get float -> String", () -> { String x = (String) H6.get(); return "" + x; });
        show("get float -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H6.get(); return "" + x; });
        show("get float -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H6.get(); return "" + x; });
        show("get float -> CharSequence", () -> { CharSequence x = (CharSequence) H6.get(); return "" + x; });
    }

    private static void set7() {
        show("set double <- boolean", () -> { H7.set(true); return "" + f7; });
        show("set double <- byte", () -> { H7.set((byte) 1); return "" + f7; });
        show("set double <- char", () -> { H7.set('a'); return "" + f7; });
        show("set double <- short", () -> { H7.set((short) 2); return "" + f7; });
        show("set double <- int", () -> { H7.set(3); return "" + f7; });
        show("set double <- long", () -> { H7.set(4L); return "" + f7; });
        show("set double <- float", () -> { H7.set(5f); return "" + f7; });
        show("set double <- double", () -> { H7.set(6d); return "" + f7; });
        show("set double <- Object", () -> { H7.set((Object) 7); return "" + f7; });
        show("set double <- Number", () -> { H7.set((Number) 8); return "" + f7; });
        show("set double <- Boolean", () -> { H7.set(Boolean.TRUE); return "" + f7; });
        show("set double <- Byte", () -> { H7.set(Byte.valueOf((byte) 1)); return "" + f7; });
        show("set double <- Character", () -> { H7.set(Character.valueOf('c')); return "" + f7; });
        show("set double <- Short", () -> { H7.set(Short.valueOf((short) 2)); return "" + f7; });
        show("set double <- Integer", () -> { H7.set(Integer.valueOf(3)); return "" + f7; });
        show("set double <- Long", () -> { H7.set(Long.valueOf(4)); return "" + f7; });
        show("set double <- Float", () -> { H7.set(Float.valueOf(5)); return "" + f7; });
        show("set double <- Double", () -> { H7.set(Double.valueOf(6)); return "" + f7; });
        show("set double <- String", () -> { H7.set("s"); return "" + f7; });
        show("set double <- Comparable<?>", () -> { H7.set((Comparable<?>) Integer.valueOf(9)); return "" + f7; });
        show("set double <- java.io.Serializable", () -> { H7.set((java.io.Serializable) Integer.valueOf(10)); return "" + f7; });
        show("set double <- CharSequence", () -> { H7.set((CharSequence) "t"); return "" + f7; });
        show("set double <- null", () -> { H7.set(null); return "" + f7; });
    }

    private static void get7() {
        show("get double -> boolean", () -> { boolean x = (boolean) H7.get(); return "" + x; });
        show("get double -> byte", () -> { byte x = (byte) H7.get(); return "" + x; });
        show("get double -> char", () -> { char x = (char) H7.get(); return "" + x; });
        show("get double -> short", () -> { short x = (short) H7.get(); return "" + x; });
        show("get double -> int", () -> { int x = (int) H7.get(); return "" + x; });
        show("get double -> long", () -> { long x = (long) H7.get(); return "" + x; });
        show("get double -> float", () -> { float x = (float) H7.get(); return "" + x; });
        show("get double -> double", () -> { double x = (double) H7.get(); return "" + x; });
        show("get double -> Object", () -> { Object x = (Object) H7.get(); return "" + x; });
        show("get double -> Number", () -> { Number x = (Number) H7.get(); return "" + x; });
        show("get double -> Boolean", () -> { Boolean x = (Boolean) H7.get(); return "" + x; });
        show("get double -> Byte", () -> { Byte x = (Byte) H7.get(); return "" + x; });
        show("get double -> Character", () -> { Character x = (Character) H7.get(); return "" + x; });
        show("get double -> Short", () -> { Short x = (Short) H7.get(); return "" + x; });
        show("get double -> Integer", () -> { Integer x = (Integer) H7.get(); return "" + x; });
        show("get double -> Long", () -> { Long x = (Long) H7.get(); return "" + x; });
        show("get double -> Float", () -> { Float x = (Float) H7.get(); return "" + x; });
        show("get double -> Double", () -> { Double x = (Double) H7.get(); return "" + x; });
        show("get double -> String", () -> { String x = (String) H7.get(); return "" + x; });
        show("get double -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H7.get(); return "" + x; });
        show("get double -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H7.get(); return "" + x; });
        show("get double -> CharSequence", () -> { CharSequence x = (CharSequence) H7.get(); return "" + x; });
    }

    private static void set8() {
        show("set Object <- boolean", () -> { H8.set(true); return "" + f8; });
        show("set Object <- byte", () -> { H8.set((byte) 1); return "" + f8; });
        show("set Object <- char", () -> { H8.set('a'); return "" + f8; });
        show("set Object <- short", () -> { H8.set((short) 2); return "" + f8; });
        show("set Object <- int", () -> { H8.set(3); return "" + f8; });
        show("set Object <- long", () -> { H8.set(4L); return "" + f8; });
        show("set Object <- float", () -> { H8.set(5f); return "" + f8; });
        show("set Object <- double", () -> { H8.set(6d); return "" + f8; });
        show("set Object <- Object", () -> { H8.set((Object) 7); return "" + f8; });
        show("set Object <- Number", () -> { H8.set((Number) 8); return "" + f8; });
        show("set Object <- Boolean", () -> { H8.set(Boolean.TRUE); return "" + f8; });
        show("set Object <- Byte", () -> { H8.set(Byte.valueOf((byte) 1)); return "" + f8; });
        show("set Object <- Character", () -> { H8.set(Character.valueOf('c')); return "" + f8; });
        show("set Object <- Short", () -> { H8.set(Short.valueOf((short) 2)); return "" + f8; });
        show("set Object <- Integer", () -> { H8.set(Integer.valueOf(3)); return "" + f8; });
        show("set Object <- Long", () -> { H8.set(Long.valueOf(4)); return "" + f8; });
        show("set Object <- Float", () -> { H8.set(Float.valueOf(5)); return "" + f8; });
        show("set Object <- Double", () -> { H8.set(Double.valueOf(6)); return "" + f8; });
        show("set Object <- String", () -> { H8.set("s"); return "" + f8; });
        show("set Object <- Comparable<?>", () -> { H8.set((Comparable<?>) Integer.valueOf(9)); return "" + f8; });
        show("set Object <- java.io.Serializable", () -> { H8.set((java.io.Serializable) Integer.valueOf(10)); return "" + f8; });
        show("set Object <- CharSequence", () -> { H8.set((CharSequence) "t"); return "" + f8; });
        show("set Object <- null", () -> { H8.set(null); return "" + f8; });
    }

    private static void get8() {
        show("get Object -> boolean", () -> { boolean x = (boolean) H8.get(); return "" + x; });
        show("get Object -> byte", () -> { byte x = (byte) H8.get(); return "" + x; });
        show("get Object -> char", () -> { char x = (char) H8.get(); return "" + x; });
        show("get Object -> short", () -> { short x = (short) H8.get(); return "" + x; });
        show("get Object -> int", () -> { int x = (int) H8.get(); return "" + x; });
        show("get Object -> long", () -> { long x = (long) H8.get(); return "" + x; });
        show("get Object -> float", () -> { float x = (float) H8.get(); return "" + x; });
        show("get Object -> double", () -> { double x = (double) H8.get(); return "" + x; });
        show("get Object -> Object", () -> { Object x = (Object) H8.get(); return "" + x; });
        show("get Object -> Number", () -> { Number x = (Number) H8.get(); return "" + x; });
        show("get Object -> Boolean", () -> { Boolean x = (Boolean) H8.get(); return "" + x; });
        show("get Object -> Byte", () -> { Byte x = (Byte) H8.get(); return "" + x; });
        show("get Object -> Character", () -> { Character x = (Character) H8.get(); return "" + x; });
        show("get Object -> Short", () -> { Short x = (Short) H8.get(); return "" + x; });
        show("get Object -> Integer", () -> { Integer x = (Integer) H8.get(); return "" + x; });
        show("get Object -> Long", () -> { Long x = (Long) H8.get(); return "" + x; });
        show("get Object -> Float", () -> { Float x = (Float) H8.get(); return "" + x; });
        show("get Object -> Double", () -> { Double x = (Double) H8.get(); return "" + x; });
        show("get Object -> String", () -> { String x = (String) H8.get(); return "" + x; });
        show("get Object -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H8.get(); return "" + x; });
        show("get Object -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H8.get(); return "" + x; });
        show("get Object -> CharSequence", () -> { CharSequence x = (CharSequence) H8.get(); return "" + x; });
    }

    private static void set9() {
        show("set String <- boolean", () -> { H9.set(true); return "" + f9; });
        show("set String <- byte", () -> { H9.set((byte) 1); return "" + f9; });
        show("set String <- char", () -> { H9.set('a'); return "" + f9; });
        show("set String <- short", () -> { H9.set((short) 2); return "" + f9; });
        show("set String <- int", () -> { H9.set(3); return "" + f9; });
        show("set String <- long", () -> { H9.set(4L); return "" + f9; });
        show("set String <- float", () -> { H9.set(5f); return "" + f9; });
        show("set String <- double", () -> { H9.set(6d); return "" + f9; });
        show("set String <- Object", () -> { H9.set((Object) 7); return "" + f9; });
        show("set String <- Number", () -> { H9.set((Number) 8); return "" + f9; });
        show("set String <- Boolean", () -> { H9.set(Boolean.TRUE); return "" + f9; });
        show("set String <- Byte", () -> { H9.set(Byte.valueOf((byte) 1)); return "" + f9; });
        show("set String <- Character", () -> { H9.set(Character.valueOf('c')); return "" + f9; });
        show("set String <- Short", () -> { H9.set(Short.valueOf((short) 2)); return "" + f9; });
        show("set String <- Integer", () -> { H9.set(Integer.valueOf(3)); return "" + f9; });
        show("set String <- Long", () -> { H9.set(Long.valueOf(4)); return "" + f9; });
        show("set String <- Float", () -> { H9.set(Float.valueOf(5)); return "" + f9; });
        show("set String <- Double", () -> { H9.set(Double.valueOf(6)); return "" + f9; });
        show("set String <- String", () -> { H9.set("s"); return "" + f9; });
        show("set String <- Comparable<?>", () -> { H9.set((Comparable<?>) Integer.valueOf(9)); return "" + f9; });
        show("set String <- java.io.Serializable", () -> { H9.set((java.io.Serializable) Integer.valueOf(10)); return "" + f9; });
        show("set String <- CharSequence", () -> { H9.set((CharSequence) "t"); return "" + f9; });
        show("set String <- null", () -> { H9.set(null); return "" + f9; });
    }

    private static void get9() {
        show("get String -> boolean", () -> { boolean x = (boolean) H9.get(); return "" + x; });
        show("get String -> byte", () -> { byte x = (byte) H9.get(); return "" + x; });
        show("get String -> char", () -> { char x = (char) H9.get(); return "" + x; });
        show("get String -> short", () -> { short x = (short) H9.get(); return "" + x; });
        show("get String -> int", () -> { int x = (int) H9.get(); return "" + x; });
        show("get String -> long", () -> { long x = (long) H9.get(); return "" + x; });
        show("get String -> float", () -> { float x = (float) H9.get(); return "" + x; });
        show("get String -> double", () -> { double x = (double) H9.get(); return "" + x; });
        show("get String -> Object", () -> { Object x = (Object) H9.get(); return "" + x; });
        show("get String -> Number", () -> { Number x = (Number) H9.get(); return "" + x; });
        show("get String -> Boolean", () -> { Boolean x = (Boolean) H9.get(); return "" + x; });
        show("get String -> Byte", () -> { Byte x = (Byte) H9.get(); return "" + x; });
        show("get String -> Character", () -> { Character x = (Character) H9.get(); return "" + x; });
        show("get String -> Short", () -> { Short x = (Short) H9.get(); return "" + x; });
        show("get String -> Integer", () -> { Integer x = (Integer) H9.get(); return "" + x; });
        show("get String -> Long", () -> { Long x = (Long) H9.get(); return "" + x; });
        show("get String -> Float", () -> { Float x = (Float) H9.get(); return "" + x; });
        show("get String -> Double", () -> { Double x = (Double) H9.get(); return "" + x; });
        show("get String -> String", () -> { String x = (String) H9.get(); return "" + x; });
        show("get String -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H9.get(); return "" + x; });
        show("get String -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H9.get(); return "" + x; });
        show("get String -> CharSequence", () -> { CharSequence x = (CharSequence) H9.get(); return "" + x; });
    }

    private static void set10() {
        show("set Integer <- boolean", () -> { H10.set(true); return "" + f10; });
        show("set Integer <- byte", () -> { H10.set((byte) 1); return "" + f10; });
        show("set Integer <- char", () -> { H10.set('a'); return "" + f10; });
        show("set Integer <- short", () -> { H10.set((short) 2); return "" + f10; });
        show("set Integer <- int", () -> { H10.set(3); return "" + f10; });
        show("set Integer <- long", () -> { H10.set(4L); return "" + f10; });
        show("set Integer <- float", () -> { H10.set(5f); return "" + f10; });
        show("set Integer <- double", () -> { H10.set(6d); return "" + f10; });
        show("set Integer <- Object", () -> { H10.set((Object) 7); return "" + f10; });
        show("set Integer <- Number", () -> { H10.set((Number) 8); return "" + f10; });
        show("set Integer <- Boolean", () -> { H10.set(Boolean.TRUE); return "" + f10; });
        show("set Integer <- Byte", () -> { H10.set(Byte.valueOf((byte) 1)); return "" + f10; });
        show("set Integer <- Character", () -> { H10.set(Character.valueOf('c')); return "" + f10; });
        show("set Integer <- Short", () -> { H10.set(Short.valueOf((short) 2)); return "" + f10; });
        show("set Integer <- Integer", () -> { H10.set(Integer.valueOf(3)); return "" + f10; });
        show("set Integer <- Long", () -> { H10.set(Long.valueOf(4)); return "" + f10; });
        show("set Integer <- Float", () -> { H10.set(Float.valueOf(5)); return "" + f10; });
        show("set Integer <- Double", () -> { H10.set(Double.valueOf(6)); return "" + f10; });
        show("set Integer <- String", () -> { H10.set("s"); return "" + f10; });
        show("set Integer <- Comparable<?>", () -> { H10.set((Comparable<?>) Integer.valueOf(9)); return "" + f10; });
        show("set Integer <- java.io.Serializable", () -> { H10.set((java.io.Serializable) Integer.valueOf(10)); return "" + f10; });
        show("set Integer <- CharSequence", () -> { H10.set((CharSequence) "t"); return "" + f10; });
        show("set Integer <- null", () -> { H10.set(null); return "" + f10; });
    }

    private static void get10() {
        show("get Integer -> boolean", () -> { boolean x = (boolean) H10.get(); return "" + x; });
        show("get Integer -> byte", () -> { byte x = (byte) H10.get(); return "" + x; });
        show("get Integer -> char", () -> { char x = (char) H10.get(); return "" + x; });
        show("get Integer -> short", () -> { short x = (short) H10.get(); return "" + x; });
        show("get Integer -> int", () -> { int x = (int) H10.get(); return "" + x; });
        show("get Integer -> long", () -> { long x = (long) H10.get(); return "" + x; });
        show("get Integer -> float", () -> { float x = (float) H10.get(); return "" + x; });
        show("get Integer -> double", () -> { double x = (double) H10.get(); return "" + x; });
        show("get Integer -> Object", () -> { Object x = (Object) H10.get(); return "" + x; });
        show("get Integer -> Number", () -> { Number x = (Number) H10.get(); return "" + x; });
        show("get Integer -> Boolean", () -> { Boolean x = (Boolean) H10.get(); return "" + x; });
        show("get Integer -> Byte", () -> { Byte x = (Byte) H10.get(); return "" + x; });
        show("get Integer -> Character", () -> { Character x = (Character) H10.get(); return "" + x; });
        show("get Integer -> Short", () -> { Short x = (Short) H10.get(); return "" + x; });
        show("get Integer -> Integer", () -> { Integer x = (Integer) H10.get(); return "" + x; });
        show("get Integer -> Long", () -> { Long x = (Long) H10.get(); return "" + x; });
        show("get Integer -> Float", () -> { Float x = (Float) H10.get(); return "" + x; });
        show("get Integer -> Double", () -> { Double x = (Double) H10.get(); return "" + x; });
        show("get Integer -> String", () -> { String x = (String) H10.get(); return "" + x; });
        show("get Integer -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H10.get(); return "" + x; });
        show("get Integer -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H10.get(); return "" + x; });
        show("get Integer -> CharSequence", () -> { CharSequence x = (CharSequence) H10.get(); return "" + x; });
    }

    private static void set11() {
        show("set Number <- boolean", () -> { H11.set(true); return "" + f11; });
        show("set Number <- byte", () -> { H11.set((byte) 1); return "" + f11; });
        show("set Number <- char", () -> { H11.set('a'); return "" + f11; });
        show("set Number <- short", () -> { H11.set((short) 2); return "" + f11; });
        show("set Number <- int", () -> { H11.set(3); return "" + f11; });
        show("set Number <- long", () -> { H11.set(4L); return "" + f11; });
        show("set Number <- float", () -> { H11.set(5f); return "" + f11; });
        show("set Number <- double", () -> { H11.set(6d); return "" + f11; });
        show("set Number <- Object", () -> { H11.set((Object) 7); return "" + f11; });
        show("set Number <- Number", () -> { H11.set((Number) 8); return "" + f11; });
        show("set Number <- Boolean", () -> { H11.set(Boolean.TRUE); return "" + f11; });
        show("set Number <- Byte", () -> { H11.set(Byte.valueOf((byte) 1)); return "" + f11; });
        show("set Number <- Character", () -> { H11.set(Character.valueOf('c')); return "" + f11; });
        show("set Number <- Short", () -> { H11.set(Short.valueOf((short) 2)); return "" + f11; });
        show("set Number <- Integer", () -> { H11.set(Integer.valueOf(3)); return "" + f11; });
        show("set Number <- Long", () -> { H11.set(Long.valueOf(4)); return "" + f11; });
        show("set Number <- Float", () -> { H11.set(Float.valueOf(5)); return "" + f11; });
        show("set Number <- Double", () -> { H11.set(Double.valueOf(6)); return "" + f11; });
        show("set Number <- String", () -> { H11.set("s"); return "" + f11; });
        show("set Number <- Comparable<?>", () -> { H11.set((Comparable<?>) Integer.valueOf(9)); return "" + f11; });
        show("set Number <- java.io.Serializable", () -> { H11.set((java.io.Serializable) Integer.valueOf(10)); return "" + f11; });
        show("set Number <- CharSequence", () -> { H11.set((CharSequence) "t"); return "" + f11; });
        show("set Number <- null", () -> { H11.set(null); return "" + f11; });
    }

    private static void get11() {
        show("get Number -> boolean", () -> { boolean x = (boolean) H11.get(); return "" + x; });
        show("get Number -> byte", () -> { byte x = (byte) H11.get(); return "" + x; });
        show("get Number -> char", () -> { char x = (char) H11.get(); return "" + x; });
        show("get Number -> short", () -> { short x = (short) H11.get(); return "" + x; });
        show("get Number -> int", () -> { int x = (int) H11.get(); return "" + x; });
        show("get Number -> long", () -> { long x = (long) H11.get(); return "" + x; });
        show("get Number -> float", () -> { float x = (float) H11.get(); return "" + x; });
        show("get Number -> double", () -> { double x = (double) H11.get(); return "" + x; });
        show("get Number -> Object", () -> { Object x = (Object) H11.get(); return "" + x; });
        show("get Number -> Number", () -> { Number x = (Number) H11.get(); return "" + x; });
        show("get Number -> Boolean", () -> { Boolean x = (Boolean) H11.get(); return "" + x; });
        show("get Number -> Byte", () -> { Byte x = (Byte) H11.get(); return "" + x; });
        show("get Number -> Character", () -> { Character x = (Character) H11.get(); return "" + x; });
        show("get Number -> Short", () -> { Short x = (Short) H11.get(); return "" + x; });
        show("get Number -> Integer", () -> { Integer x = (Integer) H11.get(); return "" + x; });
        show("get Number -> Long", () -> { Long x = (Long) H11.get(); return "" + x; });
        show("get Number -> Float", () -> { Float x = (Float) H11.get(); return "" + x; });
        show("get Number -> Double", () -> { Double x = (Double) H11.get(); return "" + x; });
        show("get Number -> String", () -> { String x = (String) H11.get(); return "" + x; });
        show("get Number -> Comparable<?>", () -> { Comparable<?> x = (Comparable<?>) H11.get(); return "" + x; });
        show("get Number -> java.io.Serializable", () -> { java.io.Serializable x = (java.io.Serializable) H11.get(); return "" + x; });
        show("get Number -> CharSequence", () -> { CharSequence x = (CharSequence) H11.get(); return "" + x; });
    }

    private static final Object[] VALUES = {null, true, (byte) 1, 'c', (short) 2, 3, 4L, 5f, 6d, "s",
        new java.math.BigInteger("5"), new java.util.concurrent.atomic.AtomicInteger(3), new int[0]};

    // Through a handle that is a parameter.
    private static void dynamic(String type, VarHandle h) {
        for (Object v : VALUES) {
            show("dyn " + type + " <- " + (v == null ? null : v.getClass().getSimpleName()), () -> {
                h.set(v);
                Object held = h.get();
                return held == null || held instanceof int[] ? "" + (held == null) : "" + held;
            });
        }
        show("dyn get " + type + " as int", () -> "" + (int) h.get());
        show("dyn get " + type + " as long", () -> "" + (long) h.get());
        show("dyn get " + type + " as Object", () -> {
            Object held = h.get();
            return held == null ? "null" : held.getClass().getSimpleName();
        });
        show("dyn get " + type + " as Long", () -> "" + (Long) h.get());
        show("dyn set " + type + " <- int", () -> {
            h.set(1);
            return "";
        });
        show("dyn set " + type + " <- String", () -> {
            h.set("text");
            return "";
        });
    }

    public static void main(String[] args) {
        set0();
        get0();
        set1();
        get1();
        set2();
        get2();
        set3();
        get3();
        set4();
        get4();
        set5();
        get5();
        set6();
        get6();
        set7();
        get7();
        set8();
        get8();
        set9();
        get9();
        set10();
        get10();
        set11();
        get11();
        dynamic("boolean", H0);
        dynamic("byte", H1);
        dynamic("char", H2);
        dynamic("short", H3);
        dynamic("int", H4);
        dynamic("long", H5);
        dynamic("float", H6);
        dynamic("double", H7);
        dynamic("Object", H8);
        dynamic("String", H9);
        dynamic("Integer", H10);
        dynamic("Number", H11);
    }
}
