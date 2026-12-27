import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/**
 * Every element type of {@code MethodHandles.arrayElementVarHandle} with every access mode, on a
 * handle in a {@code static final} field: the eight primitive types, {@code Object},
 * {@code String}, an interface, an array and an array of arrays.
 */
public class ArrayHandleModes {
    private static final int[] ONE = {1};
    private static final int[] TWO = {2};
    private static final int[] THREE = {3};
    private static final String[][] GRID = {{"g"}};

    private static final VarHandle Z = MethodHandles.arrayElementVarHandle(boolean[].class);
    private static final VarHandle B = MethodHandles.arrayElementVarHandle(byte[].class);
    private static final VarHandle C = MethodHandles.arrayElementVarHandle(char[].class);
    private static final VarHandle S = MethodHandles.arrayElementVarHandle(short[].class);
    private static final VarHandle I = MethodHandles.arrayElementVarHandle(int[].class);
    private static final VarHandle J = MethodHandles.arrayElementVarHandle(long[].class);
    private static final VarHandle F = MethodHandles.arrayElementVarHandle(float[].class);
    private static final VarHandle D = MethodHandles.arrayElementVarHandle(double[].class);
    private static final VarHandle O = MethodHandles.arrayElementVarHandle(Object[].class);
    private static final VarHandle T = MethodHandles.arrayElementVarHandle(String[].class);
    private static final VarHandle Q = MethodHandles.arrayElementVarHandle(CharSequence[].class);
    private static final VarHandle A = MethodHandles.arrayElementVarHandle(int[][].class);
    private static final VarHandle N = MethodHandles.arrayElementVarHandle(String[][][].class);

