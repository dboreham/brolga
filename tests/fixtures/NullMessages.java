import java.util.*;
public class NullMessages {
    static class N { int f; long g; N next; int[] arr; String s; static N st; int m() { return 1; } void v(int a, long b) {} N self() { return this; } }
    static N nul() { return null; }
    static N[] nuls = new N[3];
    static int[][] grid = new int[2][];
    static N sf;
    static int[] sarr;
    N tf; N[] tarr;
    static int idx() { return 1; }
    interface I { void run(); default void d(){} }
    static void p(String label, Runnable r) {
        try { r.run(); System.out.println(label + ": no exception"); }
        catch (NullPointerException e) { System.out.println(label + ": " + e.getMessage()); }
        catch (RuntimeException e) { System.out.println(label + ": " + e); }
    }
    static void invokeLocal() { String s = null; s.length(); }
    static void invokeParam(String s) { s.length(); }
    static void invokeParam2(int a, long b, String s) { s.length(); }
    void invokeThisField() { tf.m(); }
    static void invokeStatic() { sf.m(); }
    static void invokeElemConst() { nuls[2].m(); }
    static void invokeElemVar(int i) { nuls[i].m(); }
    static void invokeElemCalc(int i) { nuls[i + 1].m(); }
    static void invokeElemCall() { nuls[idx()].m(); }
    static void invokeResult() { nul().m(); }
    static void invokeConst() { ((String) null).length(); }
    static void chain() { N n = new N(); n.next.next.m(); }
    static void chain2() { N n = new N(); n.next = new N(); n.next.next.f++; }
    static void cast(Object o) { ((String) o).length(); }
    static void merge(boolean b) { N n = b ? null : nul(); n.m(); }
    static void mergeSame(boolean b, N a) { (b ? a : sf).m(); }
    static void loop() { N n = new N(); while (true) { n = n.next; n.m(); } }
    static void getf(N n) { int x = n.f; }
    static void getfl(N n) { long x = n.g; }
    static void putf(N n) { n.f = 1; }
    static void putfl(N n) { n.g = 1; }
    static void compound(N n) { n.f += 2; }
    static void iaload(int[] a) { int x = a[0]; }
    static void iastore(int[] a) { a[0] = 1; }
    static void laload(long[] a) { long x = a[0]; }
    static void faload(float[] a) { float x = a[0]; }
    static void daload(double[] a) { double x = a[0]; }
    static void aaload(Object[] a) { Object x = a[0]; }
    static void baload(byte[] a) { byte x = a[0]; }
    static void zaload(boolean[] a) { boolean x = a[0]; }
    static void caload(char[] a) { char x = a[0]; }
    static void saload(short[] a) { short x = a[0]; }
    static void lastore(long[] a) { a[0] = 1; }
    static void fastore(float[] a) { a[0] = 1; }
    static void dastore(double[] a) { a[0] = 1; }
    static void aastore(Object[] a) { a[0] = null; }
    static void bastore(byte[] a) { a[0] = 1; }
    static void zastore(boolean[] a) { a[0] = true; }
    static void castore(char[] a) { a[0] = 1; }
    static void sastore(short[] a) { a[0] = 1; }
    static void length(int[] a) { int x = a.length; }
    static void lengthField(N n) { int x = n.arr.length; }
    static void elem2() { grid[1][0] = 1; }
    static void forEach(int[] a) { for (int x : a) {} }
    static void forEachList(List<String> a) { for (String x : a) {} }
    static void athrowLocal() { RuntimeException e = null; throw e; }
    static void athrowConst() { throw null; }
    static void monitor(Object o) { synchronized (o) {} }
    static void monitorField(N n) { synchronized (n.next) {} }
    static void unbox(Integer i) { int x = i; }
    static void switchString(String s) { switch (s) { case "a" -> {} default -> {} } }
    enum E { A, B }
    static void switchEnum(E e) { switch (e) { case A -> {} default -> {} } }
    static void switchInteger(Integer i) { switch (i) { case 1 -> {} default -> {} } }
    static void concatSwitch(Object o) { switch (o) { case String s -> {} default -> {} } }
    record R(int a) {}
    static void recordPat(Object o) { if (o instanceof R(var a)) {} }
    static void assertNN(N n) { assert n != null; }
    static void iface(I i) { i.run(); }
    static void ifaceD(I i) { i.d(); }
    static void argsInv(N n) { n.v(1, 2L); }
    static void argsEval(N n) { n.v(idx(), 2L); }
    static void getClassP(Object o) { o.getClass(); }
    static void hashP(Object o) { o.hashCode(); }
    static void equalsP(Object o) { o.equals(o); }
    static void cloneP(int[] o) { o.clone(); }
    static void generic(List<String[]> l) { int n = l.get(0).length; }
    static void superFieldViaSelf(N n) { n.self().next.self().f = 2; }
    static void lambdaRef(String s) { Supplier x = s::length; }
    interface Supplier { int get(); }
    static void innerNew(NullMessages m) { m.new Inner(); }
    class Inner {}
    static void arrayOfArray(int[][] a) { int x = a[0][1]; }
    static void elemOfField(N n) { n.arr[0]++; }
    static void statArr() { sarr[idx()] = 2; }
    static void thisArr(NullMessages m) { m.tarr[m.tarr.length - 1].m(); }
    static void constIdx(N[] a) { a[100000].m(); }
    static void bigIdx(N[] a, int i, int j) { a[i * j - 1].m(); }
    static void neg(N[] a, int i) { a[-i].m(); }
    static void conv(N[] a, long i, byte b) { a[(int) i].f = a[b].f; }
    static void idxArr(N[] a, int[] ix) { a[ix[0]].m(); }
    static void idxField(N[] a, N n) { a[n.f].m(); }
    static void idxLen(N[] a) { a[a.length - 1].m(); }
    static void staticOther() { N.st.next.m(); }
    public static void main(String[] args) {
        NullMessages t = new NullMessages();
        p("invokeLocal", () -> invokeLocal());
        p("invokeParam", () -> invokeParam(null));
        p("invokeParam2", () -> invokeParam2(1, 2, null));
        p("invokeThisField", () -> t.invokeThisField());
        p("invokeStatic", () -> invokeStatic());
        p("invokeElemConst", () -> invokeElemConst());
        p("invokeElemVar", () -> invokeElemVar(1));
        p("invokeElemCalc", () -> invokeElemCalc(1));
        p("invokeElemCall", () -> invokeElemCall());
        p("invokeResult", () -> invokeResult());
        p("invokeConst", () -> invokeConst());
        p("chain", () -> chain());
        p("chain2", () -> chain2());
        p("cast", () -> cast(null));
        p("merge", () -> merge(true));
        p("mergeSame", () -> mergeSame(true, null));
        p("loop", () -> loop());
        p("getf", () -> getf(null));
        p("getfl", () -> getfl(null));
        p("putf", () -> putf(null));
        p("putfl", () -> putfl(null));
        p("compound", () -> compound(null));
        p("iaload", () -> iaload(null));
        p("iastore", () -> iastore(null));
        p("laload", () -> laload(null));
        p("faload", () -> faload(null));
        p("daload", () -> daload(null));
        p("aaload", () -> aaload(null));
        p("baload", () -> baload(null));
        p("zaload", () -> zaload(null));
        p("caload", () -> caload(null));
        p("saload", () -> saload(null));
        p("lastore", () -> lastore(null));
        p("fastore", () -> fastore(null));
        p("dastore", () -> dastore(null));
        p("aastore", () -> aastore(null));
        p("bastore", () -> bastore(null));
        p("zastore", () -> zastore(null));
        p("castore", () -> castore(null));
        p("sastore", () -> sastore(null));
        p("length", () -> length(null));
        p("lengthField", () -> lengthField(new N()));
        p("elem2", () -> elem2());
        p("forEach", () -> forEach(null));
        p("forEachList", () -> forEachList(null));
        p("athrowLocal", () -> athrowLocal());
        p("athrowConst", () -> athrowConst());
        p("monitor", () -> monitor(null));
        p("monitorField", () -> monitorField(new N()));
        p("unbox", () -> unbox(null));
        p("switchString", () -> switchString(null));
        p("switchEnum", () -> switchEnum(null));
        p("switchInteger", () -> switchInteger(null));
        p("concatSwitch", () -> concatSwitch(null));
        p("recordPat", () -> recordPat(null));
        p("iface", () -> iface(null));
        p("ifaceD", () -> ifaceD(null));
        p("argsInv", () -> argsInv(null));
        p("argsEval", () -> argsEval(null));
        p("getClass", () -> getClassP(null));
        p("hashCode", () -> hashP(null));
        p("equals", () -> equalsP(null));
        p("clone", () -> cloneP(null));
        p("generic", () -> generic(Collections.singletonList(null)));
        p("selfchain", () -> superFieldViaSelf(new N()));
        p("lambdaRef", () -> lambdaRef(null));
        p("innerNew", () -> innerNew(null));
        p("arrayOfArray", () -> arrayOfArray(new int[1][]));
        p("elemOfField", () -> elemOfField(new N()));
        p("statArr", () -> statArr());
        p("thisArr", () -> { t.tarr = new N[2]; thisArr(t); });
        p("constIdx", () -> constIdx(new N[100001]));
        p("bigIdx", () -> bigIdx(new N[10], 2, 3));
        p("neg", () -> neg(new N[10], -2));
        p("conv", () -> conv(new N[10], 1, (byte)2));
        p("idxArr", () -> idxArr(new N[10], new int[1]));
        p("idxField", () -> idxField(new N[10], new N()));
        p("idxLen", () -> idxLen(new N[10]));
        p("staticOther", () -> staticOther());
        p("new NPE", () -> { throw new NullPointerException(); });
        p("new NPE msg", () -> { throw new NullPointerException("x"); });
        p("requireNonNull", () -> Objects.requireNonNull(null));
        p("requireNonNullMsg", () -> Objects.requireNonNull(null, "boom"));
        p("lib List.of", () -> List.of((Object) null));
        p("lib arraycopy", () -> System.arraycopy(null, 0, new int[1], 0, 1));
        p("lib parseInt", () -> Integer.parseInt(null));
        p("lib valueOfE", () -> E.valueOf(null));
        p("lib stringSwitch", () -> "a".equalsIgnoreCase(null));
        p("lambda param", () -> { java.util.function.Consumer<String> c = s -> s.length(); c.accept(null); });
        p("lambda capture", () -> { String q = args.length > 100 ? "" : null; int z = 3; Runnable c = () -> System.out.println(z + q.length()); c.run(); });
        p("methodref unbound", () -> { java.util.function.Function<String,Integer> f = String::length; f.apply(null); });
        p("methodref unbound user", () -> { java.util.function.Function<N,Integer> f = N::m; f.apply(null); });
        p("unbox lambda", () -> { java.util.function.IntFunction<String> f = i -> ""; Integer k = null; f.apply(k); });
        p("unbox generic bridge", () -> { java.util.function.ToIntFunction<Integer> f = i -> i; f.applyAsInt(null); });
        p("compare", () -> new Cmp().compareTo(null));
        NullMessagesV.run();
        NullMessagesT.run();
        NullMessagesW.run();
        runtimeMethods();
        elsewhere();
        extra();
    }

