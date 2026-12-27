import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import java.util.function.Function;

/**
 * What a handle of {@code MethodHandles.arrayElementVarHandle} refuses and in what order, how it
 * converts a site's types and what it answers about itself. Each case runs on handles in
 * {@code static final} fields and again on handles that only the run knows.
 */
public class ArrayHandleRefusals {
    private static final VarHandle I = MethodHandles.arrayElementVarHandle(int[].class);
    private static final VarHandle S = MethodHandles.arrayElementVarHandle(String[].class);
    private static final VarHandle O = MethodHandles.arrayElementVarHandle(Object[].class);
    private static final VarHandle R = MethodHandles.arrayElementVarHandle(Runnable[].class);
    private static final VarHandle AA = MethodHandles.arrayElementVarHandle(int[][].class);
    private static final VarHandle B = MethodHandles.arrayElementVarHandle(Integer[].class);
    private static final VarHandle N = MethodHandles.arrayElementVarHandle(Number[].class);
    private static final VarHandle C = MethodHandles.arrayElementVarHandle(CharSequence[].class);
    private static final VarHandle D = MethodHandles.arrayElementVarHandle(double[].class);
    private static final VarHandle Z = MethodHandles.arrayElementVarHandle(boolean[].class);
    private static final VarHandle BY = MethodHandles.arrayElementVarHandle(byte[].class);
    private static final VarHandle CH = MethodHandles.arrayElementVarHandle(char[].class);
    private static final VarHandle SH = MethodHandles.arrayElementVarHandle(short[].class);
    private static final VarHandle F = MethodHandles.arrayElementVarHandle(float[].class);
    private static final VarHandle J = MethodHandles.arrayElementVarHandle(long[].class);
    private static final VarHandle M = MethodHandles.arrayElementVarHandle(Comparable[].class);
    private static final VarHandle SS = MethodHandles.arrayElementVarHandle(String[][].class);
    private static final VarHandle OO = MethodHandles.arrayElementVarHandle(Object[][].class);
    private static final VarHandle X = MethodHandles.arrayElementVarHandle(Character[].class);

    interface Action {
        Object run() throws Throwable;
    }

    /**
     * For a call that is wrong in two ways, and for a wrong array where a primitive one is wanted:
     * a JVM's wording and choice depend on the signatures it has linked before.
     */
    private static void thrown(String what, Action action) {
        try {
            System.out.println(what + " = " + action.run());
        } catch (Throwable e) {
            System.out.println(what + " ! " + e.getClass().getName());
        }
    }