    private static void modesZ() {
        var a = new boolean[3];
        a[1] = true;
        System.out.println("Z get " + ((boolean) Z.get(a, 1)));
        System.out.println("Z getVolatile " + ((boolean) Z.getVolatile(a, 1)));
        System.out.println("Z getAcquire " + ((boolean) Z.getAcquire(a, 1)));
        System.out.println("Z getOpaque " + ((boolean) Z.getOpaque(a, 1)));
        Z.set(a, 1, false);
        System.out.println("Z set " + a[1]);
        Z.setVolatile(a, 1, false);
        System.out.println("Z setVolatile " + a[1]);
        Z.setRelease(a, 1, true);
        System.out.println("Z setRelease " + a[1]);
        Z.setOpaque(a, 1, false);
        System.out.println("Z setOpaque " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z compareAndSet miss " + Z.compareAndSet(a, 1, false, false) + " " + a[1]);
        System.out.println("Z compareAndSet hit " + Z.compareAndSet(a, 1, true, false) + " " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z weakCompareAndSetPlain miss " + Z.weakCompareAndSetPlain(a, 1, false, false) + " " + a[1]);
        while (!Z.weakCompareAndSetPlain(a, 1, true, false)) {
        }
        System.out.println("Z weakCompareAndSetPlain hit " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z weakCompareAndSet miss " + Z.weakCompareAndSet(a, 1, false, false) + " " + a[1]);
        while (!Z.weakCompareAndSet(a, 1, true, false)) {
        }
        System.out.println("Z weakCompareAndSet hit " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z weakCompareAndSetAcquire miss " + Z.weakCompareAndSetAcquire(a, 1, false, false) + " " + a[1]);
        while (!Z.weakCompareAndSetAcquire(a, 1, true, false)) {
        }
        System.out.println("Z weakCompareAndSetAcquire hit " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z weakCompareAndSetRelease miss " + Z.weakCompareAndSetRelease(a, 1, false, false) + " " + a[1]);
        while (!Z.weakCompareAndSetRelease(a, 1, true, false)) {
        }
        System.out.println("Z weakCompareAndSetRelease hit " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z compareAndExchange miss " + ((boolean) Z.compareAndExchange(a, 1, false, false)) + " " + a[1]);
        System.out.println("Z compareAndExchange hit " + ((boolean) Z.compareAndExchange(a, 1, true, false)) + " " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z compareAndExchangeAcquire miss " + ((boolean) Z.compareAndExchangeAcquire(a, 1, false, false)) + " " + a[1]);
        System.out.println("Z compareAndExchangeAcquire hit " + ((boolean) Z.compareAndExchangeAcquire(a, 1, true, false)) + " " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z compareAndExchangeRelease miss " + ((boolean) Z.compareAndExchangeRelease(a, 1, false, false)) + " " + a[1]);
        System.out.println("Z compareAndExchangeRelease hit " + ((boolean) Z.compareAndExchangeRelease(a, 1, true, false)) + " " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z getAndSet " + ((boolean) Z.getAndSet(a, 1, false)) + " " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z getAndSetAcquire " + ((boolean) Z.getAndSetAcquire(a, 1, false)) + " " + a[1]);
        Z.set(a, 1, true);
        System.out.println("Z getAndSetRelease " + ((boolean) Z.getAndSetRelease(a, 1, false)) + " " + a[1]);
        Z.set(a, 1, true);
        refused("Z getAndAdd", () -> {
            boolean old = (boolean) Z.getAndAdd(a, 1, false);
        });
        refused("Z getAndAddAcquire", () -> {
            boolean old = (boolean) Z.getAndAddAcquire(a, 1, false);
        });
        refused("Z getAndAddRelease", () -> {
            boolean old = (boolean) Z.getAndAddRelease(a, 1, false);
        });
        System.out.println("Z getAndBitwiseOr " + ((boolean) Z.getAndBitwiseOr(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseOrAcquire " + ((boolean) Z.getAndBitwiseOrAcquire(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseOrRelease " + ((boolean) Z.getAndBitwiseOrRelease(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseAnd " + ((boolean) Z.getAndBitwiseAnd(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseAndAcquire " + ((boolean) Z.getAndBitwiseAndAcquire(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseAndRelease " + ((boolean) Z.getAndBitwiseAndRelease(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseXor " + ((boolean) Z.getAndBitwiseXor(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseXorAcquire " + ((boolean) Z.getAndBitwiseXorAcquire(a, 1, false)) + " " + a[1]);
        System.out.println("Z getAndBitwiseXorRelease " + ((boolean) Z.getAndBitwiseXorRelease(a, 1, false)) + " " + a[1]);
    }

    private static void modesB() {
        var a = new byte[3];
        a[1] = (byte) 127;
        System.out.println("B get " + ((byte) B.get(a, 1)));
        System.out.println("B getVolatile " + ((byte) B.getVolatile(a, 1)));
        System.out.println("B getAcquire " + ((byte) B.getAcquire(a, 1)));
        System.out.println("B getOpaque " + ((byte) B.getOpaque(a, 1)));
        B.set(a, 1, (byte) 5);
        System.out.println("B set " + a[1]);
        B.setVolatile(a, 1, (byte) 3);
        System.out.println("B setVolatile " + a[1]);
        B.setRelease(a, 1, (byte) 127);
        System.out.println("B setRelease " + a[1]);
        B.setOpaque(a, 1, (byte) 5);
        System.out.println("B setOpaque " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B compareAndSet miss " + B.compareAndSet(a, 1, (byte) 3, (byte) 5) + " " + a[1]);
        System.out.println("B compareAndSet hit " + B.compareAndSet(a, 1, (byte) 127, (byte) 5) + " " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B weakCompareAndSetPlain miss " + B.weakCompareAndSetPlain(a, 1, (byte) 3, (byte) 5) + " " + a[1]);
        while (!B.weakCompareAndSetPlain(a, 1, (byte) 127, (byte) 5)) {
        }
        System.out.println("B weakCompareAndSetPlain hit " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B weakCompareAndSet miss " + B.weakCompareAndSet(a, 1, (byte) 3, (byte) 5) + " " + a[1]);
        while (!B.weakCompareAndSet(a, 1, (byte) 127, (byte) 5)) {
        }
        System.out.println("B weakCompareAndSet hit " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B weakCompareAndSetAcquire miss " + B.weakCompareAndSetAcquire(a, 1, (byte) 3, (byte) 5) + " " + a[1]);
        while (!B.weakCompareAndSetAcquire(a, 1, (byte) 127, (byte) 5)) {
        }
        System.out.println("B weakCompareAndSetAcquire hit " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B weakCompareAndSetRelease miss " + B.weakCompareAndSetRelease(a, 1, (byte) 3, (byte) 5) + " " + a[1]);
        while (!B.weakCompareAndSetRelease(a, 1, (byte) 127, (byte) 5)) {
        }
        System.out.println("B weakCompareAndSetRelease hit " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B compareAndExchange miss " + ((byte) B.compareAndExchange(a, 1, (byte) 3, (byte) 5)) + " " + a[1]);
        System.out.println("B compareAndExchange hit " + ((byte) B.compareAndExchange(a, 1, (byte) 127, (byte) 5)) + " " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B compareAndExchangeAcquire miss " + ((byte) B.compareAndExchangeAcquire(a, 1, (byte) 3, (byte) 5)) + " " + a[1]);
        System.out.println("B compareAndExchangeAcquire hit " + ((byte) B.compareAndExchangeAcquire(a, 1, (byte) 127, (byte) 5)) + " " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B compareAndExchangeRelease miss " + ((byte) B.compareAndExchangeRelease(a, 1, (byte) 3, (byte) 5)) + " " + a[1]);
        System.out.println("B compareAndExchangeRelease hit " + ((byte) B.compareAndExchangeRelease(a, 1, (byte) 127, (byte) 5)) + " " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B getAndSet " + ((byte) B.getAndSet(a, 1, (byte) 5)) + " " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B getAndSetAcquire " + ((byte) B.getAndSetAcquire(a, 1, (byte) 5)) + " " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B getAndSetRelease " + ((byte) B.getAndSetRelease(a, 1, (byte) 5)) + " " + a[1]);
        B.set(a, 1, (byte) 127);
        System.out.println("B getAndAdd " + ((byte) B.getAndAdd(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndAddAcquire " + ((byte) B.getAndAddAcquire(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndAddRelease " + ((byte) B.getAndAddRelease(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseOr " + ((byte) B.getAndBitwiseOr(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseOrAcquire " + ((byte) B.getAndBitwiseOrAcquire(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseOrRelease " + ((byte) B.getAndBitwiseOrRelease(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseAnd " + ((byte) B.getAndBitwiseAnd(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseAndAcquire " + ((byte) B.getAndBitwiseAndAcquire(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseAndRelease " + ((byte) B.getAndBitwiseAndRelease(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseXor " + ((byte) B.getAndBitwiseXor(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseXorAcquire " + ((byte) B.getAndBitwiseXorAcquire(a, 1, (byte) 5)) + " " + a[1]);
        System.out.println("B getAndBitwiseXorRelease " + ((byte) B.getAndBitwiseXorRelease(a, 1, (byte) 5)) + " " + a[1]);
    }

    private static void modesC() {
        var a = new char[3];
        a[1] = 'a';
        System.out.println("C get " + (int) ((char) C.get(a, 1)));
        System.out.println("C getVolatile " + (int) ((char) C.getVolatile(a, 1)));
        System.out.println("C getAcquire " + (int) ((char) C.getAcquire(a, 1)));
        System.out.println("C getOpaque " + (int) ((char) C.getOpaque(a, 1)));
        C.set(a, 1, (char) 65535);
        System.out.println("C set " + (int) a[1]);
        C.setVolatile(a, 1, 'b');
        System.out.println("C setVolatile " + (int) a[1]);
        C.setRelease(a, 1, 'a');
        System.out.println("C setRelease " + (int) a[1]);
        C.setOpaque(a, 1, (char) 65535);
        System.out.println("C setOpaque " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C compareAndSet miss " + C.compareAndSet(a, 1, 'b', (char) 65535) + " " + (int) a[1]);
        System.out.println("C compareAndSet hit " + C.compareAndSet(a, 1, 'a', (char) 65535) + " " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C weakCompareAndSetPlain miss " + C.weakCompareAndSetPlain(a, 1, 'b', (char) 65535) + " " + (int) a[1]);
        while (!C.weakCompareAndSetPlain(a, 1, 'a', (char) 65535)) {
        }
        System.out.println("C weakCompareAndSetPlain hit " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C weakCompareAndSet miss " + C.weakCompareAndSet(a, 1, 'b', (char) 65535) + " " + (int) a[1]);
        while (!C.weakCompareAndSet(a, 1, 'a', (char) 65535)) {
        }
        System.out.println("C weakCompareAndSet hit " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C weakCompareAndSetAcquire miss " + C.weakCompareAndSetAcquire(a, 1, 'b', (char) 65535) + " " + (int) a[1]);
        while (!C.weakCompareAndSetAcquire(a, 1, 'a', (char) 65535)) {
        }
        System.out.println("C weakCompareAndSetAcquire hit " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C weakCompareAndSetRelease miss " + C.weakCompareAndSetRelease(a, 1, 'b', (char) 65535) + " " + (int) a[1]);
        while (!C.weakCompareAndSetRelease(a, 1, 'a', (char) 65535)) {
        }
        System.out.println("C weakCompareAndSetRelease hit " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C compareAndExchange miss " + (int) ((char) C.compareAndExchange(a, 1, 'b', (char) 65535)) + " " + (int) a[1]);
        System.out.println("C compareAndExchange hit " + (int) ((char) C.compareAndExchange(a, 1, 'a', (char) 65535)) + " " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C compareAndExchangeAcquire miss " + (int) ((char) C.compareAndExchangeAcquire(a, 1, 'b', (char) 65535)) + " " + (int) a[1]);
        System.out.println("C compareAndExchangeAcquire hit " + (int) ((char) C.compareAndExchangeAcquire(a, 1, 'a', (char) 65535)) + " " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C compareAndExchangeRelease miss " + (int) ((char) C.compareAndExchangeRelease(a, 1, 'b', (char) 65535)) + " " + (int) a[1]);
        System.out.println("C compareAndExchangeRelease hit " + (int) ((char) C.compareAndExchangeRelease(a, 1, 'a', (char) 65535)) + " " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C getAndSet " + (int) ((char) C.getAndSet(a, 1, (char) 65535)) + " " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C getAndSetAcquire " + (int) ((char) C.getAndSetAcquire(a, 1, (char) 65535)) + " " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C getAndSetRelease " + (int) ((char) C.getAndSetRelease(a, 1, (char) 65535)) + " " + (int) a[1]);
        C.set(a, 1, 'a');
        System.out.println("C getAndAdd " + (int) ((char) C.getAndAdd(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndAddAcquire " + (int) ((char) C.getAndAddAcquire(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndAddRelease " + (int) ((char) C.getAndAddRelease(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseOr " + (int) ((char) C.getAndBitwiseOr(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseOrAcquire " + (int) ((char) C.getAndBitwiseOrAcquire(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseOrRelease " + (int) ((char) C.getAndBitwiseOrRelease(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseAnd " + (int) ((char) C.getAndBitwiseAnd(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseAndAcquire " + (int) ((char) C.getAndBitwiseAndAcquire(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseAndRelease " + (int) ((char) C.getAndBitwiseAndRelease(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseXor " + (int) ((char) C.getAndBitwiseXor(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseXorAcquire " + (int) ((char) C.getAndBitwiseXorAcquire(a, 1, (char) 65535)) + " " + (int) a[1]);
        System.out.println("C getAndBitwiseXorRelease " + (int) ((char) C.getAndBitwiseXorRelease(a, 1, (char) 65535)) + " " + (int) a[1]);
    }

    private static void modesS() {
        var a = new short[3];
        a[1] = Short.MAX_VALUE;
        System.out.println("S get " + ((short) S.get(a, 1)));
        System.out.println("S getVolatile " + ((short) S.getVolatile(a, 1)));
        System.out.println("S getAcquire " + ((short) S.getAcquire(a, 1)));
        System.out.println("S getOpaque " + ((short) S.getOpaque(a, 1)));
        S.set(a, 1, (short) 5);
        System.out.println("S set " + a[1]);
        S.setVolatile(a, 1, (short) 3);
        System.out.println("S setVolatile " + a[1]);
        S.setRelease(a, 1, Short.MAX_VALUE);
        System.out.println("S setRelease " + a[1]);
        S.setOpaque(a, 1, (short) 5);
        System.out.println("S setOpaque " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S compareAndSet miss " + S.compareAndSet(a, 1, (short) 3, (short) 5) + " " + a[1]);
        System.out.println("S compareAndSet hit " + S.compareAndSet(a, 1, Short.MAX_VALUE, (short) 5) + " " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S weakCompareAndSetPlain miss " + S.weakCompareAndSetPlain(a, 1, (short) 3, (short) 5) + " " + a[1]);
        while (!S.weakCompareAndSetPlain(a, 1, Short.MAX_VALUE, (short) 5)) {
        }
        System.out.println("S weakCompareAndSetPlain hit " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S weakCompareAndSet miss " + S.weakCompareAndSet(a, 1, (short) 3, (short) 5) + " " + a[1]);
        while (!S.weakCompareAndSet(a, 1, Short.MAX_VALUE, (short) 5)) {
        }
        System.out.println("S weakCompareAndSet hit " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S weakCompareAndSetAcquire miss " + S.weakCompareAndSetAcquire(a, 1, (short) 3, (short) 5) + " " + a[1]);
        while (!S.weakCompareAndSetAcquire(a, 1, Short.MAX_VALUE, (short) 5)) {
        }
        System.out.println("S weakCompareAndSetAcquire hit " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S weakCompareAndSetRelease miss " + S.weakCompareAndSetRelease(a, 1, (short) 3, (short) 5) + " " + a[1]);
        while (!S.weakCompareAndSetRelease(a, 1, Short.MAX_VALUE, (short) 5)) {
        }
        System.out.println("S weakCompareAndSetRelease hit " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S compareAndExchange miss " + ((short) S.compareAndExchange(a, 1, (short) 3, (short) 5)) + " " + a[1]);
        System.out.println("S compareAndExchange hit " + ((short) S.compareAndExchange(a, 1, Short.MAX_VALUE, (short) 5)) + " " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S compareAndExchangeAcquire miss " + ((short) S.compareAndExchangeAcquire(a, 1, (short) 3, (short) 5)) + " " + a[1]);
        System.out.println("S compareAndExchangeAcquire hit " + ((short) S.compareAndExchangeAcquire(a, 1, Short.MAX_VALUE, (short) 5)) + " " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S compareAndExchangeRelease miss " + ((short) S.compareAndExchangeRelease(a, 1, (short) 3, (short) 5)) + " " + a[1]);
        System.out.println("S compareAndExchangeRelease hit " + ((short) S.compareAndExchangeRelease(a, 1, Short.MAX_VALUE, (short) 5)) + " " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S getAndSet " + ((short) S.getAndSet(a, 1, (short) 5)) + " " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S getAndSetAcquire " + ((short) S.getAndSetAcquire(a, 1, (short) 5)) + " " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S getAndSetRelease " + ((short) S.getAndSetRelease(a, 1, (short) 5)) + " " + a[1]);
        S.set(a, 1, Short.MAX_VALUE);
        System.out.println("S getAndAdd " + ((short) S.getAndAdd(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndAddAcquire " + ((short) S.getAndAddAcquire(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndAddRelease " + ((short) S.getAndAddRelease(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseOr " + ((short) S.getAndBitwiseOr(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseOrAcquire " + ((short) S.getAndBitwiseOrAcquire(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseOrRelease " + ((short) S.getAndBitwiseOrRelease(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseAnd " + ((short) S.getAndBitwiseAnd(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseAndAcquire " + ((short) S.getAndBitwiseAndAcquire(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseAndRelease " + ((short) S.getAndBitwiseAndRelease(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseXor " + ((short) S.getAndBitwiseXor(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseXorAcquire " + ((short) S.getAndBitwiseXorAcquire(a, 1, (short) 5)) + " " + a[1]);
        System.out.println("S getAndBitwiseXorRelease " + ((short) S.getAndBitwiseXorRelease(a, 1, (short) 5)) + " " + a[1]);
    }

    private static void modesI() {
        var a = new int[3];
        a[1] = Integer.MAX_VALUE;
        System.out.println("I get " + ((int) I.get(a, 1)));
        System.out.println("I getVolatile " + ((int) I.getVolatile(a, 1)));
        System.out.println("I getAcquire " + ((int) I.getAcquire(a, 1)));
        System.out.println("I getOpaque " + ((int) I.getOpaque(a, 1)));
        I.set(a, 1, 5);
        System.out.println("I set " + a[1]);
        I.setVolatile(a, 1, 3);
        System.out.println("I setVolatile " + a[1]);
        I.setRelease(a, 1, Integer.MAX_VALUE);
        System.out.println("I setRelease " + a[1]);
        I.setOpaque(a, 1, 5);
        System.out.println("I setOpaque " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I compareAndSet miss " + I.compareAndSet(a, 1, 3, 5) + " " + a[1]);
        System.out.println("I compareAndSet hit " + I.compareAndSet(a, 1, Integer.MAX_VALUE, 5) + " " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I weakCompareAndSetPlain miss " + I.weakCompareAndSetPlain(a, 1, 3, 5) + " " + a[1]);
        while (!I.weakCompareAndSetPlain(a, 1, Integer.MAX_VALUE, 5)) {
        }
        System.out.println("I weakCompareAndSetPlain hit " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I weakCompareAndSet miss " + I.weakCompareAndSet(a, 1, 3, 5) + " " + a[1]);
        while (!I.weakCompareAndSet(a, 1, Integer.MAX_VALUE, 5)) {
        }
        System.out.println("I weakCompareAndSet hit " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I weakCompareAndSetAcquire miss " + I.weakCompareAndSetAcquire(a, 1, 3, 5) + " " + a[1]);
        while (!I.weakCompareAndSetAcquire(a, 1, Integer.MAX_VALUE, 5)) {
        }
        System.out.println("I weakCompareAndSetAcquire hit " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I weakCompareAndSetRelease miss " + I.weakCompareAndSetRelease(a, 1, 3, 5) + " " + a[1]);
        while (!I.weakCompareAndSetRelease(a, 1, Integer.MAX_VALUE, 5)) {
        }
        System.out.println("I weakCompareAndSetRelease hit " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I compareAndExchange miss " + ((int) I.compareAndExchange(a, 1, 3, 5)) + " " + a[1]);
        System.out.println("I compareAndExchange hit " + ((int) I.compareAndExchange(a, 1, Integer.MAX_VALUE, 5)) + " " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I compareAndExchangeAcquire miss " + ((int) I.compareAndExchangeAcquire(a, 1, 3, 5)) + " " + a[1]);
        System.out.println("I compareAndExchangeAcquire hit " + ((int) I.compareAndExchangeAcquire(a, 1, Integer.MAX_VALUE, 5)) + " " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I compareAndExchangeRelease miss " + ((int) I.compareAndExchangeRelease(a, 1, 3, 5)) + " " + a[1]);
        System.out.println("I compareAndExchangeRelease hit " + ((int) I.compareAndExchangeRelease(a, 1, Integer.MAX_VALUE, 5)) + " " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I getAndSet " + ((int) I.getAndSet(a, 1, 5)) + " " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I getAndSetAcquire " + ((int) I.getAndSetAcquire(a, 1, 5)) + " " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I getAndSetRelease " + ((int) I.getAndSetRelease(a, 1, 5)) + " " + a[1]);
        I.set(a, 1, Integer.MAX_VALUE);
        System.out.println("I getAndAdd " + ((int) I.getAndAdd(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndAddAcquire " + ((int) I.getAndAddAcquire(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndAddRelease " + ((int) I.getAndAddRelease(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseOr " + ((int) I.getAndBitwiseOr(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseOrAcquire " + ((int) I.getAndBitwiseOrAcquire(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseOrRelease " + ((int) I.getAndBitwiseOrRelease(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseAnd " + ((int) I.getAndBitwiseAnd(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseAndAcquire " + ((int) I.getAndBitwiseAndAcquire(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseAndRelease " + ((int) I.getAndBitwiseAndRelease(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseXor " + ((int) I.getAndBitwiseXor(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseXorAcquire " + ((int) I.getAndBitwiseXorAcquire(a, 1, 5)) + " " + a[1]);
        System.out.println("I getAndBitwiseXorRelease " + ((int) I.getAndBitwiseXorRelease(a, 1, 5)) + " " + a[1]);
    }

    private static void modesJ() {
        var a = new long[3];
        a[1] = Long.MAX_VALUE;
        System.out.println("J get " + ((long) J.get(a, 1)));
        System.out.println("J getVolatile " + ((long) J.getVolatile(a, 1)));
        System.out.println("J getAcquire " + ((long) J.getAcquire(a, 1)));
        System.out.println("J getOpaque " + ((long) J.getOpaque(a, 1)));
        J.set(a, 1, 5L);
        System.out.println("J set " + a[1]);
        J.setVolatile(a, 1, 3L);
        System.out.println("J setVolatile " + a[1]);
        J.setRelease(a, 1, Long.MAX_VALUE);
        System.out.println("J setRelease " + a[1]);
        J.setOpaque(a, 1, 5L);
        System.out.println("J setOpaque " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J compareAndSet miss " + J.compareAndSet(a, 1, 3L, 5L) + " " + a[1]);
        System.out.println("J compareAndSet hit " + J.compareAndSet(a, 1, Long.MAX_VALUE, 5L) + " " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J weakCompareAndSetPlain miss " + J.weakCompareAndSetPlain(a, 1, 3L, 5L) + " " + a[1]);
        while (!J.weakCompareAndSetPlain(a, 1, Long.MAX_VALUE, 5L)) {
        }
        System.out.println("J weakCompareAndSetPlain hit " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J weakCompareAndSet miss " + J.weakCompareAndSet(a, 1, 3L, 5L) + " " + a[1]);
        while (!J.weakCompareAndSet(a, 1, Long.MAX_VALUE, 5L)) {
        }
        System.out.println("J weakCompareAndSet hit " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J weakCompareAndSetAcquire miss " + J.weakCompareAndSetAcquire(a, 1, 3L, 5L) + " " + a[1]);
        while (!J.weakCompareAndSetAcquire(a, 1, Long.MAX_VALUE, 5L)) {
        }
        System.out.println("J weakCompareAndSetAcquire hit " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J weakCompareAndSetRelease miss " + J.weakCompareAndSetRelease(a, 1, 3L, 5L) + " " + a[1]);
        while (!J.weakCompareAndSetRelease(a, 1, Long.MAX_VALUE, 5L)) {
        }
        System.out.println("J weakCompareAndSetRelease hit " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J compareAndExchange miss " + ((long) J.compareAndExchange(a, 1, 3L, 5L)) + " " + a[1]);
        System.out.println("J compareAndExchange hit " + ((long) J.compareAndExchange(a, 1, Long.MAX_VALUE, 5L)) + " " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J compareAndExchangeAcquire miss " + ((long) J.compareAndExchangeAcquire(a, 1, 3L, 5L)) + " " + a[1]);
        System.out.println("J compareAndExchangeAcquire hit " + ((long) J.compareAndExchangeAcquire(a, 1, Long.MAX_VALUE, 5L)) + " " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J compareAndExchangeRelease miss " + ((long) J.compareAndExchangeRelease(a, 1, 3L, 5L)) + " " + a[1]);
        System.out.println("J compareAndExchangeRelease hit " + ((long) J.compareAndExchangeRelease(a, 1, Long.MAX_VALUE, 5L)) + " " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J getAndSet " + ((long) J.getAndSet(a, 1, 5L)) + " " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J getAndSetAcquire " + ((long) J.getAndSetAcquire(a, 1, 5L)) + " " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J getAndSetRelease " + ((long) J.getAndSetRelease(a, 1, 5L)) + " " + a[1]);
        J.set(a, 1, Long.MAX_VALUE);
        System.out.println("J getAndAdd " + ((long) J.getAndAdd(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndAddAcquire " + ((long) J.getAndAddAcquire(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndAddRelease " + ((long) J.getAndAddRelease(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseOr " + ((long) J.getAndBitwiseOr(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseOrAcquire " + ((long) J.getAndBitwiseOrAcquire(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseOrRelease " + ((long) J.getAndBitwiseOrRelease(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseAnd " + ((long) J.getAndBitwiseAnd(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseAndAcquire " + ((long) J.getAndBitwiseAndAcquire(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseAndRelease " + ((long) J.getAndBitwiseAndRelease(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseXor " + ((long) J.getAndBitwiseXor(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseXorAcquire " + ((long) J.getAndBitwiseXorAcquire(a, 1, 5L)) + " " + a[1]);
        System.out.println("J getAndBitwiseXorRelease " + ((long) J.getAndBitwiseXorRelease(a, 1, 5L)) + " " + a[1]);
    }

    private static void modesF() {
        var a = new float[3];
        a[1] = -0.0f;
        System.out.println("F get " + ((float) F.get(a, 1)));
        System.out.println("F getVolatile " + ((float) F.getVolatile(a, 1)));
        System.out.println("F getAcquire " + ((float) F.getAcquire(a, 1)));
        System.out.println("F getOpaque " + ((float) F.getOpaque(a, 1)));
        F.set(a, 1, Float.NaN);
        System.out.println("F set " + a[1]);
        F.setVolatile(a, 1, 0.0f);
        System.out.println("F setVolatile " + a[1]);
        F.setRelease(a, 1, -0.0f);
        System.out.println("F setRelease " + a[1]);
        F.setOpaque(a, 1, Float.NaN);
        System.out.println("F setOpaque " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F compareAndSet miss " + F.compareAndSet(a, 1, 0.0f, Float.NaN) + " " + a[1]);
        System.out.println("F compareAndSet hit " + F.compareAndSet(a, 1, -0.0f, Float.NaN) + " " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F weakCompareAndSetPlain miss " + F.weakCompareAndSetPlain(a, 1, 0.0f, Float.NaN) + " " + a[1]);
        while (!F.weakCompareAndSetPlain(a, 1, -0.0f, Float.NaN)) {
        }
        System.out.println("F weakCompareAndSetPlain hit " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F weakCompareAndSet miss " + F.weakCompareAndSet(a, 1, 0.0f, Float.NaN) + " " + a[1]);
        while (!F.weakCompareAndSet(a, 1, -0.0f, Float.NaN)) {
        }
        System.out.println("F weakCompareAndSet hit " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F weakCompareAndSetAcquire miss " + F.weakCompareAndSetAcquire(a, 1, 0.0f, Float.NaN) + " " + a[1]);
        while (!F.weakCompareAndSetAcquire(a, 1, -0.0f, Float.NaN)) {
        }
        System.out.println("F weakCompareAndSetAcquire hit " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F weakCompareAndSetRelease miss " + F.weakCompareAndSetRelease(a, 1, 0.0f, Float.NaN) + " " + a[1]);
        while (!F.weakCompareAndSetRelease(a, 1, -0.0f, Float.NaN)) {
        }
        System.out.println("F weakCompareAndSetRelease hit " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F compareAndExchange miss " + ((float) F.compareAndExchange(a, 1, 0.0f, Float.NaN)) + " " + a[1]);
        System.out.println("F compareAndExchange hit " + ((float) F.compareAndExchange(a, 1, -0.0f, Float.NaN)) + " " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F compareAndExchangeAcquire miss " + ((float) F.compareAndExchangeAcquire(a, 1, 0.0f, Float.NaN)) + " " + a[1]);
        System.out.println("F compareAndExchangeAcquire hit " + ((float) F.compareAndExchangeAcquire(a, 1, -0.0f, Float.NaN)) + " " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F compareAndExchangeRelease miss " + ((float) F.compareAndExchangeRelease(a, 1, 0.0f, Float.NaN)) + " " + a[1]);
        System.out.println("F compareAndExchangeRelease hit " + ((float) F.compareAndExchangeRelease(a, 1, -0.0f, Float.NaN)) + " " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F getAndSet " + ((float) F.getAndSet(a, 1, Float.NaN)) + " " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F getAndSetAcquire " + ((float) F.getAndSetAcquire(a, 1, Float.NaN)) + " " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F getAndSetRelease " + ((float) F.getAndSetRelease(a, 1, Float.NaN)) + " " + a[1]);
        F.set(a, 1, -0.0f);
        System.out.println("F getAndAdd " + ((float) F.getAndAdd(a, 1, Float.NaN)) + " " + a[1]);
        System.out.println("F getAndAddAcquire " + ((float) F.getAndAddAcquire(a, 1, Float.NaN)) + " " + a[1]);
        System.out.println("F getAndAddRelease " + ((float) F.getAndAddRelease(a, 1, Float.NaN)) + " " + a[1]);
        refused("F getAndBitwiseOr", () -> {
            float old = (float) F.getAndBitwiseOr(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseOrAcquire", () -> {
            float old = (float) F.getAndBitwiseOrAcquire(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseOrRelease", () -> {
            float old = (float) F.getAndBitwiseOrRelease(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseAnd", () -> {
            float old = (float) F.getAndBitwiseAnd(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseAndAcquire", () -> {
            float old = (float) F.getAndBitwiseAndAcquire(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseAndRelease", () -> {
            float old = (float) F.getAndBitwiseAndRelease(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseXor", () -> {
            float old = (float) F.getAndBitwiseXor(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseXorAcquire", () -> {
            float old = (float) F.getAndBitwiseXorAcquire(a, 1, Float.NaN);
        });
        refused("F getAndBitwiseXorRelease", () -> {
            float old = (float) F.getAndBitwiseXorRelease(a, 1, Float.NaN);
        });
    }

    private static void modesD() {
        var a = new double[3];
        a[1] = -0.0;
        System.out.println("D get " + ((double) D.get(a, 1)));
        System.out.println("D getVolatile " + ((double) D.getVolatile(a, 1)));
        System.out.println("D getAcquire " + ((double) D.getAcquire(a, 1)));
        System.out.println("D getOpaque " + ((double) D.getOpaque(a, 1)));
        D.set(a, 1, Double.NaN);
        System.out.println("D set " + a[1]);
        D.setVolatile(a, 1, 0.0);
        System.out.println("D setVolatile " + a[1]);
        D.setRelease(a, 1, -0.0);
        System.out.println("D setRelease " + a[1]);
        D.setOpaque(a, 1, Double.NaN);
        System.out.println("D setOpaque " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D compareAndSet miss " + D.compareAndSet(a, 1, 0.0, Double.NaN) + " " + a[1]);
        System.out.println("D compareAndSet hit " + D.compareAndSet(a, 1, -0.0, Double.NaN) + " " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D weakCompareAndSetPlain miss " + D.weakCompareAndSetPlain(a, 1, 0.0, Double.NaN) + " " + a[1]);
        while (!D.weakCompareAndSetPlain(a, 1, -0.0, Double.NaN)) {
        }
        System.out.println("D weakCompareAndSetPlain hit " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D weakCompareAndSet miss " + D.weakCompareAndSet(a, 1, 0.0, Double.NaN) + " " + a[1]);
        while (!D.weakCompareAndSet(a, 1, -0.0, Double.NaN)) {
        }
        System.out.println("D weakCompareAndSet hit " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D weakCompareAndSetAcquire miss " + D.weakCompareAndSetAcquire(a, 1, 0.0, Double.NaN) + " " + a[1]);
        while (!D.weakCompareAndSetAcquire(a, 1, -0.0, Double.NaN)) {
        }
        System.out.println("D weakCompareAndSetAcquire hit " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D weakCompareAndSetRelease miss " + D.weakCompareAndSetRelease(a, 1, 0.0, Double.NaN) + " " + a[1]);
        while (!D.weakCompareAndSetRelease(a, 1, -0.0, Double.NaN)) {
        }
        System.out.println("D weakCompareAndSetRelease hit " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D compareAndExchange miss " + ((double) D.compareAndExchange(a, 1, 0.0, Double.NaN)) + " " + a[1]);
        System.out.println("D compareAndExchange hit " + ((double) D.compareAndExchange(a, 1, -0.0, Double.NaN)) + " " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D compareAndExchangeAcquire miss " + ((double) D.compareAndExchangeAcquire(a, 1, 0.0, Double.NaN)) + " " + a[1]);
        System.out.println("D compareAndExchangeAcquire hit " + ((double) D.compareAndExchangeAcquire(a, 1, -0.0, Double.NaN)) + " " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D compareAndExchangeRelease miss " + ((double) D.compareAndExchangeRelease(a, 1, 0.0, Double.NaN)) + " " + a[1]);
        System.out.println("D compareAndExchangeRelease hit " + ((double) D.compareAndExchangeRelease(a, 1, -0.0, Double.NaN)) + " " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D getAndSet " + ((double) D.getAndSet(a, 1, Double.NaN)) + " " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D getAndSetAcquire " + ((double) D.getAndSetAcquire(a, 1, Double.NaN)) + " " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D getAndSetRelease " + ((double) D.getAndSetRelease(a, 1, Double.NaN)) + " " + a[1]);
        D.set(a, 1, -0.0);
        System.out.println("D getAndAdd " + ((double) D.getAndAdd(a, 1, Double.NaN)) + " " + a[1]);
        System.out.println("D getAndAddAcquire " + ((double) D.getAndAddAcquire(a, 1, Double.NaN)) + " " + a[1]);
        System.out.println("D getAndAddRelease " + ((double) D.getAndAddRelease(a, 1, Double.NaN)) + " " + a[1]);
        refused("D getAndBitwiseOr", () -> {
            double old = (double) D.getAndBitwiseOr(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseOrAcquire", () -> {
            double old = (double) D.getAndBitwiseOrAcquire(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseOrRelease", () -> {
            double old = (double) D.getAndBitwiseOrRelease(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseAnd", () -> {
            double old = (double) D.getAndBitwiseAnd(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseAndAcquire", () -> {
            double old = (double) D.getAndBitwiseAndAcquire(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseAndRelease", () -> {
            double old = (double) D.getAndBitwiseAndRelease(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseXor", () -> {
            double old = (double) D.getAndBitwiseXor(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseXorAcquire", () -> {
            double old = (double) D.getAndBitwiseXorAcquire(a, 1, Double.NaN);
        });
        refused("D getAndBitwiseXorRelease", () -> {
            double old = (double) D.getAndBitwiseXorRelease(a, 1, Double.NaN);
        });
    }

    private static void modesO() {
        var a = new Object[3];
        a[1] = "a";
        System.out.println("O get " + ((Object) O.get(a, 1)));
        System.out.println("O getVolatile " + ((Object) O.getVolatile(a, 1)));
        System.out.println("O getAcquire " + ((Object) O.getAcquire(a, 1)));
        System.out.println("O getOpaque " + ((Object) O.getOpaque(a, 1)));
        O.set(a, 1, "c");
        System.out.println("O set " + a[1]);
        O.setVolatile(a, 1, "b");
        System.out.println("O setVolatile " + a[1]);
        O.setRelease(a, 1, "a");
        System.out.println("O setRelease " + a[1]);
        O.setOpaque(a, 1, "c");
        System.out.println("O setOpaque " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O compareAndSet miss " + O.compareAndSet(a, 1, "b", "c") + " " + a[1]);
        System.out.println("O compareAndSet hit " + O.compareAndSet(a, 1, "a", "c") + " " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O weakCompareAndSetPlain miss " + O.weakCompareAndSetPlain(a, 1, "b", "c") + " " + a[1]);
        while (!O.weakCompareAndSetPlain(a, 1, "a", "c")) {
        }
        System.out.println("O weakCompareAndSetPlain hit " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O weakCompareAndSet miss " + O.weakCompareAndSet(a, 1, "b", "c") + " " + a[1]);
        while (!O.weakCompareAndSet(a, 1, "a", "c")) {
        }
        System.out.println("O weakCompareAndSet hit " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O weakCompareAndSetAcquire miss " + O.weakCompareAndSetAcquire(a, 1, "b", "c") + " " + a[1]);
        while (!O.weakCompareAndSetAcquire(a, 1, "a", "c")) {
        }
        System.out.println("O weakCompareAndSetAcquire hit " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O weakCompareAndSetRelease miss " + O.weakCompareAndSetRelease(a, 1, "b", "c") + " " + a[1]);
        while (!O.weakCompareAndSetRelease(a, 1, "a", "c")) {
        }
        System.out.println("O weakCompareAndSetRelease hit " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O compareAndExchange miss " + ((Object) O.compareAndExchange(a, 1, "b", "c")) + " " + a[1]);
        System.out.println("O compareAndExchange hit " + ((Object) O.compareAndExchange(a, 1, "a", "c")) + " " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O compareAndExchangeAcquire miss " + ((Object) O.compareAndExchangeAcquire(a, 1, "b", "c")) + " " + a[1]);
        System.out.println("O compareAndExchangeAcquire hit " + ((Object) O.compareAndExchangeAcquire(a, 1, "a", "c")) + " " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O compareAndExchangeRelease miss " + ((Object) O.compareAndExchangeRelease(a, 1, "b", "c")) + " " + a[1]);
        System.out.println("O compareAndExchangeRelease hit " + ((Object) O.compareAndExchangeRelease(a, 1, "a", "c")) + " " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O getAndSet " + ((Object) O.getAndSet(a, 1, "c")) + " " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O getAndSetAcquire " + ((Object) O.getAndSetAcquire(a, 1, "c")) + " " + a[1]);
        O.set(a, 1, "a");
        System.out.println("O getAndSetRelease " + ((Object) O.getAndSetRelease(a, 1, "c")) + " " + a[1]);
        O.set(a, 1, "a");
        refused("O getAndAdd", () -> {
            Object old = (Object) O.getAndAdd(a, 1, "c");
        });
        refused("O getAndAddAcquire", () -> {
            Object old = (Object) O.getAndAddAcquire(a, 1, "c");
        });
        refused("O getAndAddRelease", () -> {
            Object old = (Object) O.getAndAddRelease(a, 1, "c");
        });
        refused("O getAndBitwiseOr", () -> {
            Object old = (Object) O.getAndBitwiseOr(a, 1, "c");
        });
        refused("O getAndBitwiseOrAcquire", () -> {
            Object old = (Object) O.getAndBitwiseOrAcquire(a, 1, "c");
        });
        refused("O getAndBitwiseOrRelease", () -> {
            Object old = (Object) O.getAndBitwiseOrRelease(a, 1, "c");
        });
        refused("O getAndBitwiseAnd", () -> {
            Object old = (Object) O.getAndBitwiseAnd(a, 1, "c");
        });
        refused("O getAndBitwiseAndAcquire", () -> {
            Object old = (Object) O.getAndBitwiseAndAcquire(a, 1, "c");
        });
        refused("O getAndBitwiseAndRelease", () -> {
            Object old = (Object) O.getAndBitwiseAndRelease(a, 1, "c");
        });
        refused("O getAndBitwiseXor", () -> {
            Object old = (Object) O.getAndBitwiseXor(a, 1, "c");
        });
        refused("O getAndBitwiseXorAcquire", () -> {
            Object old = (Object) O.getAndBitwiseXorAcquire(a, 1, "c");
        });
        refused("O getAndBitwiseXorRelease", () -> {
            Object old = (Object) O.getAndBitwiseXorRelease(a, 1, "c");
        });
    }

    private static void modesT() {
        var a = new String[3];
        a[1] = "a";
        System.out.println("T get " + ((String) T.get(a, 1)));
        System.out.println("T getVolatile " + ((String) T.getVolatile(a, 1)));
        System.out.println("T getAcquire " + ((String) T.getAcquire(a, 1)));
        System.out.println("T getOpaque " + ((String) T.getOpaque(a, 1)));
        T.set(a, 1, "c");
        System.out.println("T set " + a[1]);
        T.setVolatile(a, 1, "b");
        System.out.println("T setVolatile " + a[1]);
        T.setRelease(a, 1, "a");
        System.out.println("T setRelease " + a[1]);
        T.setOpaque(a, 1, "c");
        System.out.println("T setOpaque " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T compareAndSet miss " + T.compareAndSet(a, 1, "b", "c") + " " + a[1]);
        System.out.println("T compareAndSet hit " + T.compareAndSet(a, 1, "a", "c") + " " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T weakCompareAndSetPlain miss " + T.weakCompareAndSetPlain(a, 1, "b", "c") + " " + a[1]);
        while (!T.weakCompareAndSetPlain(a, 1, "a", "c")) {
        }
        System.out.println("T weakCompareAndSetPlain hit " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T weakCompareAndSet miss " + T.weakCompareAndSet(a, 1, "b", "c") + " " + a[1]);
        while (!T.weakCompareAndSet(a, 1, "a", "c")) {
        }
        System.out.println("T weakCompareAndSet hit " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T weakCompareAndSetAcquire miss " + T.weakCompareAndSetAcquire(a, 1, "b", "c") + " " + a[1]);
        while (!T.weakCompareAndSetAcquire(a, 1, "a", "c")) {
        }
        System.out.println("T weakCompareAndSetAcquire hit " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T weakCompareAndSetRelease miss " + T.weakCompareAndSetRelease(a, 1, "b", "c") + " " + a[1]);
        while (!T.weakCompareAndSetRelease(a, 1, "a", "c")) {
        }
        System.out.println("T weakCompareAndSetRelease hit " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T compareAndExchange miss " + ((String) T.compareAndExchange(a, 1, "b", "c")) + " " + a[1]);
        System.out.println("T compareAndExchange hit " + ((String) T.compareAndExchange(a, 1, "a", "c")) + " " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T compareAndExchangeAcquire miss " + ((String) T.compareAndExchangeAcquire(a, 1, "b", "c")) + " " + a[1]);
        System.out.println("T compareAndExchangeAcquire hit " + ((String) T.compareAndExchangeAcquire(a, 1, "a", "c")) + " " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T compareAndExchangeRelease miss " + ((String) T.compareAndExchangeRelease(a, 1, "b", "c")) + " " + a[1]);
        System.out.println("T compareAndExchangeRelease hit " + ((String) T.compareAndExchangeRelease(a, 1, "a", "c")) + " " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T getAndSet " + ((String) T.getAndSet(a, 1, "c")) + " " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T getAndSetAcquire " + ((String) T.getAndSetAcquire(a, 1, "c")) + " " + a[1]);
        T.set(a, 1, "a");
        System.out.println("T getAndSetRelease " + ((String) T.getAndSetRelease(a, 1, "c")) + " " + a[1]);
        T.set(a, 1, "a");
        refused("T getAndAdd", () -> {
            String old = (String) T.getAndAdd(a, 1, "c");
        });
        refused("T getAndAddAcquire", () -> {
            String old = (String) T.getAndAddAcquire(a, 1, "c");
        });
        refused("T getAndAddRelease", () -> {
            String old = (String) T.getAndAddRelease(a, 1, "c");
        });
        refused("T getAndBitwiseOr", () -> {
            String old = (String) T.getAndBitwiseOr(a, 1, "c");
        });
        refused("T getAndBitwiseOrAcquire", () -> {
            String old = (String) T.getAndBitwiseOrAcquire(a, 1, "c");
        });
        refused("T getAndBitwiseOrRelease", () -> {
            String old = (String) T.getAndBitwiseOrRelease(a, 1, "c");
        });
        refused("T getAndBitwiseAnd", () -> {
            String old = (String) T.getAndBitwiseAnd(a, 1, "c");
        });
        refused("T getAndBitwiseAndAcquire", () -> {
            String old = (String) T.getAndBitwiseAndAcquire(a, 1, "c");
        });
        refused("T getAndBitwiseAndRelease", () -> {
            String old = (String) T.getAndBitwiseAndRelease(a, 1, "c");
        });
        refused("T getAndBitwiseXor", () -> {
            String old = (String) T.getAndBitwiseXor(a, 1, "c");
        });
        refused("T getAndBitwiseXorAcquire", () -> {
            String old = (String) T.getAndBitwiseXorAcquire(a, 1, "c");
        });
        refused("T getAndBitwiseXorRelease", () -> {
            String old = (String) T.getAndBitwiseXorRelease(a, 1, "c");
        });
    }

    private static void modesQ() {
        var a = new CharSequence[3];
        a[1] = "a";
        System.out.println("Q get " + ((CharSequence) Q.get(a, 1)));
        System.out.println("Q getVolatile " + ((CharSequence) Q.getVolatile(a, 1)));
        System.out.println("Q getAcquire " + ((CharSequence) Q.getAcquire(a, 1)));
        System.out.println("Q getOpaque " + ((CharSequence) Q.getOpaque(a, 1)));
        Q.set(a, 1, new StringBuilder("sb"));
        System.out.println("Q set " + a[1]);
        Q.setVolatile(a, 1, "b");
        System.out.println("Q setVolatile " + a[1]);
        Q.setRelease(a, 1, "a");
        System.out.println("Q setRelease " + a[1]);
        Q.setOpaque(a, 1, new StringBuilder("sb"));
        System.out.println("Q setOpaque " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q compareAndSet miss " + Q.compareAndSet(a, 1, "b", new StringBuilder("sb")) + " " + a[1]);
        System.out.println("Q compareAndSet hit " + Q.compareAndSet(a, 1, "a", new StringBuilder("sb")) + " " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q weakCompareAndSetPlain miss " + Q.weakCompareAndSetPlain(a, 1, "b", new StringBuilder("sb")) + " " + a[1]);
        while (!Q.weakCompareAndSetPlain(a, 1, "a", new StringBuilder("sb"))) {
        }
        System.out.println("Q weakCompareAndSetPlain hit " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q weakCompareAndSet miss " + Q.weakCompareAndSet(a, 1, "b", new StringBuilder("sb")) + " " + a[1]);
        while (!Q.weakCompareAndSet(a, 1, "a", new StringBuilder("sb"))) {
        }
        System.out.println("Q weakCompareAndSet hit " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q weakCompareAndSetAcquire miss " + Q.weakCompareAndSetAcquire(a, 1, "b", new StringBuilder("sb")) + " " + a[1]);
        while (!Q.weakCompareAndSetAcquire(a, 1, "a", new StringBuilder("sb"))) {
        }
        System.out.println("Q weakCompareAndSetAcquire hit " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q weakCompareAndSetRelease miss " + Q.weakCompareAndSetRelease(a, 1, "b", new StringBuilder("sb")) + " " + a[1]);
        while (!Q.weakCompareAndSetRelease(a, 1, "a", new StringBuilder("sb"))) {
        }
        System.out.println("Q weakCompareAndSetRelease hit " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q compareAndExchange miss " + ((CharSequence) Q.compareAndExchange(a, 1, "b", new StringBuilder("sb"))) + " " + a[1]);
        System.out.println("Q compareAndExchange hit " + ((CharSequence) Q.compareAndExchange(a, 1, "a", new StringBuilder("sb"))) + " " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q compareAndExchangeAcquire miss " + ((CharSequence) Q.compareAndExchangeAcquire(a, 1, "b", new StringBuilder("sb"))) + " " + a[1]);
        System.out.println("Q compareAndExchangeAcquire hit " + ((CharSequence) Q.compareAndExchangeAcquire(a, 1, "a", new StringBuilder("sb"))) + " " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q compareAndExchangeRelease miss " + ((CharSequence) Q.compareAndExchangeRelease(a, 1, "b", new StringBuilder("sb"))) + " " + a[1]);
        System.out.println("Q compareAndExchangeRelease hit " + ((CharSequence) Q.compareAndExchangeRelease(a, 1, "a", new StringBuilder("sb"))) + " " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q getAndSet " + ((CharSequence) Q.getAndSet(a, 1, new StringBuilder("sb"))) + " " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q getAndSetAcquire " + ((CharSequence) Q.getAndSetAcquire(a, 1, new StringBuilder("sb"))) + " " + a[1]);
        Q.set(a, 1, "a");
        System.out.println("Q getAndSetRelease " + ((CharSequence) Q.getAndSetRelease(a, 1, new StringBuilder("sb"))) + " " + a[1]);
        Q.set(a, 1, "a");
        refused("Q getAndAdd", () -> {
            CharSequence old = (CharSequence) Q.getAndAdd(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndAddAcquire", () -> {
            CharSequence old = (CharSequence) Q.getAndAddAcquire(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndAddRelease", () -> {
            CharSequence old = (CharSequence) Q.getAndAddRelease(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseOr", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseOr(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseOrAcquire", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseOrAcquire(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseOrRelease", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseOrRelease(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseAnd", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseAnd(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseAndAcquire", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseAndAcquire(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseAndRelease", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseAndRelease(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseXor", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseXor(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseXorAcquire", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseXorAcquire(a, 1, new StringBuilder("sb"));
        });
        refused("Q getAndBitwiseXorRelease", () -> {
            CharSequence old = (CharSequence) Q.getAndBitwiseXorRelease(a, 1, new StringBuilder("sb"));
        });
    }

    private static void modesA() {
        var a = new int[3][];
        a[1] = ONE;
        System.out.println("A get " + Arrays.toString(((int[]) A.get(a, 1))));
        System.out.println("A getVolatile " + Arrays.toString(((int[]) A.getVolatile(a, 1))));
        System.out.println("A getAcquire " + Arrays.toString(((int[]) A.getAcquire(a, 1))));
        System.out.println("A getOpaque " + Arrays.toString(((int[]) A.getOpaque(a, 1))));
        A.set(a, 1, THREE);
        System.out.println("A set " + Arrays.toString(a[1]));
        A.setVolatile(a, 1, TWO);
        System.out.println("A setVolatile " + Arrays.toString(a[1]));
        A.setRelease(a, 1, ONE);
        System.out.println("A setRelease " + Arrays.toString(a[1]));
        A.setOpaque(a, 1, THREE);
        System.out.println("A setOpaque " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A compareAndSet miss " + A.compareAndSet(a, 1, TWO, THREE) + " " + Arrays.toString(a[1]));
        System.out.println("A compareAndSet hit " + A.compareAndSet(a, 1, ONE, THREE) + " " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A weakCompareAndSetPlain miss " + A.weakCompareAndSetPlain(a, 1, TWO, THREE) + " " + Arrays.toString(a[1]));
        while (!A.weakCompareAndSetPlain(a, 1, ONE, THREE)) {
        }
        System.out.println("A weakCompareAndSetPlain hit " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A weakCompareAndSet miss " + A.weakCompareAndSet(a, 1, TWO, THREE) + " " + Arrays.toString(a[1]));
        while (!A.weakCompareAndSet(a, 1, ONE, THREE)) {
        }
        System.out.println("A weakCompareAndSet hit " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A weakCompareAndSetAcquire miss " + A.weakCompareAndSetAcquire(a, 1, TWO, THREE) + " " + Arrays.toString(a[1]));
        while (!A.weakCompareAndSetAcquire(a, 1, ONE, THREE)) {
        }
        System.out.println("A weakCompareAndSetAcquire hit " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A weakCompareAndSetRelease miss " + A.weakCompareAndSetRelease(a, 1, TWO, THREE) + " " + Arrays.toString(a[1]));
        while (!A.weakCompareAndSetRelease(a, 1, ONE, THREE)) {
        }
        System.out.println("A weakCompareAndSetRelease hit " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A compareAndExchange miss " + Arrays.toString(((int[]) A.compareAndExchange(a, 1, TWO, THREE))) + " " + Arrays.toString(a[1]));
        System.out.println("A compareAndExchange hit " + Arrays.toString(((int[]) A.compareAndExchange(a, 1, ONE, THREE))) + " " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A compareAndExchangeAcquire miss " + Arrays.toString(((int[]) A.compareAndExchangeAcquire(a, 1, TWO, THREE))) + " " + Arrays.toString(a[1]));
        System.out.println("A compareAndExchangeAcquire hit " + Arrays.toString(((int[]) A.compareAndExchangeAcquire(a, 1, ONE, THREE))) + " " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A compareAndExchangeRelease miss " + Arrays.toString(((int[]) A.compareAndExchangeRelease(a, 1, TWO, THREE))) + " " + Arrays.toString(a[1]));
        System.out.println("A compareAndExchangeRelease hit " + Arrays.toString(((int[]) A.compareAndExchangeRelease(a, 1, ONE, THREE))) + " " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A getAndSet " + Arrays.toString(((int[]) A.getAndSet(a, 1, THREE))) + " " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A getAndSetAcquire " + Arrays.toString(((int[]) A.getAndSetAcquire(a, 1, THREE))) + " " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        System.out.println("A getAndSetRelease " + Arrays.toString(((int[]) A.getAndSetRelease(a, 1, THREE))) + " " + Arrays.toString(a[1]));
        A.set(a, 1, ONE);
        refused("A getAndAdd", () -> {
            int[] old = (int[]) A.getAndAdd(a, 1, THREE);
        });
        refused("A getAndAddAcquire", () -> {
            int[] old = (int[]) A.getAndAddAcquire(a, 1, THREE);
        });
        refused("A getAndAddRelease", () -> {
            int[] old = (int[]) A.getAndAddRelease(a, 1, THREE);
        });
        refused("A getAndBitwiseOr", () -> {
            int[] old = (int[]) A.getAndBitwiseOr(a, 1, THREE);
        });
        refused("A getAndBitwiseOrAcquire", () -> {
            int[] old = (int[]) A.getAndBitwiseOrAcquire(a, 1, THREE);
        });
        refused("A getAndBitwiseOrRelease", () -> {
            int[] old = (int[]) A.getAndBitwiseOrRelease(a, 1, THREE);
        });
        refused("A getAndBitwiseAnd", () -> {
            int[] old = (int[]) A.getAndBitwiseAnd(a, 1, THREE);
        });
        refused("A getAndBitwiseAndAcquire", () -> {
            int[] old = (int[]) A.getAndBitwiseAndAcquire(a, 1, THREE);
        });
        refused("A getAndBitwiseAndRelease", () -> {
            int[] old = (int[]) A.getAndBitwiseAndRelease(a, 1, THREE);
        });
        refused("A getAndBitwiseXor", () -> {
            int[] old = (int[]) A.getAndBitwiseXor(a, 1, THREE);
        });
        refused("A getAndBitwiseXorAcquire", () -> {
            int[] old = (int[]) A.getAndBitwiseXorAcquire(a, 1, THREE);
        });
        refused("A getAndBitwiseXorRelease", () -> {
            int[] old = (int[]) A.getAndBitwiseXorRelease(a, 1, THREE);
        });
    }

    private static void modesN() {
        var a = new String[3][][];
        a[1] = GRID;
        System.out.println("N get " + Arrays.deepToString(((String[][]) N.get(a, 1))));
        System.out.println("N getVolatile " + Arrays.deepToString(((String[][]) N.getVolatile(a, 1))));
        System.out.println("N getAcquire " + Arrays.deepToString(((String[][]) N.getAcquire(a, 1))));
        System.out.println("N getOpaque " + Arrays.deepToString(((String[][]) N.getOpaque(a, 1))));
        N.set(a, 1, new String[0][]);
        System.out.println("N set " + Arrays.deepToString(a[1]));
        N.setVolatile(a, 1, null);
        System.out.println("N setVolatile " + Arrays.deepToString(a[1]));
        N.setRelease(a, 1, GRID);
        System.out.println("N setRelease " + Arrays.deepToString(a[1]));
        N.setOpaque(a, 1, new String[0][]);
        System.out.println("N setOpaque " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N compareAndSet miss " + N.compareAndSet(a, 1, null, new String[0][]) + " " + Arrays.deepToString(a[1]));
        System.out.println("N compareAndSet hit " + N.compareAndSet(a, 1, GRID, new String[0][]) + " " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N weakCompareAndSetPlain miss " + N.weakCompareAndSetPlain(a, 1, null, new String[0][]) + " " + Arrays.deepToString(a[1]));
        while (!N.weakCompareAndSetPlain(a, 1, GRID, new String[0][])) {
        }
        System.out.println("N weakCompareAndSetPlain hit " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N weakCompareAndSet miss " + N.weakCompareAndSet(a, 1, null, new String[0][]) + " " + Arrays.deepToString(a[1]));
        while (!N.weakCompareAndSet(a, 1, GRID, new String[0][])) {
        }
        System.out.println("N weakCompareAndSet hit " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N weakCompareAndSetAcquire miss " + N.weakCompareAndSetAcquire(a, 1, null, new String[0][]) + " " + Arrays.deepToString(a[1]));
        while (!N.weakCompareAndSetAcquire(a, 1, GRID, new String[0][])) {
        }
        System.out.println("N weakCompareAndSetAcquire hit " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N weakCompareAndSetRelease miss " + N.weakCompareAndSetRelease(a, 1, null, new String[0][]) + " " + Arrays.deepToString(a[1]));
        while (!N.weakCompareAndSetRelease(a, 1, GRID, new String[0][])) {
        }
        System.out.println("N weakCompareAndSetRelease hit " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N compareAndExchange miss " + Arrays.deepToString(((String[][]) N.compareAndExchange(a, 1, null, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        System.out.println("N compareAndExchange hit " + Arrays.deepToString(((String[][]) N.compareAndExchange(a, 1, GRID, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N compareAndExchangeAcquire miss " + Arrays.deepToString(((String[][]) N.compareAndExchangeAcquire(a, 1, null, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        System.out.println("N compareAndExchangeAcquire hit " + Arrays.deepToString(((String[][]) N.compareAndExchangeAcquire(a, 1, GRID, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N compareAndExchangeRelease miss " + Arrays.deepToString(((String[][]) N.compareAndExchangeRelease(a, 1, null, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        System.out.println("N compareAndExchangeRelease hit " + Arrays.deepToString(((String[][]) N.compareAndExchangeRelease(a, 1, GRID, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N getAndSet " + Arrays.deepToString(((String[][]) N.getAndSet(a, 1, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N getAndSetAcquire " + Arrays.deepToString(((String[][]) N.getAndSetAcquire(a, 1, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        System.out.println("N getAndSetRelease " + Arrays.deepToString(((String[][]) N.getAndSetRelease(a, 1, new String[0][]))) + " " + Arrays.deepToString(a[1]));
        N.set(a, 1, GRID);
        refused("N getAndAdd", () -> {
            String[][] old = (String[][]) N.getAndAdd(a, 1, new String[0][]);
        });
        refused("N getAndAddAcquire", () -> {
            String[][] old = (String[][]) N.getAndAddAcquire(a, 1, new String[0][]);
        });
        refused("N getAndAddRelease", () -> {
            String[][] old = (String[][]) N.getAndAddRelease(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseOr", () -> {
            String[][] old = (String[][]) N.getAndBitwiseOr(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseOrAcquire", () -> {
            String[][] old = (String[][]) N.getAndBitwiseOrAcquire(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseOrRelease", () -> {
            String[][] old = (String[][]) N.getAndBitwiseOrRelease(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseAnd", () -> {
            String[][] old = (String[][]) N.getAndBitwiseAnd(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseAndAcquire", () -> {
            String[][] old = (String[][]) N.getAndBitwiseAndAcquire(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseAndRelease", () -> {
            String[][] old = (String[][]) N.getAndBitwiseAndRelease(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseXor", () -> {
            String[][] old = (String[][]) N.getAndBitwiseXor(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseXorAcquire", () -> {
            String[][] old = (String[][]) N.getAndBitwiseXorAcquire(a, 1, new String[0][]);
        });
        refused("N getAndBitwiseXorRelease", () -> {
            String[][] old = (String[][]) N.getAndBitwiseXorRelease(a, 1, new String[0][]);
        });
    }

    interface Action {
        void run();
    }

    private static void refused(String what, Action action) {
        try {
            action.run();
            System.out.println(what + " done");
        } catch (UnsupportedOperationException e) {
            System.out.println(what + " ! " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        modesZ();
        modesB();
        modesC();
        modesS();
        modesI();
        modesJ();
        modesF();
        modesD();
        modesO();
        modesT();
        modesQ();
        modesA();
        modesN();
    }
}