    // Calls of String and Class methods, which run inline or in the runtime.
    static void sLength(String s) { s.length(); }
    static void sIsEmpty(String s) { s.isEmpty(); }
    static void sCharAt(String s) { s.charAt(0); }
    static void sHash(String s) { s.hashCode(); }
    static void sEquals(String s) { s.equals("a"); }
    static void sCompare(String s) { s.compareTo("a"); }
    static void sConcat(String s) { s.concat("a"); }
    static void sSubstring(String s) { s.substring(1); }
    static void sSubstring2(String s) { s.substring(1, 2); }
    static void sStarts(String s) { s.startsWith("a"); }
    static void sIndex(String s) { s.indexOf('a'); }
    static void sTrim(String s) { s.trim(); }
    static void sLower(String s) { s.toLowerCase(); }
    static void sIntern(String s) { s.intern(); }
    static void sToString(String s) { s.toString(); }
    static void cName(Class<?> c) { c.getName(); }
    static void cSimple(Class<?> c) { c.getSimpleName(); }
    static void eMessage(Exception e) { e.getMessage(); }
    static void eTrace(Exception e) { e.printStackTrace(); }
    static void eThrowable(Throwable t) { t.getCause(); }
    static void boxed(Long l) { long x = l; }

    // A receiver whose interface has several implementers, and one with a single implementer.
    interface Shape { int area(); }
    static final class Square implements Shape { public int area() { return 1; } }
    static final class Circle implements Shape { public int area() { return 3; } }
    interface Lone { int only(); }
    static final class OnlyOne implements Lone { public int only() { return 1; } }
    static abstract class Base { abstract int get(); }
    static class One extends Base { int get() { return 1; } }
    static class Two extends Base { int get() { return 2; } }
    static int area(Shape s) { return s.area(); }
    static int only(Lone l) { return l.only(); }
    static int base(Base b) { return b.get(); }