    /** The message of a {@code NullPointerException} is each implementation's own. */
    private static void report(String what, Action action) {
        try {
            System.out.println(what + " = " + action.run());
        } catch (NullPointerException e) {
            System.out.println(what + " ! " + e.getClass().getName());
        } catch (Throwable e) {
            System.out.println(what + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    private static void constant0() {
        report("constant I get null", () -> (int) I.get((int[]) null, 0));
        report("constant I set null", () -> {
            I.set((int[]) null, 0, 1);
            return "done";
        });
        report("constant I cas null", () -> I.compareAndSet((int[]) null, 0, 1, 1));
        report("constant I gas null", () -> (int) I.getAndSet((int[]) null, 0, 1));
        report("constant I get -1", () -> (int) I.get(new int[1], -1));
        report("constant I set -1", () -> {
            I.set(new int[1], -1, 1);
            return "done";
        });
        report("constant I cas -1", () -> I.compareAndSet(new int[1], -1, 1, 1));
        report("constant I get 1", () -> (int) I.get(new int[1], 1));
        report("constant I set 1", () -> {
            I.set(new int[1], 1, 1);
            return "done";
        });
        report("constant I cas 1", () -> I.compareAndSet(new int[1], 1, 1, 1));
        report("constant I get Integer.MIN_VALUE", () -> (int) I.get(new int[1], Integer.MIN_VALUE));
        report("constant I set Integer.MIN_VALUE", () -> {
            I.set(new int[1], Integer.MIN_VALUE, 1);
            return "done";
        });
        report("constant I cas Integer.MIN_VALUE", () -> I.compareAndSet(new int[1], Integer.MIN_VALUE, 1, 1));
        report("constant I get Integer.MAX_VALUE", () -> (int) I.get(new int[1], Integer.MAX_VALUE));
        report("constant I set Integer.MAX_VALUE", () -> {
            I.set(new int[1], Integer.MAX_VALUE, 1);
            return "done";
        });
        report("constant I cas Integer.MAX_VALUE", () -> I.compareAndSet(new int[1], Integer.MAX_VALUE, 1, 1));
        report("constant S get null", () -> (String) S.get((String[]) null, 0));
        report("constant S set null", () -> {
            S.set((String[]) null, 0, "a");
            return "done";
        });
        report("constant S cas null", () -> S.compareAndSet((String[]) null, 0, "a", "a"));
        report("constant S gas null", () -> (String) S.getAndSet((String[]) null, 0, "a"));
        report("constant S get -1", () -> (String) S.get(new String[1], -1));
        report("constant S set -1", () -> {
            S.set(new String[1], -1, "a");
            return "done";
        });
        report("constant S cas -1", () -> S.compareAndSet(new String[1], -1, "a", "a"));
        report("constant S get 1", () -> (String) S.get(new String[1], 1));
        report("constant S set 1", () -> {
            S.set(new String[1], 1, "a");
            return "done";
        });
        report("constant S cas 1", () -> S.compareAndSet(new String[1], 1, "a", "a"));
        report("constant S get Integer.MIN_VALUE", () -> (String) S.get(new String[1], Integer.MIN_VALUE));
        report("constant S set Integer.MIN_VALUE", () -> {
            S.set(new String[1], Integer.MIN_VALUE, "a");
            return "done";
        });
        report("constant S cas Integer.MIN_VALUE", () -> S.compareAndSet(new String[1], Integer.MIN_VALUE, "a", "a"));
        report("constant S get Integer.MAX_VALUE", () -> (String) S.get(new String[1], Integer.MAX_VALUE));
        report("constant S set Integer.MAX_VALUE", () -> {
            S.set(new String[1], Integer.MAX_VALUE, "a");
            return "done";
        });
        report("constant S cas Integer.MAX_VALUE", () -> S.compareAndSet(new String[1], Integer.MAX_VALUE, "a", "a"));
        report("constant O get null", () -> (Object) O.get((Object[]) null, 0));
        report("constant O set null", () -> {
            O.set((Object[]) null, 0, "a");
            return "done";
        });
        report("constant O cas null", () -> O.compareAndSet((Object[]) null, 0, "a", "a"));
        report("constant O gas null", () -> (Object) O.getAndSet((Object[]) null, 0, "a"));
        report("constant O get -1", () -> (Object) O.get(new Object[1], -1));
        report("constant O set -1", () -> {
            O.set(new Object[1], -1, "a");
            return "done";
        });
        report("constant O cas -1", () -> O.compareAndSet(new Object[1], -1, "a", "a"));
        report("constant O get 1", () -> (Object) O.get(new Object[1], 1));
        report("constant O set 1", () -> {
            O.set(new Object[1], 1, "a");
            return "done";
        });
        report("constant O cas 1", () -> O.compareAndSet(new Object[1], 1, "a", "a"));
        report("constant O get Integer.MIN_VALUE", () -> (Object) O.get(new Object[1], Integer.MIN_VALUE));
        report("constant O set Integer.MIN_VALUE", () -> {
            O.set(new Object[1], Integer.MIN_VALUE, "a");
            return "done";
        });
        report("constant O cas Integer.MIN_VALUE", () -> O.compareAndSet(new Object[1], Integer.MIN_VALUE, "a", "a"));
        report("constant O get Integer.MAX_VALUE", () -> (Object) O.get(new Object[1], Integer.MAX_VALUE));
        report("constant O set Integer.MAX_VALUE", () -> {
            O.set(new Object[1], Integer.MAX_VALUE, "a");
            return "done";
        });
        report("constant O cas Integer.MAX_VALUE", () -> O.compareAndSet(new Object[1], Integer.MAX_VALUE, "a", "a"));
        report("constant D get null", () -> (double) D.get((double[]) null, 0));
        report("constant D set null", () -> {
            D.set((double[]) null, 0, 1.0);
            return "done";
        });
        report("constant D cas null", () -> D.compareAndSet((double[]) null, 0, 1.0, 1.0));
        report("constant D gas null", () -> (double) D.getAndSet((double[]) null, 0, 1.0));
        report("constant D get -1", () -> (double) D.get(new double[1], -1));
        report("constant D set -1", () -> {
            D.set(new double[1], -1, 1.0);
            return "done";
        });
        report("constant D cas -1", () -> D.compareAndSet(new double[1], -1, 1.0, 1.0));
        report("constant D get 1", () -> (double) D.get(new double[1], 1));
        report("constant D set 1", () -> {
            D.set(new double[1], 1, 1.0);
            return "done";
        });
        report("constant D cas 1", () -> D.compareAndSet(new double[1], 1, 1.0, 1.0));
        report("constant D get Integer.MIN_VALUE", () -> (double) D.get(new double[1], Integer.MIN_VALUE));
        report("constant D set Integer.MIN_VALUE", () -> {
            D.set(new double[1], Integer.MIN_VALUE, 1.0);
            return "done";
        });
    }

    private static void constant1() {
        report("constant D cas Integer.MIN_VALUE", () -> D.compareAndSet(new double[1], Integer.MIN_VALUE, 1.0, 1.0));
        report("constant D get Integer.MAX_VALUE", () -> (double) D.get(new double[1], Integer.MAX_VALUE));
        report("constant D set Integer.MAX_VALUE", () -> {
            D.set(new double[1], Integer.MAX_VALUE, 1.0);
            return "done";
        });
        report("constant D cas Integer.MAX_VALUE", () -> D.compareAndSet(new double[1], Integer.MAX_VALUE, 1.0, 1.0));
        report("constant Z get null", () -> (boolean) Z.get((boolean[]) null, 0));
        report("constant Z set null", () -> {
            Z.set((boolean[]) null, 0, true);
            return "done";
        });
        report("constant Z cas null", () -> Z.compareAndSet((boolean[]) null, 0, true, true));
        report("constant Z gas null", () -> (boolean) Z.getAndSet((boolean[]) null, 0, true));
        report("constant Z get -1", () -> (boolean) Z.get(new boolean[1], -1));
        report("constant Z set -1", () -> {
            Z.set(new boolean[1], -1, true);
            return "done";
        });
        report("constant Z cas -1", () -> Z.compareAndSet(new boolean[1], -1, true, true));
        report("constant Z get 1", () -> (boolean) Z.get(new boolean[1], 1));
        report("constant Z set 1", () -> {
            Z.set(new boolean[1], 1, true);
            return "done";
        });
        report("constant Z cas 1", () -> Z.compareAndSet(new boolean[1], 1, true, true));
        report("constant Z get Integer.MIN_VALUE", () -> (boolean) Z.get(new boolean[1], Integer.MIN_VALUE));
        report("constant Z set Integer.MIN_VALUE", () -> {
            Z.set(new boolean[1], Integer.MIN_VALUE, true);
            return "done";
        });
        report("constant Z cas Integer.MIN_VALUE", () -> Z.compareAndSet(new boolean[1], Integer.MIN_VALUE, true, true));
        report("constant Z get Integer.MAX_VALUE", () -> (boolean) Z.get(new boolean[1], Integer.MAX_VALUE));
        report("constant Z set Integer.MAX_VALUE", () -> {
            Z.set(new boolean[1], Integer.MAX_VALUE, true);
            return "done";
        });
        report("constant Z cas Integer.MAX_VALUE", () -> Z.compareAndSet(new boolean[1], Integer.MAX_VALUE, true, true));
        report("constant I gaa null", () -> (int) I.getAndAdd((int[]) null, 0, 1));
        report("constant I gaa bad index", () -> (int) I.getAndAdd(new int[1], 1, 1));
        report("constant S gaa null", () -> (String) S.getAndAdd((String[]) null, 0, "a"));
        report("constant Z add", () -> (boolean) Z.getAndAdd(new boolean[1], 0, true));
        report("constant F or", () -> (float) F.getAndBitwiseOr(new float[1], 0, 1f));
        report("constant O add", () -> (Object) O.getAndAdd(new Object[] {1}, 0, 1));
        report("constant B add", () -> (Integer) B.getAndAdd(new Integer[] {1}, 0, 1));
        report("constant S set Integer", () -> {
            S.set(new String[1], 0, (Object) 1);
            return "done";
        });
        report("constant S set Integer null array", () -> {
            S.set((String[]) null, 0, (Object) 1);
            return "done";
        });
        report("constant S set Integer bad index", () -> {
            S.set(new String[1], 7, (Object) 1);
            return "done";
        });
        report("constant S compareAndSet expected", () -> S.compareAndSet(new String[1], 0, (Object) 1, (Object) "b"));
        report("constant S compareAndSet expected null array", () -> S.compareAndSet((String[]) null, 0, (Object) 1, (Object) "b"));
        report("constant S compareAndSet expected bad index", () -> S.compareAndSet(new String[1], 9, (Object) 1, (Object) "b"));
        report("constant S compareAndSet new", () -> S.compareAndSet(new String[1], 0, (Object) "z", (Object) 1));
        report("constant S compareAndSet new null array", () -> S.compareAndSet((String[]) null, 0, (Object) "z", (Object) 1));
        report("constant S compareAndSet new bad index", () -> S.compareAndSet(new String[1], 9, (Object) "z", (Object) 1));
        report("constant S compareAndSet both", () -> S.compareAndSet(new String[1], 0, (Object) 'c', (Object) 1));
        report("constant S compareAndSet both null array", () -> S.compareAndSet((String[]) null, 0, (Object) 'c', (Object) 1));
        report("constant S compareAndSet both bad index", () -> S.compareAndSet(new String[1], 9, (Object) 'c', (Object) 1));
        report("constant S compareAndExchange expected", () -> (Object) S.compareAndExchange(new String[1], 0, (Object) 1, (Object) "b"));
        report("constant S compareAndExchange expected null array", () -> (Object) S.compareAndExchange((String[]) null, 0, (Object) 1, (Object) "b"));
        report("constant S compareAndExchange expected bad index", () -> (Object) S.compareAndExchange(new String[1], 9, (Object) 1, (Object) "b"));
        report("constant S compareAndExchange new", () -> (Object) S.compareAndExchange(new String[1], 0, (Object) "z", (Object) 1));
        report("constant S compareAndExchange new null array", () -> (Object) S.compareAndExchange((String[]) null, 0, (Object) "z", (Object) 1));
        report("constant S compareAndExchange new bad index", () -> (Object) S.compareAndExchange(new String[1], 9, (Object) "z", (Object) 1));
        report("constant S compareAndExchange both", () -> (Object) S.compareAndExchange(new String[1], 0, (Object) 'c', (Object) 1));
        report("constant S compareAndExchange both null array", () -> (Object) S.compareAndExchange((String[]) null, 0, (Object) 'c', (Object) 1));
        report("constant S compareAndExchange both bad index", () -> (Object) S.compareAndExchange(new String[1], 9, (Object) 'c', (Object) 1));
        report("constant S gas Integer", () -> (Object) S.getAndSet(new String[1], 0, (Object) 1));
        report("constant S gas Integer null array", () -> (Object) S.getAndSet((String[]) null, 0, (Object) 1));
        report("constant S gas Integer bad index", () -> (Object) S.getAndSet(new String[1], 9, (Object) 1));
        report("constant R set String", () -> {
            R.set(new Runnable[1], 0, (Object) "s");
            return "done";
        });
        report("constant AA set long[]", () -> {
            AA.set(new int[1][], 0, (Object) new long[0]);
            return "done";
        });
        report("constant SS set String", () -> {
            SS.set(new String[1][], 0, (Object) "s");
            return "done";
        });
        report("constant O store set", () -> {
            { Object[] a = new String[] {"x"}; O.set(a, 0, (Object) 1); }
            return "done";
        });
        report("constant O store compareAndSet hit", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("constant O store compareAndSet miss", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("constant O store compareAndSet bad index", () -> O.compareAndSet(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("constant O store compareAndSet null value", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("constant O store weakCompareAndSet hit", () -> O.weakCompareAndSet(new String[] {"x"}, 0, (Object) "x", (Object) 1));
    }

    private static void constant2() {
        report("constant O store weakCompareAndSet miss", () -> O.weakCompareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("constant O store weakCompareAndSet bad index", () -> O.weakCompareAndSet(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("constant O store weakCompareAndSet null value", () -> O.weakCompareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("constant O store weakCompareAndSetPlain hit", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("constant O store weakCompareAndSetPlain miss", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("constant O store weakCompareAndSetPlain bad index", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("constant O store weakCompareAndSetPlain null value", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("constant O store compareAndExchange hit", () -> (Object) O.compareAndExchange(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("constant O store compareAndExchange miss", () -> (Object) O.compareAndExchange(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("constant O store compareAndExchange bad index", () -> (Object) O.compareAndExchange(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("constant O store compareAndExchange null value", () -> (Object) O.compareAndExchange(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("constant O store compareAndExchangeRelease hit", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("constant O store compareAndExchangeRelease miss", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("constant O store compareAndExchangeRelease bad index", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("constant O store compareAndExchangeRelease null value", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("constant O cas expected Integer", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) 1, (Object) "b"));
        report("constant O gas store", () -> (Object) O.getAndSet(new String[] {"x"}, 0, (Object) 1));
        report("constant O gas store bad index", () -> (Object) O.getAndSet(new String[] {"x"}, 9, (Object) 1));
        report("constant O set null array bad store", () -> {
            O.set((Object[]) null, 9, (Object) 1);
            return "done";
        });
        report("constant OO nested store", () -> {
            OO.set(new String[1][], 0, new Integer[0]);
            return "done";
        });
        report("constant OO nested cas", () -> OO.compareAndSet(new String[1][], 0, (Object[]) null, new Integer[0]));
        report("constant R store", () -> {
            R.set(new Runnable[1], 0, (Runnable) null);
            return "done";
        });
        report("constant I of int[]", () -> (Object) I.get((Object) new int[1], 0));
        thrown("constant I of long[]", () -> (Object) I.get((Object) new long[1], 0));
        thrown("constant I of Object[]", () -> (Object) I.get((Object) new Object[1], 0));
        thrown("constant I of String[]", () -> (Object) I.get((Object) new String[] {null}, 0));
        thrown("constant I of string", () -> (Object) I.get((Object) "s", 0));
        report("constant I of null", () -> (Object) I.get((Object) null, 0));
        report("constant S of int[]", () -> (Object) S.get((Object) new int[1], 0));
        report("constant S of long[]", () -> (Object) S.get((Object) new long[1], 0));
        report("constant S of Object[]", () -> (Object) S.get((Object) new Object[1], 0));
        report("constant S of String[]", () -> (Object) S.get((Object) new String[] {null}, 0));
        report("constant S of string", () -> (Object) S.get((Object) "s", 0));
        report("constant S of null", () -> (Object) S.get((Object) null, 0));
        report("constant O of int[]", () -> (Object) O.get((Object) new int[1], 0));
        report("constant O of long[]", () -> (Object) O.get((Object) new long[1], 0));
        report("constant O of Object[]", () -> (Object) O.get((Object) new Object[1], 0));
        report("constant O of String[]", () -> (Object) O.get((Object) new String[] {null}, 0));
        report("constant O of string", () -> (Object) O.get((Object) "s", 0));
        report("constant O of null", () -> (Object) O.get((Object) null, 0));
        report("constant AA of int[]", () -> (Object) AA.get((Object) new int[1], 0));
        report("constant AA of long[]", () -> (Object) AA.get((Object) new long[1], 0));
        report("constant AA of Object[]", () -> (Object) AA.get((Object) new Object[1], 0));
        report("constant AA of String[]", () -> (Object) AA.get((Object) new String[] {null}, 0));
        report("constant AA of string", () -> (Object) AA.get((Object) "s", 0));
        report("constant AA of null", () -> (Object) AA.get((Object) null, 0));
        report("constant R of int[]", () -> (Object) R.get((Object) new int[1], 0));
        report("constant R of long[]", () -> (Object) R.get((Object) new long[1], 0));
        report("constant R of Object[]", () -> (Object) R.get((Object) new Object[1], 0));
        report("constant R of String[]", () -> (Object) R.get((Object) new String[] {null}, 0));
        report("constant R of string", () -> (Object) R.get((Object) "s", 0));
        report("constant R of null", () -> (Object) R.get((Object) null, 0));
        thrown("constant bad array and value", () -> S.compareAndSet((Object) new int[1], 0, (Object) "a", (Object) 1));
        thrown("constant set bad array and value", () -> {
            S.set((Object) new int[1], 0, (Object) 1);
            return "done";
        });
        thrown("constant primitive bad array and value", () -> {
            I.set((Object) "a", 0, (Object) "v");
            return "done";
        });
        thrown("constant bad array and index", () -> (String) S.get((Object) new int[1], (Object) "s"));
        report("constant I index short", () -> (int) I.get(new int[1], (short) 0));
        report("constant I index char", () -> (int) I.get(new int[1], 'a'));
        report("constant I index long", () -> (int) I.get(new int[1], 0L));
        report("constant I index box", () -> (int) I.get(new int[1], Integer.valueOf(0)));
    }

    private static void constant3() {
        report("constant S index box", () -> (String) S.get(new String[1], (Object) 0));
        report("constant S index string", () -> (String) S.get(new String[1], (Object) "s"));
        report("constant S index long box", () -> (String) S.get(new String[1], (Object) 0L));
        report("constant too few", () -> (int) I.get(new int[1]));
        report("constant too many", () -> (int) I.get(new int[1], 0, 0));
        report("constant string too few", () -> (String) S.get(new String[1]));
        report("constant set too few", () -> {
            S.set(new String[1], 0);
            return "done";
        });
        report("constant I set Long", () -> {
            I.set(new int[1], 0, (Object) 1L);
            return "done";
        });
        report("constant I set null", () -> {
            I.set(new int[1], 0, (Object) null);
            return "done";
        });
        report("constant I set long", () -> {
            I.set(new int[1], 0, 1L);
            return "done";
        });
        report("constant I set char", () -> {
            int[] a = new int[1]; I.set(a, 0, 'c'); return a[0];
        });
        report("constant J set int", () -> {
            long[] a = new long[1]; J.set(a, 0, 7); return a[0];
        });
        report("constant D set box", () -> {
            double[] a = new double[1]; D.set(a, 0, (Object) 7); return a[0];
        });
        report("constant I get long", () -> (long) I.get(new int[] {4}, 0));
        report("constant I get Object", () -> (Object) I.get(new int[] {4}, 0));
        report("constant I get short", () -> (short) I.get(new int[] {4}, 0));
        report("constant I cas no result", () -> {
            I.compareAndSet(new int[1], 0, 0, 1); return "ok";
        });
        report("constant I get no result", () -> {
            I.get(new int[1], 9); return "ok";
        });
        report("constant S set no result", () -> {
            Object r = S.getAndSet(new String[] {"q"}, 0, "r"); return r;
        });
        report("constant S get CharSequence", () -> (CharSequence) S.get(new String[] {"q"}, 0));
        report("constant S get int", () -> (int) S.get(new String[1], 0));
        report("constant S set int", () -> {
            S.set(new String[1], 0, 3);
            return "done";
        });
        report("constant S cas int", () -> S.compareAndSet(new String[1], 0, 1, 2));
        report("constant O get int", () -> (int) O.get(new Object[] {5}, 0));
        report("constant O get int of Short", () -> (int) O.get(new Object[] {(short) 5}, 0));
        report("constant O get int of String", () -> (int) O.get(new Object[] {"s"}, 0));
        report("constant O get int of null", () -> (int) O.get(new Object[1], 0));
        report("constant O get long of Character", () -> (long) O.get(new Object[] {'c'}, 0));
        report("constant O get String of Integer", () -> (String) O.get(new Object[] {1}, 0));
        report("constant O get String[] of Integer", () -> (String[]) O.get(new Object[] {1}, 0));
        report("constant O set int", () -> {
            Object[] o = new Object[1]; O.set(o, 0, 5); return o[0].getClass();
        });
        report("constant O cas int", () -> O.compareAndSet(new Object[1], 0, null, 5));
        report("constant B get int", () -> (int) B.get(new Integer[] {3}, 0));
        report("constant B get long", () -> (long) B.get(new Integer[] {3}, 0));
        report("constant B get short", () -> (short) B.get(new Integer[] {3}, 0));
        report("constant B get boolean", () -> (boolean) B.get(new Integer[] {3}, 0));
        report("constant B set short", () -> {
            B.set(new Integer[1], 0, (short) 3);
            return "done";
        });
        report("constant B set int", () -> {
            B.set(new Integer[1], 0, 3);
            return "done";
        });
        report("constant N set short", () -> {
            Number[] n = new Number[1]; N.set(n, 0, (short) 3); return n[0].getClass();
        });
        report("constant N set char", () -> {
            N.set(new Number[1], 0, 'c');
            return "done";
        });
        report("constant N get int", () -> (int) N.get(new Number[] {3}, 0));
        report("constant N get int of Long", () -> (int) N.get(new Number[] {3L}, 0));
        report("constant N get char", () -> (char) N.get(new Number[] {3}, 0));
        report("constant M set int", () -> {
            M.set(new Comparable[1], 0, 3);
            return "done";
        });
        report("constant C set char", () -> {
            C.set(new CharSequence[1], 0, 'c');
            return "done";
        });
        report("constant C get int", () -> (int) C.get(new CharSequence[1], 0));
        report("constant X get int", () -> (int) X.get(new Character[] {'c'}, 0));
        report("constant X get short", () -> (short) X.get(new Character[] {'c'}, 0));
        report("constant F cas -0", () -> F.compareAndSet(new float[1], 0, -0.0f, 1f));
        report("constant F cas nan", () -> F.compareAndSet(new float[] {Float.NaN}, 0, Float.NaN, 2f));
        report("constant D cax other nan", () -> (double) D.compareAndExchange(new double[] {Double.NaN}, 0, Double.longBitsToDouble(0x7ff8000000000001L), 2.0));
        report("constant BY add wraps", () -> {
            byte[] a = {127}; byte old = (byte) BY.getAndAdd(a, 0, (byte) 1); return old + " " + a[0];
        });
        report("constant CH add wraps", () -> {
            char[] a = {0}; CH.getAndAdd(a, 0, (char) 65535); return (int) a[0];
        });
        report("constant SH add wraps", () -> {
            short[] a = {Short.MAX_VALUE}; SH.getAndAdd(a, 0, (short) 1); return a[0];
        });
        report("constant exact get", () -> (int) I.withInvokeExactBehavior().get(new int[1], 0));
        report("constant exact get long", () -> (long) I.withInvokeExactBehavior().get(new int[1], 0));
        report("constant exact set short", () -> {
            I.withInvokeExactBehavior().set(new int[1], 0, (short) 1);
            return "done";
        });
        report("constant exact S", () -> (String) S.withInvokeExactBehavior().get(new String[1], 0));
        report("constant exact S Object", () -> (Object) S.withInvokeExactBehavior().get(new String[1], 0));
        report("constant exact S null", () -> (String) S.withInvokeExactBehavior().get((String[]) null, 0));
    }

    private static void constant4() {
        report("constant exact O of String[]", () -> (Object) O.withInvokeExactBehavior().get(new String[1], 0));
        report("constant exact S gaa", () -> (String) S.withInvokeExactBehavior().getAndAdd(new String[1], 0, "a"));
        report("constant exact inexact", () -> (long) I.withInvokeExactBehavior().withInvokeBehavior().get(new int[] {2}, 0));
    }

    private static void computed0(VarHandle I, VarHandle S, VarHandle O, VarHandle R, VarHandle AA, VarHandle B, VarHandle N, VarHandle C, VarHandle D, VarHandle Z, VarHandle BY, VarHandle CH, VarHandle SH, VarHandle F, VarHandle J, VarHandle M, VarHandle SS, VarHandle OO, VarHandle X) {
        report("computed I get null", () -> (int) I.get((int[]) null, 0));
        report("computed I set null", () -> {
            I.set((int[]) null, 0, 1);
            return "done";
        });
        report("computed I cas null", () -> I.compareAndSet((int[]) null, 0, 1, 1));
        report("computed I gas null", () -> (int) I.getAndSet((int[]) null, 0, 1));
        report("computed I get -1", () -> (int) I.get(new int[1], -1));
        report("computed I set -1", () -> {
            I.set(new int[1], -1, 1);
            return "done";
        });
        report("computed I cas -1", () -> I.compareAndSet(new int[1], -1, 1, 1));
        report("computed I get 1", () -> (int) I.get(new int[1], 1));
        report("computed I set 1", () -> {
            I.set(new int[1], 1, 1);
            return "done";
        });
        report("computed I cas 1", () -> I.compareAndSet(new int[1], 1, 1, 1));
        report("computed I get Integer.MIN_VALUE", () -> (int) I.get(new int[1], Integer.MIN_VALUE));
        report("computed I set Integer.MIN_VALUE", () -> {
            I.set(new int[1], Integer.MIN_VALUE, 1);
            return "done";
        });
        report("computed I cas Integer.MIN_VALUE", () -> I.compareAndSet(new int[1], Integer.MIN_VALUE, 1, 1));
        report("computed I get Integer.MAX_VALUE", () -> (int) I.get(new int[1], Integer.MAX_VALUE));
        report("computed I set Integer.MAX_VALUE", () -> {
            I.set(new int[1], Integer.MAX_VALUE, 1);
            return "done";
        });
        report("computed I cas Integer.MAX_VALUE", () -> I.compareAndSet(new int[1], Integer.MAX_VALUE, 1, 1));
        report("computed S get null", () -> (String) S.get((String[]) null, 0));
        report("computed S set null", () -> {
            S.set((String[]) null, 0, "a");
            return "done";
        });
        report("computed S cas null", () -> S.compareAndSet((String[]) null, 0, "a", "a"));
        report("computed S gas null", () -> (String) S.getAndSet((String[]) null, 0, "a"));
        report("computed S get -1", () -> (String) S.get(new String[1], -1));
        report("computed S set -1", () -> {
            S.set(new String[1], -1, "a");
            return "done";
        });
        report("computed S cas -1", () -> S.compareAndSet(new String[1], -1, "a", "a"));
        report("computed S get 1", () -> (String) S.get(new String[1], 1));
        report("computed S set 1", () -> {
            S.set(new String[1], 1, "a");
            return "done";
        });
        report("computed S cas 1", () -> S.compareAndSet(new String[1], 1, "a", "a"));
        report("computed S get Integer.MIN_VALUE", () -> (String) S.get(new String[1], Integer.MIN_VALUE));
        report("computed S set Integer.MIN_VALUE", () -> {
            S.set(new String[1], Integer.MIN_VALUE, "a");
            return "done";
        });
        report("computed S cas Integer.MIN_VALUE", () -> S.compareAndSet(new String[1], Integer.MIN_VALUE, "a", "a"));
        report("computed S get Integer.MAX_VALUE", () -> (String) S.get(new String[1], Integer.MAX_VALUE));
        report("computed S set Integer.MAX_VALUE", () -> {
            S.set(new String[1], Integer.MAX_VALUE, "a");
            return "done";
        });
        report("computed S cas Integer.MAX_VALUE", () -> S.compareAndSet(new String[1], Integer.MAX_VALUE, "a", "a"));
        report("computed O get null", () -> (Object) O.get((Object[]) null, 0));
        report("computed O set null", () -> {
            O.set((Object[]) null, 0, "a");
            return "done";
        });
        report("computed O cas null", () -> O.compareAndSet((Object[]) null, 0, "a", "a"));
        report("computed O gas null", () -> (Object) O.getAndSet((Object[]) null, 0, "a"));
        report("computed O get -1", () -> (Object) O.get(new Object[1], -1));
        report("computed O set -1", () -> {
            O.set(new Object[1], -1, "a");
            return "done";
        });
        report("computed O cas -1", () -> O.compareAndSet(new Object[1], -1, "a", "a"));
        report("computed O get 1", () -> (Object) O.get(new Object[1], 1));
        report("computed O set 1", () -> {
            O.set(new Object[1], 1, "a");
            return "done";
        });
        report("computed O cas 1", () -> O.compareAndSet(new Object[1], 1, "a", "a"));
        report("computed O get Integer.MIN_VALUE", () -> (Object) O.get(new Object[1], Integer.MIN_VALUE));
        report("computed O set Integer.MIN_VALUE", () -> {
            O.set(new Object[1], Integer.MIN_VALUE, "a");
            return "done";
        });
        report("computed O cas Integer.MIN_VALUE", () -> O.compareAndSet(new Object[1], Integer.MIN_VALUE, "a", "a"));
        report("computed O get Integer.MAX_VALUE", () -> (Object) O.get(new Object[1], Integer.MAX_VALUE));
        report("computed O set Integer.MAX_VALUE", () -> {
            O.set(new Object[1], Integer.MAX_VALUE, "a");
            return "done";
        });
        report("computed O cas Integer.MAX_VALUE", () -> O.compareAndSet(new Object[1], Integer.MAX_VALUE, "a", "a"));
        report("computed D get null", () -> (double) D.get((double[]) null, 0));
        report("computed D set null", () -> {
            D.set((double[]) null, 0, 1.0);
            return "done";
        });
        report("computed D cas null", () -> D.compareAndSet((double[]) null, 0, 1.0, 1.0));
        report("computed D gas null", () -> (double) D.getAndSet((double[]) null, 0, 1.0));
        report("computed D get -1", () -> (double) D.get(new double[1], -1));
        report("computed D set -1", () -> {
            D.set(new double[1], -1, 1.0);
            return "done";
        });
        report("computed D cas -1", () -> D.compareAndSet(new double[1], -1, 1.0, 1.0));
        report("computed D get 1", () -> (double) D.get(new double[1], 1));
        report("computed D set 1", () -> {
            D.set(new double[1], 1, 1.0);
            return "done";
        });
        report("computed D cas 1", () -> D.compareAndSet(new double[1], 1, 1.0, 1.0));
        report("computed D get Integer.MIN_VALUE", () -> (double) D.get(new double[1], Integer.MIN_VALUE));
        report("computed D set Integer.MIN_VALUE", () -> {
            D.set(new double[1], Integer.MIN_VALUE, 1.0);
            return "done";
        });
    }

    private static void computed1(VarHandle I, VarHandle S, VarHandle O, VarHandle R, VarHandle AA, VarHandle B, VarHandle N, VarHandle C, VarHandle D, VarHandle Z, VarHandle BY, VarHandle CH, VarHandle SH, VarHandle F, VarHandle J, VarHandle M, VarHandle SS, VarHandle OO, VarHandle X) {
        report("computed D cas Integer.MIN_VALUE", () -> D.compareAndSet(new double[1], Integer.MIN_VALUE, 1.0, 1.0));
        report("computed D get Integer.MAX_VALUE", () -> (double) D.get(new double[1], Integer.MAX_VALUE));
        report("computed D set Integer.MAX_VALUE", () -> {
            D.set(new double[1], Integer.MAX_VALUE, 1.0);
            return "done";
        });
        report("computed D cas Integer.MAX_VALUE", () -> D.compareAndSet(new double[1], Integer.MAX_VALUE, 1.0, 1.0));
        report("computed Z get null", () -> (boolean) Z.get((boolean[]) null, 0));
        report("computed Z set null", () -> {
            Z.set((boolean[]) null, 0, true);
            return "done";
        });
        report("computed Z cas null", () -> Z.compareAndSet((boolean[]) null, 0, true, true));
        report("computed Z gas null", () -> (boolean) Z.getAndSet((boolean[]) null, 0, true));
        report("computed Z get -1", () -> (boolean) Z.get(new boolean[1], -1));
        report("computed Z set -1", () -> {
            Z.set(new boolean[1], -1, true);
            return "done";
        });
        report("computed Z cas -1", () -> Z.compareAndSet(new boolean[1], -1, true, true));
        report("computed Z get 1", () -> (boolean) Z.get(new boolean[1], 1));
        report("computed Z set 1", () -> {
            Z.set(new boolean[1], 1, true);
            return "done";
        });
        report("computed Z cas 1", () -> Z.compareAndSet(new boolean[1], 1, true, true));
        report("computed Z get Integer.MIN_VALUE", () -> (boolean) Z.get(new boolean[1], Integer.MIN_VALUE));
        report("computed Z set Integer.MIN_VALUE", () -> {
            Z.set(new boolean[1], Integer.MIN_VALUE, true);
            return "done";
        });
        report("computed Z cas Integer.MIN_VALUE", () -> Z.compareAndSet(new boolean[1], Integer.MIN_VALUE, true, true));
        report("computed Z get Integer.MAX_VALUE", () -> (boolean) Z.get(new boolean[1], Integer.MAX_VALUE));
        report("computed Z set Integer.MAX_VALUE", () -> {
            Z.set(new boolean[1], Integer.MAX_VALUE, true);
            return "done";
        });
        report("computed Z cas Integer.MAX_VALUE", () -> Z.compareAndSet(new boolean[1], Integer.MAX_VALUE, true, true));
        report("computed I gaa null", () -> (int) I.getAndAdd((int[]) null, 0, 1));
        report("computed I gaa bad index", () -> (int) I.getAndAdd(new int[1], 1, 1));
        report("computed S gaa null", () -> (String) S.getAndAdd((String[]) null, 0, "a"));
        report("computed Z add", () -> (boolean) Z.getAndAdd(new boolean[1], 0, true));
        report("computed F or", () -> (float) F.getAndBitwiseOr(new float[1], 0, 1f));
        report("computed O add", () -> (Object) O.getAndAdd(new Object[] {1}, 0, 1));
        report("computed B add", () -> (Integer) B.getAndAdd(new Integer[] {1}, 0, 1));
        report("computed S set Integer", () -> {
            S.set(new String[1], 0, (Object) 1);
            return "done";
        });
        report("computed S set Integer null array", () -> {
            S.set((String[]) null, 0, (Object) 1);
            return "done";
        });
        report("computed S set Integer bad index", () -> {
            S.set(new String[1], 7, (Object) 1);
            return "done";
        });
        report("computed S compareAndSet expected", () -> S.compareAndSet(new String[1], 0, (Object) 1, (Object) "b"));
        report("computed S compareAndSet expected null array", () -> S.compareAndSet((String[]) null, 0, (Object) 1, (Object) "b"));
        report("computed S compareAndSet expected bad index", () -> S.compareAndSet(new String[1], 9, (Object) 1, (Object) "b"));
        report("computed S compareAndSet new", () -> S.compareAndSet(new String[1], 0, (Object) "z", (Object) 1));
        report("computed S compareAndSet new null array", () -> S.compareAndSet((String[]) null, 0, (Object) "z", (Object) 1));
        report("computed S compareAndSet new bad index", () -> S.compareAndSet(new String[1], 9, (Object) "z", (Object) 1));
        report("computed S compareAndSet both", () -> S.compareAndSet(new String[1], 0, (Object) 'c', (Object) 1));
        report("computed S compareAndSet both null array", () -> S.compareAndSet((String[]) null, 0, (Object) 'c', (Object) 1));
        report("computed S compareAndSet both bad index", () -> S.compareAndSet(new String[1], 9, (Object) 'c', (Object) 1));
        report("computed S compareAndExchange expected", () -> (Object) S.compareAndExchange(new String[1], 0, (Object) 1, (Object) "b"));
        report("computed S compareAndExchange expected null array", () -> (Object) S.compareAndExchange((String[]) null, 0, (Object) 1, (Object) "b"));
        report("computed S compareAndExchange expected bad index", () -> (Object) S.compareAndExchange(new String[1], 9, (Object) 1, (Object) "b"));
        report("computed S compareAndExchange new", () -> (Object) S.compareAndExchange(new String[1], 0, (Object) "z", (Object) 1));
        report("computed S compareAndExchange new null array", () -> (Object) S.compareAndExchange((String[]) null, 0, (Object) "z", (Object) 1));
        report("computed S compareAndExchange new bad index", () -> (Object) S.compareAndExchange(new String[1], 9, (Object) "z", (Object) 1));
        report("computed S compareAndExchange both", () -> (Object) S.compareAndExchange(new String[1], 0, (Object) 'c', (Object) 1));
        report("computed S compareAndExchange both null array", () -> (Object) S.compareAndExchange((String[]) null, 0, (Object) 'c', (Object) 1));
        report("computed S compareAndExchange both bad index", () -> (Object) S.compareAndExchange(new String[1], 9, (Object) 'c', (Object) 1));
        report("computed S gas Integer", () -> (Object) S.getAndSet(new String[1], 0, (Object) 1));
        report("computed S gas Integer null array", () -> (Object) S.getAndSet((String[]) null, 0, (Object) 1));
        report("computed S gas Integer bad index", () -> (Object) S.getAndSet(new String[1], 9, (Object) 1));
        report("computed R set String", () -> {
            R.set(new Runnable[1], 0, (Object) "s");
            return "done";
        });
        report("computed AA set long[]", () -> {
            AA.set(new int[1][], 0, (Object) new long[0]);
            return "done";
        });
        report("computed SS set String", () -> {
            SS.set(new String[1][], 0, (Object) "s");
            return "done";
        });
        report("computed O store set", () -> {
            { Object[] a = new String[] {"x"}; O.set(a, 0, (Object) 1); }
            return "done";
        });
        report("computed O store compareAndSet hit", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("computed O store compareAndSet miss", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("computed O store compareAndSet bad index", () -> O.compareAndSet(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("computed O store compareAndSet null value", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("computed O store weakCompareAndSet hit", () -> O.weakCompareAndSet(new String[] {"x"}, 0, (Object) "x", (Object) 1));
    }

    private static void computed2(VarHandle I, VarHandle S, VarHandle O, VarHandle R, VarHandle AA, VarHandle B, VarHandle N, VarHandle C, VarHandle D, VarHandle Z, VarHandle BY, VarHandle CH, VarHandle SH, VarHandle F, VarHandle J, VarHandle M, VarHandle SS, VarHandle OO, VarHandle X) {
        report("computed O store weakCompareAndSet miss", () -> O.weakCompareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("computed O store weakCompareAndSet bad index", () -> O.weakCompareAndSet(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("computed O store weakCompareAndSet null value", () -> O.weakCompareAndSet(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("computed O store weakCompareAndSetPlain hit", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("computed O store weakCompareAndSetPlain miss", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("computed O store weakCompareAndSetPlain bad index", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("computed O store weakCompareAndSetPlain null value", () -> O.weakCompareAndSetPlain(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("computed O store compareAndExchange hit", () -> (Object) O.compareAndExchange(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("computed O store compareAndExchange miss", () -> (Object) O.compareAndExchange(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("computed O store compareAndExchange bad index", () -> (Object) O.compareAndExchange(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("computed O store compareAndExchange null value", () -> (Object) O.compareAndExchange(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("computed O store compareAndExchangeRelease hit", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 0, (Object) "x", (Object) 1));
        report("computed O store compareAndExchangeRelease miss", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 0, (Object) "no", (Object) 1));
        report("computed O store compareAndExchangeRelease bad index", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 9, (Object) "x", (Object) 1));
        report("computed O store compareAndExchangeRelease null value", () -> (Object) O.compareAndExchangeRelease(new String[] {"x"}, 0, (Object) "no", (Object) null));
        report("computed O cas expected Integer", () -> O.compareAndSet(new String[] {"x"}, 0, (Object) 1, (Object) "b"));
        report("computed O gas store", () -> (Object) O.getAndSet(new String[] {"x"}, 0, (Object) 1));
        report("computed O gas store bad index", () -> (Object) O.getAndSet(new String[] {"x"}, 9, (Object) 1));
        report("computed O set null array bad store", () -> {
            O.set((Object[]) null, 9, (Object) 1);
            return "done";
        });
        report("computed OO nested store", () -> {
            OO.set(new String[1][], 0, new Integer[0]);
            return "done";
        });
        report("computed OO nested cas", () -> OO.compareAndSet(new String[1][], 0, (Object[]) null, new Integer[0]));
        report("computed R store", () -> {
            R.set(new Runnable[1], 0, (Runnable) null);
            return "done";
        });
        report("computed I of int[]", () -> (Object) I.get((Object) new int[1], 0));
        thrown("computed I of long[]", () -> (Object) I.get((Object) new long[1], 0));
        thrown("computed I of Object[]", () -> (Object) I.get((Object) new Object[1], 0));
        thrown("computed I of String[]", () -> (Object) I.get((Object) new String[] {null}, 0));
        thrown("computed I of string", () -> (Object) I.get((Object) "s", 0));
        report("computed I of null", () -> (Object) I.get((Object) null, 0));
        report("computed S of int[]", () -> (Object) S.get((Object) new int[1], 0));
        report("computed S of long[]", () -> (Object) S.get((Object) new long[1], 0));
        report("computed S of Object[]", () -> (Object) S.get((Object) new Object[1], 0));
        report("computed S of String[]", () -> (Object) S.get((Object) new String[] {null}, 0));
        report("computed S of string", () -> (Object) S.get((Object) "s", 0));
        report("computed S of null", () -> (Object) S.get((Object) null, 0));
        report("computed O of int[]", () -> (Object) O.get((Object) new int[1], 0));
        report("computed O of long[]", () -> (Object) O.get((Object) new long[1], 0));
        report("computed O of Object[]", () -> (Object) O.get((Object) new Object[1], 0));
        report("computed O of String[]", () -> (Object) O.get((Object) new String[] {null}, 0));
        report("computed O of string", () -> (Object) O.get((Object) "s", 0));
        report("computed O of null", () -> (Object) O.get((Object) null, 0));
        report("computed AA of int[]", () -> (Object) AA.get((Object) new int[1], 0));
        report("computed AA of long[]", () -> (Object) AA.get((Object) new long[1], 0));
        report("computed AA of Object[]", () -> (Object) AA.get((Object) new Object[1], 0));
        report("computed AA of String[]", () -> (Object) AA.get((Object) new String[] {null}, 0));
        report("computed AA of string", () -> (Object) AA.get((Object) "s", 0));
        report("computed AA of null", () -> (Object) AA.get((Object) null, 0));
        report("computed R of int[]", () -> (Object) R.get((Object) new int[1], 0));
        report("computed R of long[]", () -> (Object) R.get((Object) new long[1], 0));
        report("computed R of Object[]", () -> (Object) R.get((Object) new Object[1], 0));
        report("computed R of String[]", () -> (Object) R.get((Object) new String[] {null}, 0));
        report("computed R of string", () -> (Object) R.get((Object) "s", 0));
        report("computed R of null", () -> (Object) R.get((Object) null, 0));
        thrown("computed bad array and value", () -> S.compareAndSet((Object) new int[1], 0, (Object) "a", (Object) 1));
        thrown("computed set bad array and value", () -> {
            S.set((Object) new int[1], 0, (Object) 1);
            return "done";
        });
        thrown("computed primitive bad array and value", () -> {
            I.set((Object) "a", 0, (Object) "v");
            return "done";
        });
        thrown("computed bad array and index", () -> (String) S.get((Object) new int[1], (Object) "s"));
        report("computed I index short", () -> (int) I.get(new int[1], (short) 0));
        report("computed I index char", () -> (int) I.get(new int[1], 'a'));
        report("computed I index long", () -> (int) I.get(new int[1], 0L));
        report("computed I index box", () -> (int) I.get(new int[1], Integer.valueOf(0)));
    }

    private static void computed3(VarHandle I, VarHandle S, VarHandle O, VarHandle R, VarHandle AA, VarHandle B, VarHandle N, VarHandle C, VarHandle D, VarHandle Z, VarHandle BY, VarHandle CH, VarHandle SH, VarHandle F, VarHandle J, VarHandle M, VarHandle SS, VarHandle OO, VarHandle X) {
        report("computed S index box", () -> (String) S.get(new String[1], (Object) 0));
        report("computed S index string", () -> (String) S.get(new String[1], (Object) "s"));
        report("computed S index long box", () -> (String) S.get(new String[1], (Object) 0L));
        report("computed too few", () -> (int) I.get(new int[1]));
        report("computed too many", () -> (int) I.get(new int[1], 0, 0));
        report("computed string too few", () -> (String) S.get(new String[1]));
        report("computed set too few", () -> {
            S.set(new String[1], 0);
            return "done";
        });
        report("computed I set Long", () -> {
            I.set(new int[1], 0, (Object) 1L);
            return "done";
        });
        report("computed I set null", () -> {
            I.set(new int[1], 0, (Object) null);
            return "done";
        });
        report("computed I set long", () -> {
            I.set(new int[1], 0, 1L);
            return "done";
        });
        report("computed I set char", () -> {
            int[] a = new int[1]; I.set(a, 0, 'c'); return a[0];
        });
        report("computed J set int", () -> {
            long[] a = new long[1]; J.set(a, 0, 7); return a[0];
        });
        report("computed D set box", () -> {
            double[] a = new double[1]; D.set(a, 0, (Object) 7); return a[0];
        });
        report("computed I get long", () -> (long) I.get(new int[] {4}, 0));
        report("computed I get Object", () -> (Object) I.get(new int[] {4}, 0));
        report("computed I get short", () -> (short) I.get(new int[] {4}, 0));
        report("computed I cas no result", () -> {
            I.compareAndSet(new int[1], 0, 0, 1); return "ok";
        });
        report("computed I get no result", () -> {
            I.get(new int[1], 9); return "ok";
        });
        report("computed S set no result", () -> {
            Object r = S.getAndSet(new String[] {"q"}, 0, "r"); return r;
        });
        report("computed S get CharSequence", () -> (CharSequence) S.get(new String[] {"q"}, 0));
        report("computed S get int", () -> (int) S.get(new String[1], 0));
        report("computed S set int", () -> {
            S.set(new String[1], 0, 3);
            return "done";
        });
        report("computed S cas int", () -> S.compareAndSet(new String[1], 0, 1, 2));
        report("computed O get int", () -> (int) O.get(new Object[] {5}, 0));
        report("computed O get int of Short", () -> (int) O.get(new Object[] {(short) 5}, 0));
        report("computed O get int of String", () -> (int) O.get(new Object[] {"s"}, 0));
        report("computed O get int of null", () -> (int) O.get(new Object[1], 0));
        report("computed O get long of Character", () -> (long) O.get(new Object[] {'c'}, 0));
        report("computed O get String of Integer", () -> (String) O.get(new Object[] {1}, 0));
        report("computed O get String[] of Integer", () -> (String[]) O.get(new Object[] {1}, 0));
        report("computed O set int", () -> {
            Object[] o = new Object[1]; O.set(o, 0, 5); return o[0].getClass();
        });
        report("computed O cas int", () -> O.compareAndSet(new Object[1], 0, null, 5));
        report("computed B get int", () -> (int) B.get(new Integer[] {3}, 0));
        report("computed B get long", () -> (long) B.get(new Integer[] {3}, 0));
        report("computed B get short", () -> (short) B.get(new Integer[] {3}, 0));
        report("computed B get boolean", () -> (boolean) B.get(new Integer[] {3}, 0));
        report("computed B set short", () -> {
            B.set(new Integer[1], 0, (short) 3);
            return "done";
        });
        report("computed B set int", () -> {
            B.set(new Integer[1], 0, 3);
            return "done";
        });
        report("computed N set short", () -> {
            Number[] n = new Number[1]; N.set(n, 0, (short) 3); return n[0].getClass();
        });
        report("computed N set char", () -> {
            N.set(new Number[1], 0, 'c');
            return "done";
        });
        report("computed N get int", () -> (int) N.get(new Number[] {3}, 0));
        report("computed N get int of Long", () -> (int) N.get(new Number[] {3L}, 0));
        report("computed N get char", () -> (char) N.get(new Number[] {3}, 0));
        report("computed M set int", () -> {
            M.set(new Comparable[1], 0, 3);
            return "done";
        });
        report("computed C set char", () -> {
            C.set(new CharSequence[1], 0, 'c');
            return "done";
        });
        report("computed C get int", () -> (int) C.get(new CharSequence[1], 0));
        report("computed X get int", () -> (int) X.get(new Character[] {'c'}, 0));
        report("computed X get short", () -> (short) X.get(new Character[] {'c'}, 0));
        report("computed F cas -0", () -> F.compareAndSet(new float[1], 0, -0.0f, 1f));
        report("computed F cas nan", () -> F.compareAndSet(new float[] {Float.NaN}, 0, Float.NaN, 2f));
        report("computed D cax other nan", () -> (double) D.compareAndExchange(new double[] {Double.NaN}, 0, Double.longBitsToDouble(0x7ff8000000000001L), 2.0));
        report("computed BY add wraps", () -> {
            byte[] a = {127}; byte old = (byte) BY.getAndAdd(a, 0, (byte) 1); return old + " " + a[0];
        });
        report("computed CH add wraps", () -> {
            char[] a = {0}; CH.getAndAdd(a, 0, (char) 65535); return (int) a[0];
        });
        report("computed SH add wraps", () -> {
            short[] a = {Short.MAX_VALUE}; SH.getAndAdd(a, 0, (short) 1); return a[0];
        });
        report("computed exact get", () -> (int) I.withInvokeExactBehavior().get(new int[1], 0));
        report("computed exact get long", () -> (long) I.withInvokeExactBehavior().get(new int[1], 0));
        report("computed exact set short", () -> {
            I.withInvokeExactBehavior().set(new int[1], 0, (short) 1);
            return "done";
        });
        report("computed exact S", () -> (String) S.withInvokeExactBehavior().get(new String[1], 0));
        report("computed exact S Object", () -> (Object) S.withInvokeExactBehavior().get(new String[1], 0));
        report("computed exact S null", () -> (String) S.withInvokeExactBehavior().get((String[]) null, 0));
    }

    private static void computed4(VarHandle I, VarHandle S, VarHandle O, VarHandle R, VarHandle AA, VarHandle B, VarHandle N, VarHandle C, VarHandle D, VarHandle Z, VarHandle BY, VarHandle CH, VarHandle SH, VarHandle F, VarHandle J, VarHandle M, VarHandle SS, VarHandle OO, VarHandle X) {
        report("computed exact O of String[]", () -> (Object) O.withInvokeExactBehavior().get(new String[1], 0));
        report("computed exact S gaa", () -> (String) S.withInvokeExactBehavior().getAndAdd(new String[1], 0, "a"));
        report("computed exact inexact", () -> (long) I.withInvokeExactBehavior().withInvokeBehavior().get(new int[] {2}, 0));
    }

    private static void describe(VarHandle handle) {
        System.out.println(handle + " " + handle.varType() + " " + handle.coordinateTypes()
                + " " + handle.hasInvokeExactBehavior() + " " + handle.withInvokeExactBehavior().hasInvokeExactBehavior()
                + " " + (handle.withInvokeBehavior() == handle));
        for (var mode : AccessMode.values()) {
            System.out.println(mode + " " + handle.isAccessModeSupported(mode) + " " + handle.accessModeType(mode));
        }
    }

    private static final Class<?>[] CLASSES = {int[].class, String[].class, Object[].class, Runnable[].class, int[][].class, Integer[].class, Number[].class, CharSequence[].class, double[].class, boolean[].class, byte[].class, char[].class, short[].class, float[].class, long[].class, Comparable[].class, String[][].class, Object[][].class, Character[].class,
        null, int.class, String.class, void.class, Object.class
    };

    public static void main(String[] args) {
        for (var type : CLASSES) {
            report("make " + type, () -> MethodHandles.arrayElementVarHandle(type));
        }
        Function<Class<?>, VarHandle> reference = MethodHandles::arrayElementVarHandle;
        report("reference", () -> reference.apply(long[][][].class));

        describe(I);
        describe(S);
        describe(O);
        describe(R);
        describe(AA);
        describe(B);
        describe(N);
        describe(C);
        describe(D);
        describe(Z);
        describe(BY);
        describe(CH);
        describe(SH);
        describe(F);
        describe(J);
        describe(M);
        describe(SS);
        describe(OO);
        describe(X);
        describe(reference.apply(long[][][].class));
        constant0();
        constant1();
        constant2();
        constant3();
        constant4();
        var vI = reference.apply(CLASSES[0]);
        var vS = reference.apply(CLASSES[1]);
        var vO = reference.apply(CLASSES[2]);
        var vR = reference.apply(CLASSES[3]);
        var vAA = reference.apply(CLASSES[4]);
        var vB = reference.apply(CLASSES[5]);
        var vN = reference.apply(CLASSES[6]);
        var vC = reference.apply(CLASSES[7]);
        var vD = reference.apply(CLASSES[8]);
        var vZ = reference.apply(CLASSES[9]);
        var vBY = reference.apply(CLASSES[10]);
        var vCH = reference.apply(CLASSES[11]);
        var vSH = reference.apply(CLASSES[12]);
        var vF = reference.apply(CLASSES[13]);
        var vJ = reference.apply(CLASSES[14]);
        var vM = reference.apply(CLASSES[15]);
        var vSS = reference.apply(CLASSES[16]);
        var vOO = reference.apply(CLASSES[17]);
        var vX = reference.apply(CLASSES[18]);
        computed0(vI, vS, vO, vR, vAA, vB, vN, vC, vD, vZ, vBY, vCH, vSH, vF, vJ, vM, vSS, vOO, vX);
        computed1(vI, vS, vO, vR, vAA, vB, vN, vC, vD, vZ, vBY, vCH, vSH, vF, vJ, vM, vSS, vOO, vX);
        computed2(vI, vS, vO, vR, vAA, vB, vN, vC, vD, vZ, vBY, vCH, vSH, vF, vJ, vM, vSS, vOO, vX);
        computed3(vI, vS, vO, vR, vAA, vB, vN, vC, vD, vZ, vBY, vCH, vSH, vF, vJ, vM, vSS, vOO, vX);
        computed4(vI, vS, vO, vR, vAA, vB, vN, vC, vD, vZ, vBY, vCH, vSH, vF, vJ, vM, vSS, vOO, vX);
    }
}