    // Methods small enough to inline, so the check stands in another function.
    static class Box { int v; Box inner; int[] data; int read() { return v; } Box in() { return inner; } }
    static int readIn(Box b) { return b.v; }
    static int outer(Box b) { return readIn(b.inner); }
    static int virtualInlined(Box b) { return b.in().read(); }
    // Two checks of one reference, of which the optimizer keeps the first.
    static int twice(Box b) { int x = b.v; x += b.inner.v; return x + b.v; }
    static void storeThenLoad(Box b) { b.v = 1; int x = b.v; }
    static int loopRead(Box[] boxes) { int sum = 0; for (int i = 0; i < boxes.length; i++) { sum += boxes[i].v; } return sum; }
    static int loopData(Box b, int n) { int sum = 0; for (int i = 0; i < n; i++) { sum += b.data[i]; } return sum; }

    static class Named extends NullPointerException {
        private static final long serialVersionUID = 1;
        Named() { super(); }
    }

    static void r1(String x) throws Exception { x.codePointAt(0); }
    static void r2(String x) throws Exception { x.toUpperCase(); }
    static void r3(String x) throws Exception { x.replace('a', 'b'); }
    static void r4(String x) throws Exception { x.lastIndexOf('a'); }
    static void r5(String x) throws Exception { x.isBlank(); }
    static void r6(String x) throws Exception { x.equalsIgnoreCase("a"); }
    static void r7(String x) throws Exception { x.compareToIgnoreCase("a"); }
    static void r8(String x) throws Exception { x.endsWith("a"); }
    static void r9(String x) throws Exception { x.indexOf("a"); }
    static void r10(String x) throws Exception { x.charAt(5); }
    static void r11(String x) throws Exception { x.chars(); }
    static void r12(String x) throws Exception { x.toCharArray(); }
    static void r13(String x) throws Exception { x.hashCode(); }
    static void r14(String x) throws Exception { x.formatted(); }
    static void r15(String x) throws Exception { x.strip(); }
    static void r16(String x) throws Exception { x.getBytes(); }
    static void r17(String x) throws Exception { x.matches("a"); }
    static void r18(String x) throws Exception { x.split(","); }
    static void r19(String x) throws Exception { x.repeat(2); }
    static void r20(String x) throws Exception { x.contains("a"); }
    static void r21(String x) throws Exception { x.compareTo("a"); }
    static void r22(Class<?> x) throws Exception { x.isInterface(); }
    static void r23(Class<?> x) throws Exception { x.isAssignableFrom(String.class); }
    static void r24(Class<?> x) throws Exception { x.getModifiers(); }
    static void r25(Class<?> x) throws Exception { x.isInstance(1); }
    static void r26(Class<?> x) throws Exception { x.getComponentType(); }
    static void r27(Class<?> x) throws Exception { x.getSuperclass(); }
    static void r28(Class<?> x) throws Exception { x.getEnumConstants(); }
    static void r29(Class<?> x) throws Exception { x.desiredAssertionStatus(); }
    static void r30(Class<?> x) throws Exception { x.isArray(); }
    static void r32(Class<?> x) throws Exception { x.hashCode(); }
    static void r33(Class<?> x) throws Exception { x.toString(); }
    static void r34(Class<?> x) throws Exception { x.cast(1); }
    static void r36(Throwable x) throws Exception { x.initCause(null); }
    static void r37(Throwable x) throws Exception { x.addSuppressed(new RuntimeException()); }
    static void r38(Throwable x) throws Exception { x.getSuppressed(); }
    static void r39(Throwable x) throws Exception { x.getLocalizedMessage(); }
    static void r40(Throwable x) throws Exception { x.fillInStackTrace(); }
    static void r41(Throwable x) throws Exception { x.getStackTrace(); }
    static void r42(Throwable x) throws Exception { x.setStackTrace(new StackTraceElement[0]); }
    static void r43(Throwable x) throws Exception { x.toString(); }
    static void r44(Throwable x) throws Exception { x.hashCode(); }
    static void r45(Throwable x) throws Exception { x.equals(null); }
    static void r46(Throwable x) throws Exception { x.getClass(); }
    static void r47(int[] x) throws Exception { x.clone(); }
    static void r48(int[] x) throws Exception { x.hashCode(); }
    static void r49(int[] x) throws Exception { x.equals(null); }
    static void r50(int[] x) throws Exception { x.getClass(); }
    static void r51(int[] x) throws Exception { x.toString(); }
    static void r52(Object x) throws Exception { x.wait(); }
    static void r53(Object x) throws Exception { x.notifyAll(); }
    static void r54(Object x) throws Exception { x.toString(); }
    static void r55(Object x) throws Exception { x.hashCode(); }

    static class Init { static int v; static { String s = null; s.length(); } }
    static class Ctor { int v; Ctor(Ctor other) { v = other.v; } }
    static class Field { Ctor c; int v = c.v; }
    record Rec(String s) { Rec { s.length(); } }
    interface Def { default int size(String s) { return s.length(); } }
    enum Kind { ONE; int size(String s) { return s.length(); } }
    static int inFinally(String s) { int n = 0; try { n = s.length(); } finally { n++; } return n; }
    static void uncaughtIn(String s) { s.length(); }

    static void elsewhere() {
        try { System.out.println(Init.v); } catch (ExceptionInInitializerError e) { System.out.println("init: " + e.getCause().getMessage()); }
        p("ctor", () -> new Ctor(null));
        p("field", () -> new Field());
        p("record", () -> new Rec(null));
        p("default", () -> new Def() {}.size(null));
        p("enum", () -> Kind.ONE.size(null));
        p("finally", () -> inFinally(null));
        Thread thread = new Thread(() -> uncaughtIn(null), "worker");
        thread.start();
        try { thread.join(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
    }

    static void runtimeMethods() {
        p("String codePointAt", () -> { try { r1(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String toUpperCase", () -> { try { r2(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String replace", () -> { try { r3(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String lastIndexOf", () -> { try { r4(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String isBlank", () -> { try { r5(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String equalsIgnoreCase", () -> { try { r6(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String compareToIgnoreCase", () -> { try { r7(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String endsWith", () -> { try { r8(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String indexOf", () -> { try { r9(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String charAt", () -> { try { r10(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String chars", () -> { try { r11(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String toCharArray", () -> { try { r12(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String hashCode", () -> { try { r13(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String formatted", () -> { try { r14(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String strip", () -> { try { r15(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String getBytes", () -> { try { r16(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String matches", () -> { try { r17(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String split", () -> { try { r18(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String repeat", () -> { try { r19(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String contains", () -> { try { r20(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("String compareTo", () -> { try { r21(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> isInterface", () -> { try { r22(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> isAssignableFrom", () -> { try { r23(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> getModifiers", () -> { try { r24(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> isInstance", () -> { try { r25(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> getComponentType", () -> { try { r26(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> getSuperclass", () -> { try { r27(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> getEnumConstants", () -> { try { r28(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> desiredAssertionStatus", () -> { try { r29(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> isArray", () -> { try { r30(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> hashCode", () -> { try { r32(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> toString", () -> { try { r33(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Class<?> cast", () -> { try { r34(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable initCause", () -> { try { r36(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable addSuppressed", () -> { try { r37(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable getSuppressed", () -> { try { r38(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable getLocalizedMessage", () -> { try { r39(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable fillInStackTrace", () -> { try { r40(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable getStackTrace", () -> { try { r41(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable setStackTrace", () -> { try { r42(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable toString", () -> { try { r43(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable hashCode", () -> { try { r44(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable equals", () -> { try { r45(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Throwable getClass", () -> { try { r46(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("int[] clone", () -> { try { r47(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("int[] hashCode", () -> { try { r48(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("int[] equals", () -> { try { r49(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("int[] getClass", () -> { try { r50(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("int[] toString", () -> { try { r51(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Object wait", () -> { try { r52(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Object notifyAll", () -> { try { r53(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Object toString", () -> { try { r54(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
        p("Object hashCode", () -> { try { r55(null); } catch (NullPointerException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } });
    }

    static void extra() {
        p("sLength", () -> sLength(null));
        p("sIsEmpty", () -> sIsEmpty(null));
        p("sCharAt", () -> sCharAt(null));
        p("sHash", () -> sHash(null));
        p("sEquals", () -> sEquals(null));
        p("sCompare", () -> sCompare(null));
        p("sConcat", () -> sConcat(null));
        p("sSubstring", () -> sSubstring(null));
        p("sSubstring2", () -> sSubstring2(null));
        p("sStarts", () -> sStarts(null));
        p("sIndex", () -> sIndex(null));
        p("sTrim", () -> sTrim(null));
        p("sLower", () -> sLower(null));
        p("sIntern", () -> sIntern(null));
        p("sToString", () -> sToString(null));
        p("cName", () -> cName(null));
        p("cSimple", () -> cSimple(null));
        p("eMessage", () -> eMessage(null));
        p("eTrace", () -> eTrace(null));
        p("eThrowable", () -> eThrowable(null));
        p("boxed", () -> boxed(null));
        int sum = area(new Square()) + area(new Circle()) + only(new OnlyOne()) + base(new One()) + base(new Two());
        System.out.println(sum);
        p("area", () -> area(null));
        p("only", () -> only(null));
        p("base", () -> base(null));
        p("readIn", () -> readIn(null));
        p("outer", () -> outer(new Box()));
        p("outerNull", () -> outer(null));
        p("virtualInlined", () -> virtualInlined(new Box()));
        p("twiceFirst", () -> twice(null));
        p("twiceSecond", () -> twice(new Box()));
        p("storeThenLoad", () -> storeThenLoad(null));
        p("loopRead", () -> loopRead(new Box[] {new Box(), null}));
        p("loopData", () -> loopData(new Box(), 3));
        p("named", () -> { throw new Named(); });
        try { sLength(null); } catch (NullPointerException e) {
            System.out.println(e);
            System.out.println(e.getLocalizedMessage());
            System.out.println(e.getMessage() == e.getMessage());
            e.fillInStackTrace();
            System.out.println(e.getMessage());
            e.setStackTrace(new StackTraceElement[0]);
            System.out.println(e.getMessage());
            System.out.println(new RuntimeException(e).getMessage());
        }
        sLength(null);
    }
    static class Cmp implements Comparable<Cmp> { int v; public int compareTo(Cmp o) { return o.v; } }
}

class NullMessagesV {
    static class N { N next; int i; int[] ia; N[] arr; char c; byte b; short s; long l; boolean z;
        N m(int x) { return this; } static int si; static N sn; static int k(int a, long b) { return 0; } private N priv() { return null; } }
    static void i1(N[] a, int[] i) { a[i[i[0]]].i = 1; }
    static void i2(N[] a, N n) { a[n.next.next.next.next.next.next.i].i = 1; }
    static void i3(N[] a, N n) { a[n.next.i].i = 1; }
    static void i4(N n) { n.next.next.next.next.arr[0].i = 1; }
    static void i5(N n) { n.next.next.next.arr[n.next.next.next.i].i = 1; }
    static void i6(N[] a) { a[N.k(1, 2)].i = 1; }
    static void i7(N[] a, byte[] b, char[] c, short[] s, boolean[] z) { a[b[0]].i = 1; }
    static void i8(N[] a, char[] c) { a[c[0]].i = 1; }
    static void i9(N[] a, short[] c) { a[c[0]].i = 1; }
    static void i10(N[] a, N n) { a[n.c].i = 1; }
    static void i11(N[] a) { a[N.si].i = 1; }
    static void i12(N[] a, int[] x) { a[x.length].i = 1; }
    static void i13(N[] a, long l) { a[(int) l].i = 1; }
    static void i14(N[] a, int l) { a[l + 1].i = 1; }
    static void i15(N[] a, Integer l) { a[l].i = 1; }
    static void i16(N n) { n.next.next.next.next.next.next.i = 1; }
    static void i17(N n) { n.m(1).m(2).next.i = 1; }
    static void i18(N n) { n.priv().i = 1; }
    static void i19(N[][][][][][][] a) { a[0][0][0][0][0][0][0].i = 1; }
    static void i20(N[] a) { int k = 2; a[k].next.i = 1; }
    static void deepcall(N n) { n.next.next.next.next.next.next.m(1); }
    static void deepret(N n) { N.sn.m(1).next.next.next.next.next.next.i = 2; }
    static N[] sa = new N[6];
    static void i21() { sa[0].next.i = 1; }
    static void pk1(NullMessagesDeep d) { d.str(null,null,null,null,'a',1,1,1,(short)1,(byte)1,true,null).clone(); }
    static void pk2() { NullMessagesDeep.s.f.v = 1; }
    static void pk3(NullMessagesDeep d) { d.str(null,null,null,null,'a',1,1,1,(short)1,(byte)1,true,null); }
    static void obj(java.lang.Object[] a) { java.lang.String.valueOf(a[0].toString()); }
    static void arrParam(String[][] a) { a.clone(); }
    static void intArrParam(int[][] a) { a[0].clone(); }
    static void th() { RuntimeException[] r = new RuntimeException[1]; throw r[0]; }
    static RuntimeException nr() { return null; }
    static void th2() { throw nr(); }
    static void mon() { synchronized (nr()) {} }
    static void ldcIdx(N[] a) { a[70000].i = 1; }
    static void mergeIdx(N[] a, boolean f) { a[f ? 1 : 2].i = 1; }
    static void mergeArr(N[] a, N[] b, boolean f) { (f ? a : b)[1].i = 1; }
    static void sw(int k) { N n = null; switch (k) { case 0 -> n = null; default -> {} } n.i = 1; }
    static void tryf(N n) { try { n.i = 1; } finally { n.next = null; } }
    static void handler(N n) { try { throw new Exception(); } catch (Exception e) { n.i = 1; } }
    static void run() {
        NullMessages.p("i1", () -> i1(new N[2], null)); NullMessages.p("i1b", () -> i1(new N[2], new int[1]));
        NullMessages.p("i2", () -> { N h = new N(); N c = h; for (int i=0;i<6;i++) { c.next = new N(); c = c.next; } i2(new N[1], h); });
        NullMessages.p("i3", () -> { N h = new N(); h.next = new N(); i3(new N[1], h); });
        NullMessages.p("i4", () -> { N h = new N(); N c = h; for (int i=0;i<4;i++) { c.next = new N(); c = c.next; } c.arr = new N[1]; i4(h); });
        NullMessages.p("i5", () -> { N h = new N(); N c = h; for (int i=0;i<3;i++) { c.next = new N(); c = c.next; } c.arr = new N[1]; i5(h); });
        NullMessages.p("i6", () -> i6(new N[1])); NullMessages.p("i7", () -> i7(new N[1], new byte[1], null,null,null)); NullMessages.p("i8", () -> i8(new N[1], new char[1])); NullMessages.p("i9", () -> i9(new N[1], new short[1]));
        NullMessages.p("i10", () -> i10(new N[1], new N())); NullMessages.p("i11", () -> i11(new N[1])); NullMessages.p("i12", () -> i12(new N[2], new int[0])); NullMessages.p("i13", () -> i13(new N[1], 0)); NullMessages.p("i14", () -> i14(new N[2], 0)); NullMessages.p("i15", () -> i15(new N[1], 0));
        NullMessages.p("i16", () -> { N h = new N(); N c = h; for (int i=0;i<6;i++) { c.next = new N(); c = c.next; } i16(h); c.i = 0; });
        NullMessages.p("i17", () -> i17(new N())); NullMessages.p("i18", () -> i18(new N())); 
        NullMessages.p("i19", () -> i19(new N[1][1][1][1][1][1][1]));
        NullMessages.p("i19b", () -> i19(new N[1][1][1][1][1][1][]));
        NullMessages.p("i20", () -> i20(new N[3]));
        NullMessages.p("deepcall", () -> { N h = new N(); N c = h; for (int i=0;i<5;i++) { c.next = new N(); c = c.next; } deepcall(h); });
        NullMessages.p("deepret", () -> { N.sn = new N(); N c = N.sn; for (int i=0;i<5;i++) { c.next = new N(); c = c.next; } deepret(null); });
        NullMessages.p("i21", () -> i21());
        NullMessages.p("pk1", () -> pk1(new NullMessagesDeep())); NullMessages.p("pk2", () -> pk2()); NullMessages.p("pk3", () -> pk3(null));
        NullMessages.p("obj", () -> obj(new Object[1])); NullMessages.p("arrParam", () -> arrParam(null)); NullMessages.p("intArrParam", () -> intArrParam(new int[1][]));
        NullMessages.p("th", () -> th()); NullMessages.p("th2", () -> th2()); NullMessages.p("mon", () -> mon()); NullMessages.p("ldcIdx", () -> ldcIdx(new N[70001]));
        NullMessages.p("mergeIdx", () -> mergeIdx(new N[3], true)); NullMessages.p("mergeArr", () -> mergeArr(new N[3], null, true));
        NullMessages.p("sw", () -> sw(0)); NullMessages.p("tryf", () -> tryf(null)); NullMessages.p("handler", () -> handler(null));
    }
}

class NullMessagesT {
    static class Sub extends NullPointerException { private static final long serialVersionUID = 1; Sub(){} }
    static class N { N next; int f; N[] arr; N get(int a, Object o, String[] s){return null;} static N make(){return new N();} }
    static N[] arr(){ return new N[3]; }
    static int[] ints = new int[3];
    static int sidx;
    static void p(String l, Throwable e) { System.out.println(l + " | " + e.getMessage() + " | " + e); }
    static NullPointerException get() { try { N n = null; n.f = 1; } catch (NullPointerException e) { return e; } return null; }
    static void deeper(NullPointerException e) { e.fillInStackTrace(); }
    static void reassigned(N a) { a = a.next; a.f = 1; }
    static void reassignedLater(N a, int k) { if (k > 0) a.f = 1; a = null; a.f = 2; }
    static void reassignedAfter(N a) { if (a == null) a.f = 1; a = new N(); }
    static void reassignedLong(long x, N a) { x = 1; a.f = 1; }
    // A parameter counts as written where its value is used, not where it is loaded.
    static void writtenBeforeUse(N a) { a.get(0, a = new N(), null); }
    static void writtenAfterUse(N a) { a.next.get(0, a = null, null); }
    // An increment leaves a parameter its number.
    static void writtenByIncrement(N[] a, int c) { c++; a[c].f = 1; }
    static void writtenByLargeIncrement(N[] a, int c) { c += 500; a[c].f = 1; }
    static void writtenByStore(N[] a, int c) { c = 2; a[c].f = 1; }
    static void writtenByItself(N a) { int x = (a = a).next.f; }
    static void writtenElement(N a) { int x = a.arr[(a = null) == null ? 0 : 1].f; }
    static void inst(N a) {}
    void inst2(N a, double d, N b) { b.f = 1; }
    static void scopes() { { int x = 1; } { N y = null; y.f = 1; } }
    static void sameBoth(boolean b, N a) { (b ? a : a).f = 1; }
    static void sameDiffField(boolean b, N a) { (b ? a.next : a.next).f = 1; }
    static void sameStack(boolean b, N a) { int k = a.arr[b ? 0 : 1].f; }
    static void sameRecv(boolean b) { N n = new N(); (b ? n : n).next.next.f = 1; }
    static void underMerge(boolean b, N a) { a.next.f = b ? 1 : 2; }
    static void deep(N n) { n.next.next.next.next.next.next.next.f = 1; }
    static void deep6(N n) { n.next.next.next.next.next.f = 1; }
    static void deepArr(N n) { n.arr[0].arr[0].arr[0].arr[0].f = 1; }
    static void deepIdx(N[] a, int[] i) { a[i[i[i[i[i[i[i[0]]]]]]]].f = 1; }
    static void retField() { N.make().next.f = 1; }
    static void retElem() { arr()[1].f = 1; }
    static void argsig(N n) { n.get(1, null, null).f = 1; }
    static void idxLenArr(N[] a) { a[a.length].f = 1; }
    static void idxStatic() { N[] a = new N[3]; a[sidx].f = 1; }
    static void idxElem() { N[] a = new N[3]; a[ints[2]].f = 1; }
    static void idxM1(N[] a) { a[-1].f = 1; }
    static void idxByte(N[] a) { a[100].f = 1; }
    static void idxShort(N[] a) { a[1000].f = 1; }
    static void idxLdc(N[] a) { a[5].f = 1; }
    static void idxChar(N[] a, char c) { a[(char)c].f = 1; }
    static void idxI2B(N[] a, int c) { a[(byte)c].f = 1; }
    static void idxShift(N[] a, int c) { a[c >> 1].f = 1; }
    static void idxInc(N[] a, int c) { a[c++].f = 1; }
    static void assignExpr() { N n; (n = null).f = 1; }
    static void dupStore() { N a, b; a = b = null; a.f = 1; }
    static void chainStore(N x) { N a = x.next = null; a.f = 1; }
    static void inc(N[] a) { a[0].f++; }
    static void arrCompound(int[] a) { a[0] += 1; }
    static void arrayClone(N[][] a) { a[0].clone(); }
    static void multi() { int[][][] a = new int[2][2][]; a[1][0][0] = 1; }
    static void ldcStr(boolean b) { String s = "x"; s = null; s.length(); }
    static void catchVar() { try { throw new RuntimeException(); } catch (RuntimeException e) { N n = null; n.f = 1; } }
    static void newInst() { Object o = new Object(); N n = (N) null; n.f = 1; }
    static void castField(Object o) { int k = ((N) o).next.f; }
    static void str(Object[] o) { ((String[]) o[0])[0].length(); }
    static void twoNull(N a, N b) { a.f = b.f; }
    static void twoNullInv(N a, N b) { a.get(b.f, null, null); }
    static void staticVia(N a) { a.make(); }
    static void staticField(N n) { NullMessagesT t = null; int k = t.sidx; }
    static void dupx(N n) { int k = n.next.f += 1; }
    static void run() {
        NullPointerException e = get(); p("first", e);
        deeper(e); p("after refill", e);
        e = get(); e.setStackTrace(new StackTraceElement[0]); p("after setStackTrace empty", e);
        e = get(); e.getStackTrace(); p("after getStackTrace", e);
        e = get(); e.initCause(new RuntimeException()); p("cause", e);
        p("sub", new Sub()); p("sub anon", new NullPointerException(){});
        p("new", new NullPointerException());
        p("new null", new NullPointerException(null));
        NullPointerException n = new NullPointerException(); n.fillInStackTrace(); p("new refilled", n);
        p("thrownew", thrown());
        NullPointerException r = get(); try { throw r; } catch (NullPointerException x) { p("rethrown", x); }
        NullMessages.p("reassigned", () -> reassigned(new N()));
        NullMessages.p("reassignedLater", () -> reassignedLater(null, 0));
        NullMessages.p("reassignedAfter", () -> reassignedAfter(null));
        NullMessages.p("reassignedLong", () -> reassignedLong(0, null));
        NullMessages.p("writtenBeforeUse", () -> writtenBeforeUse(null));
        NullMessages.p("writtenAfterUse", () -> writtenAfterUse(new N()));
        NullMessages.p("writtenByIncrement", () -> writtenByIncrement(new N[9], 1));
        NullMessages.p("writtenByLargeIncrement", () -> writtenByLargeIncrement(new N[999], 1));
        NullMessages.p("writtenByStore", () -> writtenByStore(new N[9], 1));
        NullMessages.p("writtenByItself", () -> writtenByItself(null));
        NullMessages.p("writtenElement", () -> writtenElement(new N() {{ arr = new N[1]; }}));
        NullMessages.p("inst2", () -> new NullMessagesT().inst2(null, 0, null));
        NullMessages.p("scopes", () -> scopes());
        NullMessages.p("sameBoth", () -> sameBoth(true, null));
        NullMessages.p("sameDiffField", () -> sameDiffField(true, new N()));
        NullMessages.p("sameStack", () -> sameStack(true, new N()));
        NullMessages.p("sameStackArr", () -> { N a = new N(); a.arr = new N[2]; sameStack(true, a); });
        NullMessages.p("sameRecv", () -> sameRecv(true));
        NullMessages.p("underMerge", () -> underMerge(true, new N()));
        for (int d = 1; d <= 7; d++) { N h = new N(); N c = h; for (int i = 1; i < d; i++) { c.next = new N(); c = c.next; } NullMessages.p("deep" + d, () -> deep(h)); }
        NullMessages.p("deepArr", () -> { N a = new N(); N c = a; for (int i=0;i<3;i++) { c.arr = new N[]{new N()}; c = c.arr[0]; } c.arr = new N[1]; deepArr(a); });
        NullMessages.p("deepIdx", () -> deepIdx(new N[1], new int[1]));
        NullMessages.p("retField", () -> retField()); NullMessages.p("retElem", () -> retElem()); NullMessages.p("argsig", () -> argsig(new N()));
        NullMessages.p("idxLenArr", () -> idxLenArr(new N[0])); NullMessages.p("idxStatic", () -> idxStatic()); NullMessages.p("idxElem", () -> idxElem());
        NullMessages.p("idxM1", () -> idxM1(null)); NullMessages.p("idxByte", () -> idxByte(new N[200])); NullMessages.p("idxShort", () -> idxShort(new N[2000])); NullMessages.p("idxLdc", () -> idxLdc(new N[9]));
        NullMessages.p("idxChar", () -> idxChar(new N[9], 'a'>0?(char)1:'b')); NullMessages.p("idxI2B", () -> idxI2B(new N[9], 1)); NullMessages.p("idxShift", () -> idxShift(new N[9], 2)); NullMessages.p("idxInc", () -> idxInc(new N[9], 2));
        NullMessages.p("assignExpr", () -> assignExpr()); NullMessages.p("dupStore", () -> dupStore()); NullMessages.p("chainStore", () -> chainStore(new N()));
        NullMessages.p("inc", () -> inc(new N[1])); NullMessages.p("arrCompound", () -> arrCompound(null)); NullMessages.p("arrayClone", () -> arrayClone(new N[1][])); NullMessages.p("multi", () -> multi());
        NullMessages.p("ldcStr", () -> ldcStr(true)); NullMessages.p("catchVar", () -> catchVar()); NullMessages.p("newInst", () -> newInst()); NullMessages.p("castField", () -> castField(null)); NullMessages.p("str", () -> str(new Object[1]));
        NullMessages.p("twoNull", () -> twoNull(null, null)); NullMessages.p("twoNullInv", () -> twoNullInv(null, null)); NullMessages.p("staticVia", () -> staticVia(null)); NullMessages.p("staticField", () -> staticField(null)); NullMessages.p("dupx", () -> dupx(new N()));
    }
    static NullPointerException thrown() { try { throw new NullPointerException(); } catch (NullPointerException e) { return e; } }
}

class NullMessagesW {
    static class N { int f; N next; }
    static void loopw(N a) { while (true) { int k = a.f; a = a.next; } }
    static void loopw2(N a, int n) { for (int i = 0; i < n; i++) { if (i == 1) { int k = a.f; } a = null; } }
    static void h1(N a) { try { a = null; boom(); } catch (RuntimeException e) { a.f = 1; } }
    static void h2(N a) { try { boom(); a = new N(); } catch (RuntimeException e) { a.f = 1; } }
    static void h3(N a) { try { boom(); } catch (RuntimeException e) { a.f = 1; } a = null; }
    static void br(N a, boolean b) { if (b) { a = null; return; } a.f = 1; }
    static void br2(N a, boolean b) { if (b) { a = new N(); } a.f = 1; }
    static void boom() { throw new RuntimeException(); }
    static void sync(N a) { synchronized (a) { a = null; synchronized (a) {} } }
    static void idxdeep(N[] a, N n) { a[n.next.next.next.next.f].f = 1; }
    static void nestedIdx(int[][] x, N[] a) { a[x[x[0][0]][x[0][0]]].f = 1; }
    static void longidx(N[] a, int[] b) { a[b[b.length]].f = 1; }
    static void run() {
        NullMessages.p("loopw", () -> loopw(new N())); NullMessages.p("loopw2", () -> loopw2(new N(), 2)); NullMessages.p("h1", () -> h1(null)); NullMessages.p("h2", () -> h2(null)); NullMessages.p("h3", () -> h3(null)); NullMessages.p("br", () -> br(null, false)); NullMessages.p("br2", () -> br2(null, false)); NullMessages.p("sync", () -> sync(new N()));
        NullMessages.p("idxdeep", () -> { N n = new N(); N c = n; for (int i=0;i<4;i++) { c.next = new N(); c = c.next; } idxdeep(new N[1], n); });
        NullMessages.p("nestedIdx", () -> nestedIdx(new int[1][1], new N[1]));
    }
}

class NullMessagesDeep {
    static NullMessagesDeep s;
    NullMessagesDeep f;
    int v;
    String[][] d(int a) { return null; }
    String[][] str(java.util.Map.Entry<?, ?> e, int[][] a, Object o, String z, char c, long l, double d, float g, short h, byte b, boolean q, Integer i) { return null; }
}

// Ends with an uncaught exception.
