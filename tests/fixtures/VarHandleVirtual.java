import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// Every access mode on every kind of field through a handle that is a parameter, so that each
// access goes through the handle.
public class VarHandleVirtual {
    int iI;
    static int sI;
    long iJ;
    static long sJ;
    boolean iZ;
    static boolean sZ;
    byte iB;
    static byte sB;
    char iC;
    static char sC;
    short iS;
    static short sS;
    float iF;
    static float sF;
    double iD;
    static double sD;
    String iR;
    static String sR;
    private static final VarHandle II;
    private static final VarHandle SI;
    private static final VarHandle IJ;
    private static final VarHandle SJ;
    private static final VarHandle IZ;
    private static final VarHandle SZ;
    private static final VarHandle IB;
    private static final VarHandle SB;
    private static final VarHandle IC;
    private static final VarHandle SC;
    private static final VarHandle IS;
    private static final VarHandle SS;
    private static final VarHandle IF;
    private static final VarHandle SF;
    private static final VarHandle ID;
    private static final VarHandle SD;
    private static final VarHandle IR;
    private static final VarHandle SR;

    static {
        try {
            MethodHandles.Lookup l = MethodHandles.lookup();
            II = l.findVarHandle(VarHandleVirtual.class, "iI", int.class);
            SI = l.findStaticVarHandle(VarHandleVirtual.class, "sI", int.class);
            IJ = l.findVarHandle(VarHandleVirtual.class, "iJ", long.class);
            SJ = l.findStaticVarHandle(VarHandleVirtual.class, "sJ", long.class);
            IZ = l.findVarHandle(VarHandleVirtual.class, "iZ", boolean.class);
            SZ = l.findStaticVarHandle(VarHandleVirtual.class, "sZ", boolean.class);
            IB = l.findVarHandle(VarHandleVirtual.class, "iB", byte.class);
            SB = l.findStaticVarHandle(VarHandleVirtual.class, "sB", byte.class);
            IC = l.findVarHandle(VarHandleVirtual.class, "iC", char.class);
            SC = l.findStaticVarHandle(VarHandleVirtual.class, "sC", char.class);
            IS = l.findVarHandle(VarHandleVirtual.class, "iS", short.class);
            SS = l.findStaticVarHandle(VarHandleVirtual.class, "sS", short.class);
            IF = l.findVarHandle(VarHandleVirtual.class, "iF", float.class);
            SF = l.findStaticVarHandle(VarHandleVirtual.class, "sF", float.class);
            ID = l.findVarHandle(VarHandleVirtual.class, "iD", double.class);
            SD = l.findStaticVarHandle(VarHandleVirtual.class, "sD", double.class);
            IR = l.findVarHandle(VarHandleVirtual.class, "iR", String.class);
            SR = l.findStaticVarHandle(VarHandleVirtual.class, "sR", String.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static final StringBuilder LOG = new StringBuilder();
    private static String last = "";

    private static void log(String mode, String text) {
        LOG.append(mode).append(' ').append(text).append('\n');
    }

    private static void instanceI(VarHandle h, VarHandleVirtual o) {
        h.set(o, 1); log("set", "" + o.iI);
        h.set(o, 5); log("set", "" + o.iI);
        h.setVolatile(o, 1); log("setVolatile", "" + o.iI);
        h.setVolatile(o, 5); log("setVolatile", "" + o.iI);
        h.setRelease(o, 1); log("setRelease", "" + o.iI);
        h.setRelease(o, 5); log("setRelease", "" + o.iI);
        h.setOpaque(o, 1); log("setOpaque", "" + o.iI);
        h.setOpaque(o, 5); log("setOpaque", "" + o.iI);
        log("get", "" + (int) h.get(o));
        log("getVolatile", "" + (int) h.getVolatile(o));
        log("getAcquire", "" + (int) h.getAcquire(o));
        log("getOpaque", "" + (int) h.getOpaque(o));
        o.iI = 1; log("compareAndSet", "" + h.compareAndSet(o, 5, 9) + " " + o.iI);
        log("compareAndSet", "" + h.compareAndSet(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, 5, 9) + " " + o.iI);
        while (!h.weakCompareAndSetPlain(o, 1, 9)) { } log("weakCompareAndSetPlain", "" + o.iI);
        o.iI = 1; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, 5, 9) + " " + o.iI);
        while (!h.weakCompareAndSet(o, 1, 9)) { } log("weakCompareAndSet", "" + o.iI);
        o.iI = 1; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, 5, 9) + " " + o.iI);
        while (!h.weakCompareAndSetAcquire(o, 1, 9)) { } log("weakCompareAndSetAcquire", "" + o.iI);
        o.iI = 1; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, 5, 9) + " " + o.iI);
        while (!h.weakCompareAndSetRelease(o, 1, 9)) { } log("weakCompareAndSetRelease", "" + o.iI);
        o.iI = 1; log("compareAndExchange", "" + (int) h.compareAndExchange(o, 5, 9) + " " + o.iI);
        log("compareAndExchange", "" + (int) h.compareAndExchange(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("compareAndExchangeAcquire", "" + (int) h.compareAndExchangeAcquire(o, 5, 9) + " " + o.iI);
        log("compareAndExchangeAcquire", "" + (int) h.compareAndExchangeAcquire(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("compareAndExchangeRelease", "" + (int) h.compareAndExchangeRelease(o, 5, 9) + " " + o.iI);
        log("compareAndExchangeRelease", "" + (int) h.compareAndExchangeRelease(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("getAndSet", "" + (int) h.getAndSet(o, 5) + " " + o.iI);
        o.iI = 1; log("getAndSetAcquire", "" + (int) h.getAndSetAcquire(o, 5) + " " + o.iI);
        o.iI = 1; log("getAndSetRelease", "" + (int) h.getAndSetRelease(o, 5) + " " + o.iI);
        o.iI = 1;
        log("getAndAdd", "" + (int) h.getAndAdd(o, 5) + " " + o.iI);
        log("getAndAdd", "" + (int) h.getAndAdd(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndAddAcquire", "" + (int) h.getAndAddAcquire(o, 5) + " " + o.iI);
        log("getAndAddAcquire", "" + (int) h.getAndAddAcquire(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndAddRelease", "" + (int) h.getAndAddRelease(o, 5) + " " + o.iI);
        log("getAndAddRelease", "" + (int) h.getAndAddRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseOr", "" + (int) h.getAndBitwiseOr(o, 5) + " " + o.iI);
        log("getAndBitwiseOr", "" + (int) h.getAndBitwiseOr(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseOrRelease", "" + (int) h.getAndBitwiseOrRelease(o, 5) + " " + o.iI);
        log("getAndBitwiseOrRelease", "" + (int) h.getAndBitwiseOrRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseOrAcquire", "" + (int) h.getAndBitwiseOrAcquire(o, 5) + " " + o.iI);
        log("getAndBitwiseOrAcquire", "" + (int) h.getAndBitwiseOrAcquire(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseAnd", "" + (int) h.getAndBitwiseAnd(o, 5) + " " + o.iI);
        log("getAndBitwiseAnd", "" + (int) h.getAndBitwiseAnd(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseAndRelease", "" + (int) h.getAndBitwiseAndRelease(o, 5) + " " + o.iI);
        log("getAndBitwiseAndRelease", "" + (int) h.getAndBitwiseAndRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseAndAcquire", "" + (int) h.getAndBitwiseAndAcquire(o, 5) + " " + o.iI);
        log("getAndBitwiseAndAcquire", "" + (int) h.getAndBitwiseAndAcquire(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseXor", "" + (int) h.getAndBitwiseXor(o, 5) + " " + o.iI);
        log("getAndBitwiseXor", "" + (int) h.getAndBitwiseXor(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseXorRelease", "" + (int) h.getAndBitwiseXorRelease(o, 5) + " " + o.iI);
        log("getAndBitwiseXorRelease", "" + (int) h.getAndBitwiseXorRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseXorAcquire", "" + (int) h.getAndBitwiseXorAcquire(o, 5) + " " + o.iI);
        log("getAndBitwiseXorAcquire", "" + (int) h.getAndBitwiseXorAcquire(o, 9) + " " + o.iI);
    }

    private static void staticI(VarHandle h) {
        h.set(1); log("set", "" + sI);
        h.set(5); log("set", "" + sI);
        h.setVolatile(1); log("setVolatile", "" + sI);
        h.setVolatile(5); log("setVolatile", "" + sI);
        h.setRelease(1); log("setRelease", "" + sI);
        h.setRelease(5); log("setRelease", "" + sI);
        h.setOpaque(1); log("setOpaque", "" + sI);
        h.setOpaque(5); log("setOpaque", "" + sI);
        log("get", "" + (int) h.get());
        log("getVolatile", "" + (int) h.getVolatile());
        log("getAcquire", "" + (int) h.getAcquire());
        log("getOpaque", "" + (int) h.getOpaque());
        sI = 1; log("compareAndSet", "" + h.compareAndSet(5, 9) + " " + sI);
        log("compareAndSet", "" + h.compareAndSet(1, 9) + " " + sI);
        sI = 1; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(5, 9) + " " + sI);
        while (!h.weakCompareAndSetPlain(1, 9)) { } log("weakCompareAndSetPlain", "" + sI);
        sI = 1; log("weakCompareAndSet", "" + h.weakCompareAndSet(5, 9) + " " + sI);
        while (!h.weakCompareAndSet(1, 9)) { } log("weakCompareAndSet", "" + sI);
        sI = 1; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(5, 9) + " " + sI);
        while (!h.weakCompareAndSetAcquire(1, 9)) { } log("weakCompareAndSetAcquire", "" + sI);
        sI = 1; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(5, 9) + " " + sI);
        while (!h.weakCompareAndSetRelease(1, 9)) { } log("weakCompareAndSetRelease", "" + sI);
        sI = 1; log("compareAndExchange", "" + (int) h.compareAndExchange(5, 9) + " " + sI);
        log("compareAndExchange", "" + (int) h.compareAndExchange(1, 9) + " " + sI);
        sI = 1; log("compareAndExchangeAcquire", "" + (int) h.compareAndExchangeAcquire(5, 9) + " " + sI);
        log("compareAndExchangeAcquire", "" + (int) h.compareAndExchangeAcquire(1, 9) + " " + sI);
        sI = 1; log("compareAndExchangeRelease", "" + (int) h.compareAndExchangeRelease(5, 9) + " " + sI);
        log("compareAndExchangeRelease", "" + (int) h.compareAndExchangeRelease(1, 9) + " " + sI);
        sI = 1; log("getAndSet", "" + (int) h.getAndSet(5) + " " + sI);
        sI = 1; log("getAndSetAcquire", "" + (int) h.getAndSetAcquire(5) + " " + sI);
        sI = 1; log("getAndSetRelease", "" + (int) h.getAndSetRelease(5) + " " + sI);
        sI = 1;
        log("getAndAdd", "" + (int) h.getAndAdd(5) + " " + sI);
        log("getAndAdd", "" + (int) h.getAndAdd(9) + " " + sI);
        sI = 1;
        log("getAndAddAcquire", "" + (int) h.getAndAddAcquire(5) + " " + sI);
        log("getAndAddAcquire", "" + (int) h.getAndAddAcquire(9) + " " + sI);
        sI = 1;
        log("getAndAddRelease", "" + (int) h.getAndAddRelease(5) + " " + sI);
        log("getAndAddRelease", "" + (int) h.getAndAddRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseOr", "" + (int) h.getAndBitwiseOr(5) + " " + sI);
        log("getAndBitwiseOr", "" + (int) h.getAndBitwiseOr(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseOrRelease", "" + (int) h.getAndBitwiseOrRelease(5) + " " + sI);
        log("getAndBitwiseOrRelease", "" + (int) h.getAndBitwiseOrRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseOrAcquire", "" + (int) h.getAndBitwiseOrAcquire(5) + " " + sI);
        log("getAndBitwiseOrAcquire", "" + (int) h.getAndBitwiseOrAcquire(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseAnd", "" + (int) h.getAndBitwiseAnd(5) + " " + sI);
        log("getAndBitwiseAnd", "" + (int) h.getAndBitwiseAnd(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseAndRelease", "" + (int) h.getAndBitwiseAndRelease(5) + " " + sI);
        log("getAndBitwiseAndRelease", "" + (int) h.getAndBitwiseAndRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseAndAcquire", "" + (int) h.getAndBitwiseAndAcquire(5) + " " + sI);
        log("getAndBitwiseAndAcquire", "" + (int) h.getAndBitwiseAndAcquire(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseXor", "" + (int) h.getAndBitwiseXor(5) + " " + sI);
        log("getAndBitwiseXor", "" + (int) h.getAndBitwiseXor(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseXorRelease", "" + (int) h.getAndBitwiseXorRelease(5) + " " + sI);
        log("getAndBitwiseXorRelease", "" + (int) h.getAndBitwiseXorRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseXorAcquire", "" + (int) h.getAndBitwiseXorAcquire(5) + " " + sI);
        log("getAndBitwiseXorAcquire", "" + (int) h.getAndBitwiseXorAcquire(9) + " " + sI);
    }

    private static void instanceJ(VarHandle h, VarHandleVirtual o) {
        h.set(o, 1L); log("set", "" + o.iJ);
        h.set(o, 5L); log("set", "" + o.iJ);
        h.setVolatile(o, 1L); log("setVolatile", "" + o.iJ);
        h.setVolatile(o, 5L); log("setVolatile", "" + o.iJ);
        h.setRelease(o, 1L); log("setRelease", "" + o.iJ);
        h.setRelease(o, 5L); log("setRelease", "" + o.iJ);
        h.setOpaque(o, 1L); log("setOpaque", "" + o.iJ);
        h.setOpaque(o, 5L); log("setOpaque", "" + o.iJ);
        log("get", "" + (long) h.get(o));
        log("getVolatile", "" + (long) h.getVolatile(o));
        log("getAcquire", "" + (long) h.getAcquire(o));
        log("getOpaque", "" + (long) h.getOpaque(o));
        o.iJ = 1L; log("compareAndSet", "" + h.compareAndSet(o, 5L, 9L) + " " + o.iJ);
        log("compareAndSet", "" + h.compareAndSet(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, 5L, 9L) + " " + o.iJ);
        while (!h.weakCompareAndSetPlain(o, 1L, 9L)) { } log("weakCompareAndSetPlain", "" + o.iJ);
        o.iJ = 1L; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, 5L, 9L) + " " + o.iJ);
        while (!h.weakCompareAndSet(o, 1L, 9L)) { } log("weakCompareAndSet", "" + o.iJ);
        o.iJ = 1L; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, 5L, 9L) + " " + o.iJ);
        while (!h.weakCompareAndSetAcquire(o, 1L, 9L)) { } log("weakCompareAndSetAcquire", "" + o.iJ);
        o.iJ = 1L; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, 5L, 9L) + " " + o.iJ);
        while (!h.weakCompareAndSetRelease(o, 1L, 9L)) { } log("weakCompareAndSetRelease", "" + o.iJ);
        o.iJ = 1L; log("compareAndExchange", "" + (long) h.compareAndExchange(o, 5L, 9L) + " " + o.iJ);
        log("compareAndExchange", "" + (long) h.compareAndExchange(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("compareAndExchangeAcquire", "" + (long) h.compareAndExchangeAcquire(o, 5L, 9L) + " " + o.iJ);
        log("compareAndExchangeAcquire", "" + (long) h.compareAndExchangeAcquire(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("compareAndExchangeRelease", "" + (long) h.compareAndExchangeRelease(o, 5L, 9L) + " " + o.iJ);
        log("compareAndExchangeRelease", "" + (long) h.compareAndExchangeRelease(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("getAndSet", "" + (long) h.getAndSet(o, 5L) + " " + o.iJ);
        o.iJ = 1L; log("getAndSetAcquire", "" + (long) h.getAndSetAcquire(o, 5L) + " " + o.iJ);
        o.iJ = 1L; log("getAndSetRelease", "" + (long) h.getAndSetRelease(o, 5L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndAdd", "" + (long) h.getAndAdd(o, 5L) + " " + o.iJ);
        log("getAndAdd", "" + (long) h.getAndAdd(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndAddAcquire", "" + (long) h.getAndAddAcquire(o, 5L) + " " + o.iJ);
        log("getAndAddAcquire", "" + (long) h.getAndAddAcquire(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndAddRelease", "" + (long) h.getAndAddRelease(o, 5L) + " " + o.iJ);
        log("getAndAddRelease", "" + (long) h.getAndAddRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseOr", "" + (long) h.getAndBitwiseOr(o, 5L) + " " + o.iJ);
        log("getAndBitwiseOr", "" + (long) h.getAndBitwiseOr(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseOrRelease", "" + (long) h.getAndBitwiseOrRelease(o, 5L) + " " + o.iJ);
        log("getAndBitwiseOrRelease", "" + (long) h.getAndBitwiseOrRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseOrAcquire", "" + (long) h.getAndBitwiseOrAcquire(o, 5L) + " " + o.iJ);
        log("getAndBitwiseOrAcquire", "" + (long) h.getAndBitwiseOrAcquire(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseAnd", "" + (long) h.getAndBitwiseAnd(o, 5L) + " " + o.iJ);
        log("getAndBitwiseAnd", "" + (long) h.getAndBitwiseAnd(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseAndRelease", "" + (long) h.getAndBitwiseAndRelease(o, 5L) + " " + o.iJ);
        log("getAndBitwiseAndRelease", "" + (long) h.getAndBitwiseAndRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseAndAcquire", "" + (long) h.getAndBitwiseAndAcquire(o, 5L) + " " + o.iJ);
        log("getAndBitwiseAndAcquire", "" + (long) h.getAndBitwiseAndAcquire(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseXor", "" + (long) h.getAndBitwiseXor(o, 5L) + " " + o.iJ);
        log("getAndBitwiseXor", "" + (long) h.getAndBitwiseXor(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseXorRelease", "" + (long) h.getAndBitwiseXorRelease(o, 5L) + " " + o.iJ);
        log("getAndBitwiseXorRelease", "" + (long) h.getAndBitwiseXorRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseXorAcquire", "" + (long) h.getAndBitwiseXorAcquire(o, 5L) + " " + o.iJ);
        log("getAndBitwiseXorAcquire", "" + (long) h.getAndBitwiseXorAcquire(o, 9L) + " " + o.iJ);
    }

    private static void staticJ(VarHandle h) {
        h.set(1L); log("set", "" + sJ);
        h.set(5L); log("set", "" + sJ);
        h.setVolatile(1L); log("setVolatile", "" + sJ);
        h.setVolatile(5L); log("setVolatile", "" + sJ);
        h.setRelease(1L); log("setRelease", "" + sJ);
        h.setRelease(5L); log("setRelease", "" + sJ);
        h.setOpaque(1L); log("setOpaque", "" + sJ);
        h.setOpaque(5L); log("setOpaque", "" + sJ);
        log("get", "" + (long) h.get());
        log("getVolatile", "" + (long) h.getVolatile());
        log("getAcquire", "" + (long) h.getAcquire());
        log("getOpaque", "" + (long) h.getOpaque());
        sJ = 1L; log("compareAndSet", "" + h.compareAndSet(5L, 9L) + " " + sJ);
        log("compareAndSet", "" + h.compareAndSet(1L, 9L) + " " + sJ);
        sJ = 1L; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(5L, 9L) + " " + sJ);
        while (!h.weakCompareAndSetPlain(1L, 9L)) { } log("weakCompareAndSetPlain", "" + sJ);
        sJ = 1L; log("weakCompareAndSet", "" + h.weakCompareAndSet(5L, 9L) + " " + sJ);
        while (!h.weakCompareAndSet(1L, 9L)) { } log("weakCompareAndSet", "" + sJ);
        sJ = 1L; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(5L, 9L) + " " + sJ);
        while (!h.weakCompareAndSetAcquire(1L, 9L)) { } log("weakCompareAndSetAcquire", "" + sJ);
        sJ = 1L; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(5L, 9L) + " " + sJ);
        while (!h.weakCompareAndSetRelease(1L, 9L)) { } log("weakCompareAndSetRelease", "" + sJ);
        sJ = 1L; log("compareAndExchange", "" + (long) h.compareAndExchange(5L, 9L) + " " + sJ);
        log("compareAndExchange", "" + (long) h.compareAndExchange(1L, 9L) + " " + sJ);
        sJ = 1L; log("compareAndExchangeAcquire", "" + (long) h.compareAndExchangeAcquire(5L, 9L) + " " + sJ);
        log("compareAndExchangeAcquire", "" + (long) h.compareAndExchangeAcquire(1L, 9L) + " " + sJ);
        sJ = 1L; log("compareAndExchangeRelease", "" + (long) h.compareAndExchangeRelease(5L, 9L) + " " + sJ);
        log("compareAndExchangeRelease", "" + (long) h.compareAndExchangeRelease(1L, 9L) + " " + sJ);
        sJ = 1L; log("getAndSet", "" + (long) h.getAndSet(5L) + " " + sJ);
        sJ = 1L; log("getAndSetAcquire", "" + (long) h.getAndSetAcquire(5L) + " " + sJ);
        sJ = 1L; log("getAndSetRelease", "" + (long) h.getAndSetRelease(5L) + " " + sJ);
        sJ = 1L;
        log("getAndAdd", "" + (long) h.getAndAdd(5L) + " " + sJ);
        log("getAndAdd", "" + (long) h.getAndAdd(9L) + " " + sJ);
        sJ = 1L;
        log("getAndAddAcquire", "" + (long) h.getAndAddAcquire(5L) + " " + sJ);
        log("getAndAddAcquire", "" + (long) h.getAndAddAcquire(9L) + " " + sJ);
        sJ = 1L;
        log("getAndAddRelease", "" + (long) h.getAndAddRelease(5L) + " " + sJ);
        log("getAndAddRelease", "" + (long) h.getAndAddRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseOr", "" + (long) h.getAndBitwiseOr(5L) + " " + sJ);
        log("getAndBitwiseOr", "" + (long) h.getAndBitwiseOr(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseOrRelease", "" + (long) h.getAndBitwiseOrRelease(5L) + " " + sJ);
        log("getAndBitwiseOrRelease", "" + (long) h.getAndBitwiseOrRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseOrAcquire", "" + (long) h.getAndBitwiseOrAcquire(5L) + " " + sJ);
        log("getAndBitwiseOrAcquire", "" + (long) h.getAndBitwiseOrAcquire(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseAnd", "" + (long) h.getAndBitwiseAnd(5L) + " " + sJ);
        log("getAndBitwiseAnd", "" + (long) h.getAndBitwiseAnd(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseAndRelease", "" + (long) h.getAndBitwiseAndRelease(5L) + " " + sJ);
        log("getAndBitwiseAndRelease", "" + (long) h.getAndBitwiseAndRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseAndAcquire", "" + (long) h.getAndBitwiseAndAcquire(5L) + " " + sJ);
        log("getAndBitwiseAndAcquire", "" + (long) h.getAndBitwiseAndAcquire(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseXor", "" + (long) h.getAndBitwiseXor(5L) + " " + sJ);
        log("getAndBitwiseXor", "" + (long) h.getAndBitwiseXor(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseXorRelease", "" + (long) h.getAndBitwiseXorRelease(5L) + " " + sJ);
        log("getAndBitwiseXorRelease", "" + (long) h.getAndBitwiseXorRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseXorAcquire", "" + (long) h.getAndBitwiseXorAcquire(5L) + " " + sJ);
        log("getAndBitwiseXorAcquire", "" + (long) h.getAndBitwiseXorAcquire(9L) + " " + sJ);
    }

    private static void instanceZ(VarHandle h, VarHandleVirtual o) {
        h.set(o, true); log("set", "" + o.iZ);
        h.set(o, false); log("set", "" + o.iZ);
        h.setVolatile(o, true); log("setVolatile", "" + o.iZ);
        h.setVolatile(o, false); log("setVolatile", "" + o.iZ);
        h.setRelease(o, true); log("setRelease", "" + o.iZ);
        h.setRelease(o, false); log("setRelease", "" + o.iZ);
        h.setOpaque(o, true); log("setOpaque", "" + o.iZ);
        h.setOpaque(o, false); log("setOpaque", "" + o.iZ);
        log("get", "" + (boolean) h.get(o));
        log("getVolatile", "" + (boolean) h.getVolatile(o));
        log("getAcquire", "" + (boolean) h.getAcquire(o));
        log("getOpaque", "" + (boolean) h.getOpaque(o));
        o.iZ = true; log("compareAndSet", "" + h.compareAndSet(o, false, true) + " " + o.iZ);
        log("compareAndSet", "" + h.compareAndSet(o, true, true) + " " + o.iZ);
        o.iZ = true; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, false, true) + " " + o.iZ);
        while (!h.weakCompareAndSetPlain(o, true, true)) { } log("weakCompareAndSetPlain", "" + o.iZ);
        o.iZ = true; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, false, true) + " " + o.iZ);
        while (!h.weakCompareAndSet(o, true, true)) { } log("weakCompareAndSet", "" + o.iZ);
        o.iZ = true; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, false, true) + " " + o.iZ);
        while (!h.weakCompareAndSetAcquire(o, true, true)) { } log("weakCompareAndSetAcquire", "" + o.iZ);
        o.iZ = true; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, false, true) + " " + o.iZ);
        while (!h.weakCompareAndSetRelease(o, true, true)) { } log("weakCompareAndSetRelease", "" + o.iZ);
        o.iZ = true; log("compareAndExchange", "" + (boolean) h.compareAndExchange(o, false, true) + " " + o.iZ);
        log("compareAndExchange", "" + (boolean) h.compareAndExchange(o, true, true) + " " + o.iZ);
        o.iZ = true; log("compareAndExchangeAcquire", "" + (boolean) h.compareAndExchangeAcquire(o, false, true) + " " + o.iZ);
        log("compareAndExchangeAcquire", "" + (boolean) h.compareAndExchangeAcquire(o, true, true) + " " + o.iZ);
        o.iZ = true; log("compareAndExchangeRelease", "" + (boolean) h.compareAndExchangeRelease(o, false, true) + " " + o.iZ);
        log("compareAndExchangeRelease", "" + (boolean) h.compareAndExchangeRelease(o, true, true) + " " + o.iZ);
        o.iZ = true; log("getAndSet", "" + (boolean) h.getAndSet(o, false) + " " + o.iZ);
        o.iZ = true; log("getAndSetAcquire", "" + (boolean) h.getAndSetAcquire(o, false) + " " + o.iZ);
        o.iZ = true; log("getAndSetRelease", "" + (boolean) h.getAndSetRelease(o, false) + " " + o.iZ);
        o.iZ = true;
        try { h.getAndAdd(o, false); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        o.iZ = true;
        try { h.getAndAddAcquire(o, false); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        o.iZ = true;
        try { h.getAndAddRelease(o, false); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        o.iZ = true;
        log("getAndBitwiseOr", "" + (boolean) h.getAndBitwiseOr(o, false) + " " + o.iZ);
        log("getAndBitwiseOr", "" + (boolean) h.getAndBitwiseOr(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseOrRelease", "" + (boolean) h.getAndBitwiseOrRelease(o, false) + " " + o.iZ);
        log("getAndBitwiseOrRelease", "" + (boolean) h.getAndBitwiseOrRelease(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseOrAcquire", "" + (boolean) h.getAndBitwiseOrAcquire(o, false) + " " + o.iZ);
        log("getAndBitwiseOrAcquire", "" + (boolean) h.getAndBitwiseOrAcquire(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseAnd", "" + (boolean) h.getAndBitwiseAnd(o, false) + " " + o.iZ);
        log("getAndBitwiseAnd", "" + (boolean) h.getAndBitwiseAnd(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseAndRelease", "" + (boolean) h.getAndBitwiseAndRelease(o, false) + " " + o.iZ);
        log("getAndBitwiseAndRelease", "" + (boolean) h.getAndBitwiseAndRelease(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseAndAcquire", "" + (boolean) h.getAndBitwiseAndAcquire(o, false) + " " + o.iZ);
        log("getAndBitwiseAndAcquire", "" + (boolean) h.getAndBitwiseAndAcquire(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseXor", "" + (boolean) h.getAndBitwiseXor(o, false) + " " + o.iZ);
        log("getAndBitwiseXor", "" + (boolean) h.getAndBitwiseXor(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseXorRelease", "" + (boolean) h.getAndBitwiseXorRelease(o, false) + " " + o.iZ);
        log("getAndBitwiseXorRelease", "" + (boolean) h.getAndBitwiseXorRelease(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseXorAcquire", "" + (boolean) h.getAndBitwiseXorAcquire(o, false) + " " + o.iZ);
        log("getAndBitwiseXorAcquire", "" + (boolean) h.getAndBitwiseXorAcquire(o, true) + " " + o.iZ);
    }

    private static void staticZ(VarHandle h) {
        h.set(true); log("set", "" + sZ);
        h.set(false); log("set", "" + sZ);
        h.setVolatile(true); log("setVolatile", "" + sZ);
        h.setVolatile(false); log("setVolatile", "" + sZ);
        h.setRelease(true); log("setRelease", "" + sZ);
        h.setRelease(false); log("setRelease", "" + sZ);
        h.setOpaque(true); log("setOpaque", "" + sZ);
        h.setOpaque(false); log("setOpaque", "" + sZ);
        log("get", "" + (boolean) h.get());
        log("getVolatile", "" + (boolean) h.getVolatile());
        log("getAcquire", "" + (boolean) h.getAcquire());
        log("getOpaque", "" + (boolean) h.getOpaque());
        sZ = true; log("compareAndSet", "" + h.compareAndSet(false, true) + " " + sZ);
        log("compareAndSet", "" + h.compareAndSet(true, true) + " " + sZ);
        sZ = true; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(false, true) + " " + sZ);
        while (!h.weakCompareAndSetPlain(true, true)) { } log("weakCompareAndSetPlain", "" + sZ);
        sZ = true; log("weakCompareAndSet", "" + h.weakCompareAndSet(false, true) + " " + sZ);
        while (!h.weakCompareAndSet(true, true)) { } log("weakCompareAndSet", "" + sZ);
        sZ = true; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(false, true) + " " + sZ);
        while (!h.weakCompareAndSetAcquire(true, true)) { } log("weakCompareAndSetAcquire", "" + sZ);
        sZ = true; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(false, true) + " " + sZ);
        while (!h.weakCompareAndSetRelease(true, true)) { } log("weakCompareAndSetRelease", "" + sZ);
        sZ = true; log("compareAndExchange", "" + (boolean) h.compareAndExchange(false, true) + " " + sZ);
        log("compareAndExchange", "" + (boolean) h.compareAndExchange(true, true) + " " + sZ);
        sZ = true; log("compareAndExchangeAcquire", "" + (boolean) h.compareAndExchangeAcquire(false, true) + " " + sZ);
        log("compareAndExchangeAcquire", "" + (boolean) h.compareAndExchangeAcquire(true, true) + " " + sZ);
        sZ = true; log("compareAndExchangeRelease", "" + (boolean) h.compareAndExchangeRelease(false, true) + " " + sZ);
        log("compareAndExchangeRelease", "" + (boolean) h.compareAndExchangeRelease(true, true) + " " + sZ);
        sZ = true; log("getAndSet", "" + (boolean) h.getAndSet(false) + " " + sZ);
        sZ = true; log("getAndSetAcquire", "" + (boolean) h.getAndSetAcquire(false) + " " + sZ);
        sZ = true; log("getAndSetRelease", "" + (boolean) h.getAndSetRelease(false) + " " + sZ);
        sZ = true;
        try { h.getAndAdd(false); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        sZ = true;
        try { h.getAndAddAcquire(false); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        sZ = true;
        try { h.getAndAddRelease(false); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        sZ = true;
        log("getAndBitwiseOr", "" + (boolean) h.getAndBitwiseOr(false) + " " + sZ);
        log("getAndBitwiseOr", "" + (boolean) h.getAndBitwiseOr(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseOrRelease", "" + (boolean) h.getAndBitwiseOrRelease(false) + " " + sZ);
        log("getAndBitwiseOrRelease", "" + (boolean) h.getAndBitwiseOrRelease(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseOrAcquire", "" + (boolean) h.getAndBitwiseOrAcquire(false) + " " + sZ);
        log("getAndBitwiseOrAcquire", "" + (boolean) h.getAndBitwiseOrAcquire(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseAnd", "" + (boolean) h.getAndBitwiseAnd(false) + " " + sZ);
        log("getAndBitwiseAnd", "" + (boolean) h.getAndBitwiseAnd(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseAndRelease", "" + (boolean) h.getAndBitwiseAndRelease(false) + " " + sZ);
        log("getAndBitwiseAndRelease", "" + (boolean) h.getAndBitwiseAndRelease(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseAndAcquire", "" + (boolean) h.getAndBitwiseAndAcquire(false) + " " + sZ);
        log("getAndBitwiseAndAcquire", "" + (boolean) h.getAndBitwiseAndAcquire(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseXor", "" + (boolean) h.getAndBitwiseXor(false) + " " + sZ);
        log("getAndBitwiseXor", "" + (boolean) h.getAndBitwiseXor(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseXorRelease", "" + (boolean) h.getAndBitwiseXorRelease(false) + " " + sZ);
        log("getAndBitwiseXorRelease", "" + (boolean) h.getAndBitwiseXorRelease(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseXorAcquire", "" + (boolean) h.getAndBitwiseXorAcquire(false) + " " + sZ);
        log("getAndBitwiseXorAcquire", "" + (boolean) h.getAndBitwiseXorAcquire(true) + " " + sZ);
    }

    private static void instanceB(VarHandle h, VarHandleVirtual o) {
        h.set(o, (byte) 127); log("set", "" + o.iB);
        h.set(o, (byte) 5); log("set", "" + o.iB);
        h.setVolatile(o, (byte) 127); log("setVolatile", "" + o.iB);
        h.setVolatile(o, (byte) 5); log("setVolatile", "" + o.iB);
        h.setRelease(o, (byte) 127); log("setRelease", "" + o.iB);
        h.setRelease(o, (byte) 5); log("setRelease", "" + o.iB);
        h.setOpaque(o, (byte) 127); log("setOpaque", "" + o.iB);
        h.setOpaque(o, (byte) 5); log("setOpaque", "" + o.iB);
        log("get", "" + (byte) h.get(o));
        log("getVolatile", "" + (byte) h.getVolatile(o));
        log("getAcquire", "" + (byte) h.getAcquire(o));
        log("getOpaque", "" + (byte) h.getOpaque(o));
        o.iB = (byte) 127; log("compareAndSet", "" + h.compareAndSet(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndSet", "" + h.compareAndSet(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!h.weakCompareAndSetPlain(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSetPlain", "" + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!h.weakCompareAndSet(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSet", "" + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!h.weakCompareAndSetAcquire(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSetAcquire", "" + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!h.weakCompareAndSetRelease(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSetRelease", "" + o.iB);
        o.iB = (byte) 127; log("compareAndExchange", "" + (byte) h.compareAndExchange(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndExchange", "" + (byte) h.compareAndExchange(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("compareAndExchangeAcquire", "" + (byte) h.compareAndExchangeAcquire(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndExchangeAcquire", "" + (byte) h.compareAndExchangeAcquire(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("compareAndExchangeRelease", "" + (byte) h.compareAndExchangeRelease(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndExchangeRelease", "" + (byte) h.compareAndExchangeRelease(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("getAndSet", "" + (byte) h.getAndSet(o, (byte) 5) + " " + o.iB);
        o.iB = (byte) 127; log("getAndSetAcquire", "" + (byte) h.getAndSetAcquire(o, (byte) 5) + " " + o.iB);
        o.iB = (byte) 127; log("getAndSetRelease", "" + (byte) h.getAndSetRelease(o, (byte) 5) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndAdd", "" + (byte) h.getAndAdd(o, (byte) 5) + " " + o.iB);
        log("getAndAdd", "" + (byte) h.getAndAdd(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndAddAcquire", "" + (byte) h.getAndAddAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndAddAcquire", "" + (byte) h.getAndAddAcquire(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndAddRelease", "" + (byte) h.getAndAddRelease(o, (byte) 5) + " " + o.iB);
        log("getAndAddRelease", "" + (byte) h.getAndAddRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseOr", "" + (byte) h.getAndBitwiseOr(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseOr", "" + (byte) h.getAndBitwiseOr(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseOrRelease", "" + (byte) h.getAndBitwiseOrRelease(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseOrRelease", "" + (byte) h.getAndBitwiseOrRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseOrAcquire", "" + (byte) h.getAndBitwiseOrAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseOrAcquire", "" + (byte) h.getAndBitwiseOrAcquire(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseAnd", "" + (byte) h.getAndBitwiseAnd(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseAnd", "" + (byte) h.getAndBitwiseAnd(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseAndRelease", "" + (byte) h.getAndBitwiseAndRelease(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseAndRelease", "" + (byte) h.getAndBitwiseAndRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseAndAcquire", "" + (byte) h.getAndBitwiseAndAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseAndAcquire", "" + (byte) h.getAndBitwiseAndAcquire(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseXor", "" + (byte) h.getAndBitwiseXor(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseXor", "" + (byte) h.getAndBitwiseXor(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseXorRelease", "" + (byte) h.getAndBitwiseXorRelease(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseXorRelease", "" + (byte) h.getAndBitwiseXorRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseXorAcquire", "" + (byte) h.getAndBitwiseXorAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseXorAcquire", "" + (byte) h.getAndBitwiseXorAcquire(o, (byte) -9) + " " + o.iB);
    }

    private static void staticB(VarHandle h) {
        h.set((byte) 127); log("set", "" + sB);
        h.set((byte) 5); log("set", "" + sB);
        h.setVolatile((byte) 127); log("setVolatile", "" + sB);
        h.setVolatile((byte) 5); log("setVolatile", "" + sB);
        h.setRelease((byte) 127); log("setRelease", "" + sB);
        h.setRelease((byte) 5); log("setRelease", "" + sB);
        h.setOpaque((byte) 127); log("setOpaque", "" + sB);
        h.setOpaque((byte) 5); log("setOpaque", "" + sB);
        log("get", "" + (byte) h.get());
        log("getVolatile", "" + (byte) h.getVolatile());
        log("getAcquire", "" + (byte) h.getAcquire());
        log("getOpaque", "" + (byte) h.getOpaque());
        sB = (byte) 127; log("compareAndSet", "" + h.compareAndSet((byte) 5, (byte) -9) + " " + sB);
        log("compareAndSet", "" + h.compareAndSet((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain((byte) 5, (byte) -9) + " " + sB);
        while (!h.weakCompareAndSetPlain((byte) 127, (byte) -9)) { } log("weakCompareAndSetPlain", "" + sB);
        sB = (byte) 127; log("weakCompareAndSet", "" + h.weakCompareAndSet((byte) 5, (byte) -9) + " " + sB);
        while (!h.weakCompareAndSet((byte) 127, (byte) -9)) { } log("weakCompareAndSet", "" + sB);
        sB = (byte) 127; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire((byte) 5, (byte) -9) + " " + sB);
        while (!h.weakCompareAndSetAcquire((byte) 127, (byte) -9)) { } log("weakCompareAndSetAcquire", "" + sB);
        sB = (byte) 127; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease((byte) 5, (byte) -9) + " " + sB);
        while (!h.weakCompareAndSetRelease((byte) 127, (byte) -9)) { } log("weakCompareAndSetRelease", "" + sB);
        sB = (byte) 127; log("compareAndExchange", "" + (byte) h.compareAndExchange((byte) 5, (byte) -9) + " " + sB);
        log("compareAndExchange", "" + (byte) h.compareAndExchange((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("compareAndExchangeAcquire", "" + (byte) h.compareAndExchangeAcquire((byte) 5, (byte) -9) + " " + sB);
        log("compareAndExchangeAcquire", "" + (byte) h.compareAndExchangeAcquire((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("compareAndExchangeRelease", "" + (byte) h.compareAndExchangeRelease((byte) 5, (byte) -9) + " " + sB);
        log("compareAndExchangeRelease", "" + (byte) h.compareAndExchangeRelease((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("getAndSet", "" + (byte) h.getAndSet((byte) 5) + " " + sB);
        sB = (byte) 127; log("getAndSetAcquire", "" + (byte) h.getAndSetAcquire((byte) 5) + " " + sB);
        sB = (byte) 127; log("getAndSetRelease", "" + (byte) h.getAndSetRelease((byte) 5) + " " + sB);
        sB = (byte) 127;
        log("getAndAdd", "" + (byte) h.getAndAdd((byte) 5) + " " + sB);
        log("getAndAdd", "" + (byte) h.getAndAdd((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndAddAcquire", "" + (byte) h.getAndAddAcquire((byte) 5) + " " + sB);
        log("getAndAddAcquire", "" + (byte) h.getAndAddAcquire((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndAddRelease", "" + (byte) h.getAndAddRelease((byte) 5) + " " + sB);
        log("getAndAddRelease", "" + (byte) h.getAndAddRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseOr", "" + (byte) h.getAndBitwiseOr((byte) 5) + " " + sB);
        log("getAndBitwiseOr", "" + (byte) h.getAndBitwiseOr((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseOrRelease", "" + (byte) h.getAndBitwiseOrRelease((byte) 5) + " " + sB);
        log("getAndBitwiseOrRelease", "" + (byte) h.getAndBitwiseOrRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseOrAcquire", "" + (byte) h.getAndBitwiseOrAcquire((byte) 5) + " " + sB);
        log("getAndBitwiseOrAcquire", "" + (byte) h.getAndBitwiseOrAcquire((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseAnd", "" + (byte) h.getAndBitwiseAnd((byte) 5) + " " + sB);
        log("getAndBitwiseAnd", "" + (byte) h.getAndBitwiseAnd((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseAndRelease", "" + (byte) h.getAndBitwiseAndRelease((byte) 5) + " " + sB);
        log("getAndBitwiseAndRelease", "" + (byte) h.getAndBitwiseAndRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseAndAcquire", "" + (byte) h.getAndBitwiseAndAcquire((byte) 5) + " " + sB);
        log("getAndBitwiseAndAcquire", "" + (byte) h.getAndBitwiseAndAcquire((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseXor", "" + (byte) h.getAndBitwiseXor((byte) 5) + " " + sB);
        log("getAndBitwiseXor", "" + (byte) h.getAndBitwiseXor((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseXorRelease", "" + (byte) h.getAndBitwiseXorRelease((byte) 5) + " " + sB);
        log("getAndBitwiseXorRelease", "" + (byte) h.getAndBitwiseXorRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseXorAcquire", "" + (byte) h.getAndBitwiseXorAcquire((byte) 5) + " " + sB);
        log("getAndBitwiseXorAcquire", "" + (byte) h.getAndBitwiseXorAcquire((byte) -9) + " " + sB);
    }

    private static void instanceC(VarHandle h, VarHandleVirtual o) {
        h.set(o, (char) 65535); log("set", "" + o.iC);
        h.set(o, (char) 5); log("set", "" + o.iC);
        h.setVolatile(o, (char) 65535); log("setVolatile", "" + o.iC);
        h.setVolatile(o, (char) 5); log("setVolatile", "" + o.iC);
        h.setRelease(o, (char) 65535); log("setRelease", "" + o.iC);
        h.setRelease(o, (char) 5); log("setRelease", "" + o.iC);
        h.setOpaque(o, (char) 65535); log("setOpaque", "" + o.iC);
        h.setOpaque(o, (char) 5); log("setOpaque", "" + o.iC);
        log("get", "" + (char) h.get(o));
        log("getVolatile", "" + (char) h.getVolatile(o));
        log("getAcquire", "" + (char) h.getAcquire(o));
        log("getOpaque", "" + (char) h.getOpaque(o));
        o.iC = (char) 65535; log("compareAndSet", "" + h.compareAndSet(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndSet", "" + h.compareAndSet(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, (char) 5, (char) 9) + " " + o.iC);
        while (!h.weakCompareAndSetPlain(o, (char) 65535, (char) 9)) { } log("weakCompareAndSetPlain", "" + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, (char) 5, (char) 9) + " " + o.iC);
        while (!h.weakCompareAndSet(o, (char) 65535, (char) 9)) { } log("weakCompareAndSet", "" + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, (char) 5, (char) 9) + " " + o.iC);
        while (!h.weakCompareAndSetAcquire(o, (char) 65535, (char) 9)) { } log("weakCompareAndSetAcquire", "" + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, (char) 5, (char) 9) + " " + o.iC);
        while (!h.weakCompareAndSetRelease(o, (char) 65535, (char) 9)) { } log("weakCompareAndSetRelease", "" + o.iC);
        o.iC = (char) 65535; log("compareAndExchange", "" + (char) h.compareAndExchange(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndExchange", "" + (char) h.compareAndExchange(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("compareAndExchangeAcquire", "" + (char) h.compareAndExchangeAcquire(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndExchangeAcquire", "" + (char) h.compareAndExchangeAcquire(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("compareAndExchangeRelease", "" + (char) h.compareAndExchangeRelease(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndExchangeRelease", "" + (char) h.compareAndExchangeRelease(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("getAndSet", "" + (char) h.getAndSet(o, (char) 5) + " " + o.iC);
        o.iC = (char) 65535; log("getAndSetAcquire", "" + (char) h.getAndSetAcquire(o, (char) 5) + " " + o.iC);
        o.iC = (char) 65535; log("getAndSetRelease", "" + (char) h.getAndSetRelease(o, (char) 5) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndAdd", "" + (char) h.getAndAdd(o, (char) 5) + " " + o.iC);
        log("getAndAdd", "" + (char) h.getAndAdd(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndAddAcquire", "" + (char) h.getAndAddAcquire(o, (char) 5) + " " + o.iC);
        log("getAndAddAcquire", "" + (char) h.getAndAddAcquire(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndAddRelease", "" + (char) h.getAndAddRelease(o, (char) 5) + " " + o.iC);
        log("getAndAddRelease", "" + (char) h.getAndAddRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseOr", "" + (char) h.getAndBitwiseOr(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseOr", "" + (char) h.getAndBitwiseOr(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseOrRelease", "" + (char) h.getAndBitwiseOrRelease(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseOrRelease", "" + (char) h.getAndBitwiseOrRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseOrAcquire", "" + (char) h.getAndBitwiseOrAcquire(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseOrAcquire", "" + (char) h.getAndBitwiseOrAcquire(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseAnd", "" + (char) h.getAndBitwiseAnd(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseAnd", "" + (char) h.getAndBitwiseAnd(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseAndRelease", "" + (char) h.getAndBitwiseAndRelease(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseAndRelease", "" + (char) h.getAndBitwiseAndRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseAndAcquire", "" + (char) h.getAndBitwiseAndAcquire(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseAndAcquire", "" + (char) h.getAndBitwiseAndAcquire(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseXor", "" + (char) h.getAndBitwiseXor(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseXor", "" + (char) h.getAndBitwiseXor(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseXorRelease", "" + (char) h.getAndBitwiseXorRelease(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseXorRelease", "" + (char) h.getAndBitwiseXorRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseXorAcquire", "" + (char) h.getAndBitwiseXorAcquire(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseXorAcquire", "" + (char) h.getAndBitwiseXorAcquire(o, (char) 9) + " " + o.iC);
    }

    private static void staticC(VarHandle h) {
        h.set((char) 65535); log("set", "" + sC);
        h.set((char) 5); log("set", "" + sC);
        h.setVolatile((char) 65535); log("setVolatile", "" + sC);
        h.setVolatile((char) 5); log("setVolatile", "" + sC);
        h.setRelease((char) 65535); log("setRelease", "" + sC);
        h.setRelease((char) 5); log("setRelease", "" + sC);
        h.setOpaque((char) 65535); log("setOpaque", "" + sC);
        h.setOpaque((char) 5); log("setOpaque", "" + sC);
        log("get", "" + (char) h.get());
        log("getVolatile", "" + (char) h.getVolatile());
        log("getAcquire", "" + (char) h.getAcquire());
        log("getOpaque", "" + (char) h.getOpaque());
        sC = (char) 65535; log("compareAndSet", "" + h.compareAndSet((char) 5, (char) 9) + " " + sC);
        log("compareAndSet", "" + h.compareAndSet((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain((char) 5, (char) 9) + " " + sC);
        while (!h.weakCompareAndSetPlain((char) 65535, (char) 9)) { } log("weakCompareAndSetPlain", "" + sC);
        sC = (char) 65535; log("weakCompareAndSet", "" + h.weakCompareAndSet((char) 5, (char) 9) + " " + sC);
        while (!h.weakCompareAndSet((char) 65535, (char) 9)) { } log("weakCompareAndSet", "" + sC);
        sC = (char) 65535; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire((char) 5, (char) 9) + " " + sC);
        while (!h.weakCompareAndSetAcquire((char) 65535, (char) 9)) { } log("weakCompareAndSetAcquire", "" + sC);
        sC = (char) 65535; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease((char) 5, (char) 9) + " " + sC);
        while (!h.weakCompareAndSetRelease((char) 65535, (char) 9)) { } log("weakCompareAndSetRelease", "" + sC);
        sC = (char) 65535; log("compareAndExchange", "" + (char) h.compareAndExchange((char) 5, (char) 9) + " " + sC);
        log("compareAndExchange", "" + (char) h.compareAndExchange((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("compareAndExchangeAcquire", "" + (char) h.compareAndExchangeAcquire((char) 5, (char) 9) + " " + sC);
        log("compareAndExchangeAcquire", "" + (char) h.compareAndExchangeAcquire((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("compareAndExchangeRelease", "" + (char) h.compareAndExchangeRelease((char) 5, (char) 9) + " " + sC);
        log("compareAndExchangeRelease", "" + (char) h.compareAndExchangeRelease((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("getAndSet", "" + (char) h.getAndSet((char) 5) + " " + sC);
        sC = (char) 65535; log("getAndSetAcquire", "" + (char) h.getAndSetAcquire((char) 5) + " " + sC);
        sC = (char) 65535; log("getAndSetRelease", "" + (char) h.getAndSetRelease((char) 5) + " " + sC);
        sC = (char) 65535;
        log("getAndAdd", "" + (char) h.getAndAdd((char) 5) + " " + sC);
        log("getAndAdd", "" + (char) h.getAndAdd((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndAddAcquire", "" + (char) h.getAndAddAcquire((char) 5) + " " + sC);
        log("getAndAddAcquire", "" + (char) h.getAndAddAcquire((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndAddRelease", "" + (char) h.getAndAddRelease((char) 5) + " " + sC);
        log("getAndAddRelease", "" + (char) h.getAndAddRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseOr", "" + (char) h.getAndBitwiseOr((char) 5) + " " + sC);
        log("getAndBitwiseOr", "" + (char) h.getAndBitwiseOr((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseOrRelease", "" + (char) h.getAndBitwiseOrRelease((char) 5) + " " + sC);
        log("getAndBitwiseOrRelease", "" + (char) h.getAndBitwiseOrRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseOrAcquire", "" + (char) h.getAndBitwiseOrAcquire((char) 5) + " " + sC);
        log("getAndBitwiseOrAcquire", "" + (char) h.getAndBitwiseOrAcquire((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseAnd", "" + (char) h.getAndBitwiseAnd((char) 5) + " " + sC);
        log("getAndBitwiseAnd", "" + (char) h.getAndBitwiseAnd((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseAndRelease", "" + (char) h.getAndBitwiseAndRelease((char) 5) + " " + sC);
        log("getAndBitwiseAndRelease", "" + (char) h.getAndBitwiseAndRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseAndAcquire", "" + (char) h.getAndBitwiseAndAcquire((char) 5) + " " + sC);
        log("getAndBitwiseAndAcquire", "" + (char) h.getAndBitwiseAndAcquire((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseXor", "" + (char) h.getAndBitwiseXor((char) 5) + " " + sC);
        log("getAndBitwiseXor", "" + (char) h.getAndBitwiseXor((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseXorRelease", "" + (char) h.getAndBitwiseXorRelease((char) 5) + " " + sC);
        log("getAndBitwiseXorRelease", "" + (char) h.getAndBitwiseXorRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseXorAcquire", "" + (char) h.getAndBitwiseXorAcquire((char) 5) + " " + sC);
        log("getAndBitwiseXorAcquire", "" + (char) h.getAndBitwiseXorAcquire((char) 9) + " " + sC);
    }

    private static void instanceS(VarHandle h, VarHandleVirtual o) {
        h.set(o, (short) 32767); log("set", "" + o.iS);
        h.set(o, (short) 5); log("set", "" + o.iS);
        h.setVolatile(o, (short) 32767); log("setVolatile", "" + o.iS);
        h.setVolatile(o, (short) 5); log("setVolatile", "" + o.iS);
        h.setRelease(o, (short) 32767); log("setRelease", "" + o.iS);
        h.setRelease(o, (short) 5); log("setRelease", "" + o.iS);
        h.setOpaque(o, (short) 32767); log("setOpaque", "" + o.iS);
        h.setOpaque(o, (short) 5); log("setOpaque", "" + o.iS);
        log("get", "" + (short) h.get(o));
        log("getVolatile", "" + (short) h.getVolatile(o));
        log("getAcquire", "" + (short) h.getAcquire(o));
        log("getOpaque", "" + (short) h.getOpaque(o));
        o.iS = (short) 32767; log("compareAndSet", "" + h.compareAndSet(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndSet", "" + h.compareAndSet(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, (short) 5, (short) -9) + " " + o.iS);
        while (!h.weakCompareAndSetPlain(o, (short) 32767, (short) -9)) { } log("weakCompareAndSetPlain", "" + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, (short) 5, (short) -9) + " " + o.iS);
        while (!h.weakCompareAndSet(o, (short) 32767, (short) -9)) { } log("weakCompareAndSet", "" + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, (short) 5, (short) -9) + " " + o.iS);
        while (!h.weakCompareAndSetAcquire(o, (short) 32767, (short) -9)) { } log("weakCompareAndSetAcquire", "" + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, (short) 5, (short) -9) + " " + o.iS);
        while (!h.weakCompareAndSetRelease(o, (short) 32767, (short) -9)) { } log("weakCompareAndSetRelease", "" + o.iS);
        o.iS = (short) 32767; log("compareAndExchange", "" + (short) h.compareAndExchange(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndExchange", "" + (short) h.compareAndExchange(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("compareAndExchangeAcquire", "" + (short) h.compareAndExchangeAcquire(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndExchangeAcquire", "" + (short) h.compareAndExchangeAcquire(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("compareAndExchangeRelease", "" + (short) h.compareAndExchangeRelease(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndExchangeRelease", "" + (short) h.compareAndExchangeRelease(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("getAndSet", "" + (short) h.getAndSet(o, (short) 5) + " " + o.iS);
        o.iS = (short) 32767; log("getAndSetAcquire", "" + (short) h.getAndSetAcquire(o, (short) 5) + " " + o.iS);
        o.iS = (short) 32767; log("getAndSetRelease", "" + (short) h.getAndSetRelease(o, (short) 5) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndAdd", "" + (short) h.getAndAdd(o, (short) 5) + " " + o.iS);
        log("getAndAdd", "" + (short) h.getAndAdd(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndAddAcquire", "" + (short) h.getAndAddAcquire(o, (short) 5) + " " + o.iS);
        log("getAndAddAcquire", "" + (short) h.getAndAddAcquire(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndAddRelease", "" + (short) h.getAndAddRelease(o, (short) 5) + " " + o.iS);
        log("getAndAddRelease", "" + (short) h.getAndAddRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseOr", "" + (short) h.getAndBitwiseOr(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseOr", "" + (short) h.getAndBitwiseOr(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseOrRelease", "" + (short) h.getAndBitwiseOrRelease(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseOrRelease", "" + (short) h.getAndBitwiseOrRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseOrAcquire", "" + (short) h.getAndBitwiseOrAcquire(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseOrAcquire", "" + (short) h.getAndBitwiseOrAcquire(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseAnd", "" + (short) h.getAndBitwiseAnd(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseAnd", "" + (short) h.getAndBitwiseAnd(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseAndRelease", "" + (short) h.getAndBitwiseAndRelease(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseAndRelease", "" + (short) h.getAndBitwiseAndRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseAndAcquire", "" + (short) h.getAndBitwiseAndAcquire(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseAndAcquire", "" + (short) h.getAndBitwiseAndAcquire(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseXor", "" + (short) h.getAndBitwiseXor(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseXor", "" + (short) h.getAndBitwiseXor(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseXorRelease", "" + (short) h.getAndBitwiseXorRelease(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseXorRelease", "" + (short) h.getAndBitwiseXorRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseXorAcquire", "" + (short) h.getAndBitwiseXorAcquire(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseXorAcquire", "" + (short) h.getAndBitwiseXorAcquire(o, (short) -9) + " " + o.iS);
    }

    private static void staticS(VarHandle h) {
        h.set((short) 32767); log("set", "" + sS);
        h.set((short) 5); log("set", "" + sS);
        h.setVolatile((short) 32767); log("setVolatile", "" + sS);
        h.setVolatile((short) 5); log("setVolatile", "" + sS);
        h.setRelease((short) 32767); log("setRelease", "" + sS);
        h.setRelease((short) 5); log("setRelease", "" + sS);
        h.setOpaque((short) 32767); log("setOpaque", "" + sS);
        h.setOpaque((short) 5); log("setOpaque", "" + sS);
        log("get", "" + (short) h.get());
        log("getVolatile", "" + (short) h.getVolatile());
        log("getAcquire", "" + (short) h.getAcquire());
        log("getOpaque", "" + (short) h.getOpaque());
        sS = (short) 32767; log("compareAndSet", "" + h.compareAndSet((short) 5, (short) -9) + " " + sS);
        log("compareAndSet", "" + h.compareAndSet((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain((short) 5, (short) -9) + " " + sS);
        while (!h.weakCompareAndSetPlain((short) 32767, (short) -9)) { } log("weakCompareAndSetPlain", "" + sS);
        sS = (short) 32767; log("weakCompareAndSet", "" + h.weakCompareAndSet((short) 5, (short) -9) + " " + sS);
        while (!h.weakCompareAndSet((short) 32767, (short) -9)) { } log("weakCompareAndSet", "" + sS);
        sS = (short) 32767; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire((short) 5, (short) -9) + " " + sS);
        while (!h.weakCompareAndSetAcquire((short) 32767, (short) -9)) { } log("weakCompareAndSetAcquire", "" + sS);
        sS = (short) 32767; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease((short) 5, (short) -9) + " " + sS);
        while (!h.weakCompareAndSetRelease((short) 32767, (short) -9)) { } log("weakCompareAndSetRelease", "" + sS);
        sS = (short) 32767; log("compareAndExchange", "" + (short) h.compareAndExchange((short) 5, (short) -9) + " " + sS);
        log("compareAndExchange", "" + (short) h.compareAndExchange((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("compareAndExchangeAcquire", "" + (short) h.compareAndExchangeAcquire((short) 5, (short) -9) + " " + sS);
        log("compareAndExchangeAcquire", "" + (short) h.compareAndExchangeAcquire((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("compareAndExchangeRelease", "" + (short) h.compareAndExchangeRelease((short) 5, (short) -9) + " " + sS);
        log("compareAndExchangeRelease", "" + (short) h.compareAndExchangeRelease((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("getAndSet", "" + (short) h.getAndSet((short) 5) + " " + sS);
        sS = (short) 32767; log("getAndSetAcquire", "" + (short) h.getAndSetAcquire((short) 5) + " " + sS);
        sS = (short) 32767; log("getAndSetRelease", "" + (short) h.getAndSetRelease((short) 5) + " " + sS);
        sS = (short) 32767;
        log("getAndAdd", "" + (short) h.getAndAdd((short) 5) + " " + sS);
        log("getAndAdd", "" + (short) h.getAndAdd((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndAddAcquire", "" + (short) h.getAndAddAcquire((short) 5) + " " + sS);
        log("getAndAddAcquire", "" + (short) h.getAndAddAcquire((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndAddRelease", "" + (short) h.getAndAddRelease((short) 5) + " " + sS);
        log("getAndAddRelease", "" + (short) h.getAndAddRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseOr", "" + (short) h.getAndBitwiseOr((short) 5) + " " + sS);
        log("getAndBitwiseOr", "" + (short) h.getAndBitwiseOr((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseOrRelease", "" + (short) h.getAndBitwiseOrRelease((short) 5) + " " + sS);
        log("getAndBitwiseOrRelease", "" + (short) h.getAndBitwiseOrRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseOrAcquire", "" + (short) h.getAndBitwiseOrAcquire((short) 5) + " " + sS);
        log("getAndBitwiseOrAcquire", "" + (short) h.getAndBitwiseOrAcquire((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseAnd", "" + (short) h.getAndBitwiseAnd((short) 5) + " " + sS);
        log("getAndBitwiseAnd", "" + (short) h.getAndBitwiseAnd((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseAndRelease", "" + (short) h.getAndBitwiseAndRelease((short) 5) + " " + sS);
        log("getAndBitwiseAndRelease", "" + (short) h.getAndBitwiseAndRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseAndAcquire", "" + (short) h.getAndBitwiseAndAcquire((short) 5) + " " + sS);
        log("getAndBitwiseAndAcquire", "" + (short) h.getAndBitwiseAndAcquire((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseXor", "" + (short) h.getAndBitwiseXor((short) 5) + " " + sS);
        log("getAndBitwiseXor", "" + (short) h.getAndBitwiseXor((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseXorRelease", "" + (short) h.getAndBitwiseXorRelease((short) 5) + " " + sS);
        log("getAndBitwiseXorRelease", "" + (short) h.getAndBitwiseXorRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseXorAcquire", "" + (short) h.getAndBitwiseXorAcquire((short) 5) + " " + sS);
        log("getAndBitwiseXorAcquire", "" + (short) h.getAndBitwiseXorAcquire((short) -9) + " " + sS);
    }

    private static void instanceF(VarHandle h, VarHandleVirtual o) {
        h.set(o, -0.0f); log("set", "" + o.iF);
        h.set(o, 5.5f); log("set", "" + o.iF);
        h.setVolatile(o, -0.0f); log("setVolatile", "" + o.iF);
        h.setVolatile(o, 5.5f); log("setVolatile", "" + o.iF);
        h.setRelease(o, -0.0f); log("setRelease", "" + o.iF);
        h.setRelease(o, 5.5f); log("setRelease", "" + o.iF);
        h.setOpaque(o, -0.0f); log("setOpaque", "" + o.iF);
        h.setOpaque(o, 5.5f); log("setOpaque", "" + o.iF);
        log("get", "" + (float) h.get(o));
        log("getVolatile", "" + (float) h.getVolatile(o));
        log("getAcquire", "" + (float) h.getAcquire(o));
        log("getOpaque", "" + (float) h.getOpaque(o));
        o.iF = -0.0f; log("compareAndSet", "" + h.compareAndSet(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndSet", "" + h.compareAndSet(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!h.weakCompareAndSetPlain(o, -0.0f, Float.NaN)) { } log("weakCompareAndSetPlain", "" + o.iF);
        o.iF = -0.0f; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!h.weakCompareAndSet(o, -0.0f, Float.NaN)) { } log("weakCompareAndSet", "" + o.iF);
        o.iF = -0.0f; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!h.weakCompareAndSetAcquire(o, -0.0f, Float.NaN)) { } log("weakCompareAndSetAcquire", "" + o.iF);
        o.iF = -0.0f; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!h.weakCompareAndSetRelease(o, -0.0f, Float.NaN)) { } log("weakCompareAndSetRelease", "" + o.iF);
        o.iF = -0.0f; log("compareAndExchange", "" + (float) h.compareAndExchange(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndExchange", "" + (float) h.compareAndExchange(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("compareAndExchangeAcquire", "" + (float) h.compareAndExchangeAcquire(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndExchangeAcquire", "" + (float) h.compareAndExchangeAcquire(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("compareAndExchangeRelease", "" + (float) h.compareAndExchangeRelease(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndExchangeRelease", "" + (float) h.compareAndExchangeRelease(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("getAndSet", "" + (float) h.getAndSet(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f; log("getAndSetAcquire", "" + (float) h.getAndSetAcquire(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f; log("getAndSetRelease", "" + (float) h.getAndSetRelease(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        log("getAndAdd", "" + (float) h.getAndAdd(o, 5.5f) + " " + o.iF);
        log("getAndAdd", "" + (float) h.getAndAdd(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        log("getAndAddAcquire", "" + (float) h.getAndAddAcquire(o, 5.5f) + " " + o.iF);
        log("getAndAddAcquire", "" + (float) h.getAndAddAcquire(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        log("getAndAddRelease", "" + (float) h.getAndAddRelease(o, 5.5f) + " " + o.iF);
        log("getAndAddRelease", "" + (float) h.getAndAddRelease(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        try { h.getAndBitwiseOr(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseOrRelease(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseOrAcquire(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseAnd(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseAndRelease(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseAndAcquire(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseXor(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseXorRelease(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        o.iF = -0.0f;
        try { h.getAndBitwiseXorAcquire(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void staticF(VarHandle h) {
        h.set(-0.0f); log("set", "" + sF);
        h.set(5.5f); log("set", "" + sF);
        h.setVolatile(-0.0f); log("setVolatile", "" + sF);
        h.setVolatile(5.5f); log("setVolatile", "" + sF);
        h.setRelease(-0.0f); log("setRelease", "" + sF);
        h.setRelease(5.5f); log("setRelease", "" + sF);
        h.setOpaque(-0.0f); log("setOpaque", "" + sF);
        h.setOpaque(5.5f); log("setOpaque", "" + sF);
        log("get", "" + (float) h.get());
        log("getVolatile", "" + (float) h.getVolatile());
        log("getAcquire", "" + (float) h.getAcquire());
        log("getOpaque", "" + (float) h.getOpaque());
        sF = -0.0f; log("compareAndSet", "" + h.compareAndSet(5.5f, Float.NaN) + " " + sF);
        log("compareAndSet", "" + h.compareAndSet(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(5.5f, Float.NaN) + " " + sF);
        while (!h.weakCompareAndSetPlain(-0.0f, Float.NaN)) { } log("weakCompareAndSetPlain", "" + sF);
        sF = -0.0f; log("weakCompareAndSet", "" + h.weakCompareAndSet(5.5f, Float.NaN) + " " + sF);
        while (!h.weakCompareAndSet(-0.0f, Float.NaN)) { } log("weakCompareAndSet", "" + sF);
        sF = -0.0f; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(5.5f, Float.NaN) + " " + sF);
        while (!h.weakCompareAndSetAcquire(-0.0f, Float.NaN)) { } log("weakCompareAndSetAcquire", "" + sF);
        sF = -0.0f; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(5.5f, Float.NaN) + " " + sF);
        while (!h.weakCompareAndSetRelease(-0.0f, Float.NaN)) { } log("weakCompareAndSetRelease", "" + sF);
        sF = -0.0f; log("compareAndExchange", "" + (float) h.compareAndExchange(5.5f, Float.NaN) + " " + sF);
        log("compareAndExchange", "" + (float) h.compareAndExchange(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("compareAndExchangeAcquire", "" + (float) h.compareAndExchangeAcquire(5.5f, Float.NaN) + " " + sF);
        log("compareAndExchangeAcquire", "" + (float) h.compareAndExchangeAcquire(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("compareAndExchangeRelease", "" + (float) h.compareAndExchangeRelease(5.5f, Float.NaN) + " " + sF);
        log("compareAndExchangeRelease", "" + (float) h.compareAndExchangeRelease(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("getAndSet", "" + (float) h.getAndSet(5.5f) + " " + sF);
        sF = -0.0f; log("getAndSetAcquire", "" + (float) h.getAndSetAcquire(5.5f) + " " + sF);
        sF = -0.0f; log("getAndSetRelease", "" + (float) h.getAndSetRelease(5.5f) + " " + sF);
        sF = -0.0f;
        log("getAndAdd", "" + (float) h.getAndAdd(5.5f) + " " + sF);
        log("getAndAdd", "" + (float) h.getAndAdd(5.5f) + " " + sF);
        sF = -0.0f;
        log("getAndAddAcquire", "" + (float) h.getAndAddAcquire(5.5f) + " " + sF);
        log("getAndAddAcquire", "" + (float) h.getAndAddAcquire(5.5f) + " " + sF);
        sF = -0.0f;
        log("getAndAddRelease", "" + (float) h.getAndAddRelease(5.5f) + " " + sF);
        log("getAndAddRelease", "" + (float) h.getAndAddRelease(5.5f) + " " + sF);
        sF = -0.0f;
        try { h.getAndBitwiseOr(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseOrRelease(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseOrAcquire(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseAnd(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseAndRelease(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseAndAcquire(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseXor(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseXorRelease(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        sF = -0.0f;
        try { h.getAndBitwiseXorAcquire(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void instanceD(VarHandle h, VarHandleVirtual o) {
        h.set(o, 0.0); log("set", "" + o.iD);
        h.set(o, 5.5); log("set", "" + o.iD);
        h.setVolatile(o, 0.0); log("setVolatile", "" + o.iD);
        h.setVolatile(o, 5.5); log("setVolatile", "" + o.iD);
        h.setRelease(o, 0.0); log("setRelease", "" + o.iD);
        h.setRelease(o, 5.5); log("setRelease", "" + o.iD);
        h.setOpaque(o, 0.0); log("setOpaque", "" + o.iD);
        h.setOpaque(o, 5.5); log("setOpaque", "" + o.iD);
        log("get", "" + (double) h.get(o));
        log("getVolatile", "" + (double) h.getVolatile(o));
        log("getAcquire", "" + (double) h.getAcquire(o));
        log("getOpaque", "" + (double) h.getOpaque(o));
        o.iD = 0.0; log("compareAndSet", "" + h.compareAndSet(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndSet", "" + h.compareAndSet(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, 5.5, Double.NaN) + " " + o.iD);
        while (!h.weakCompareAndSetPlain(o, 0.0, Double.NaN)) { } log("weakCompareAndSetPlain", "" + o.iD);
        o.iD = 0.0; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, 5.5, Double.NaN) + " " + o.iD);
        while (!h.weakCompareAndSet(o, 0.0, Double.NaN)) { } log("weakCompareAndSet", "" + o.iD);
        o.iD = 0.0; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, 5.5, Double.NaN) + " " + o.iD);
        while (!h.weakCompareAndSetAcquire(o, 0.0, Double.NaN)) { } log("weakCompareAndSetAcquire", "" + o.iD);
        o.iD = 0.0; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, 5.5, Double.NaN) + " " + o.iD);
        while (!h.weakCompareAndSetRelease(o, 0.0, Double.NaN)) { } log("weakCompareAndSetRelease", "" + o.iD);
        o.iD = 0.0; log("compareAndExchange", "" + (double) h.compareAndExchange(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndExchange", "" + (double) h.compareAndExchange(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("compareAndExchangeAcquire", "" + (double) h.compareAndExchangeAcquire(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndExchangeAcquire", "" + (double) h.compareAndExchangeAcquire(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("compareAndExchangeRelease", "" + (double) h.compareAndExchangeRelease(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndExchangeRelease", "" + (double) h.compareAndExchangeRelease(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("getAndSet", "" + (double) h.getAndSet(o, 5.5) + " " + o.iD);
        o.iD = 0.0; log("getAndSetAcquire", "" + (double) h.getAndSetAcquire(o, 5.5) + " " + o.iD);
        o.iD = 0.0; log("getAndSetRelease", "" + (double) h.getAndSetRelease(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        log("getAndAdd", "" + (double) h.getAndAdd(o, 5.5) + " " + o.iD);
        log("getAndAdd", "" + (double) h.getAndAdd(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        log("getAndAddAcquire", "" + (double) h.getAndAddAcquire(o, 5.5) + " " + o.iD);
        log("getAndAddAcquire", "" + (double) h.getAndAddAcquire(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        log("getAndAddRelease", "" + (double) h.getAndAddRelease(o, 5.5) + " " + o.iD);
        log("getAndAddRelease", "" + (double) h.getAndAddRelease(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        try { h.getAndBitwiseOr(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseOrRelease(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseOrAcquire(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseAnd(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseAndRelease(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseAndAcquire(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseXor(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseXorRelease(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        o.iD = 0.0;
        try { h.getAndBitwiseXorAcquire(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void staticD(VarHandle h) {
        h.set(0.0); log("set", "" + sD);
        h.set(5.5); log("set", "" + sD);
        h.setVolatile(0.0); log("setVolatile", "" + sD);
        h.setVolatile(5.5); log("setVolatile", "" + sD);
        h.setRelease(0.0); log("setRelease", "" + sD);
        h.setRelease(5.5); log("setRelease", "" + sD);
        h.setOpaque(0.0); log("setOpaque", "" + sD);
        h.setOpaque(5.5); log("setOpaque", "" + sD);
        log("get", "" + (double) h.get());
        log("getVolatile", "" + (double) h.getVolatile());
        log("getAcquire", "" + (double) h.getAcquire());
        log("getOpaque", "" + (double) h.getOpaque());
        sD = 0.0; log("compareAndSet", "" + h.compareAndSet(5.5, Double.NaN) + " " + sD);
        log("compareAndSet", "" + h.compareAndSet(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(5.5, Double.NaN) + " " + sD);
        while (!h.weakCompareAndSetPlain(0.0, Double.NaN)) { } log("weakCompareAndSetPlain", "" + sD);
        sD = 0.0; log("weakCompareAndSet", "" + h.weakCompareAndSet(5.5, Double.NaN) + " " + sD);
        while (!h.weakCompareAndSet(0.0, Double.NaN)) { } log("weakCompareAndSet", "" + sD);
        sD = 0.0; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(5.5, Double.NaN) + " " + sD);
        while (!h.weakCompareAndSetAcquire(0.0, Double.NaN)) { } log("weakCompareAndSetAcquire", "" + sD);
        sD = 0.0; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(5.5, Double.NaN) + " " + sD);
        while (!h.weakCompareAndSetRelease(0.0, Double.NaN)) { } log("weakCompareAndSetRelease", "" + sD);
        sD = 0.0; log("compareAndExchange", "" + (double) h.compareAndExchange(5.5, Double.NaN) + " " + sD);
        log("compareAndExchange", "" + (double) h.compareAndExchange(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("compareAndExchangeAcquire", "" + (double) h.compareAndExchangeAcquire(5.5, Double.NaN) + " " + sD);
        log("compareAndExchangeAcquire", "" + (double) h.compareAndExchangeAcquire(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("compareAndExchangeRelease", "" + (double) h.compareAndExchangeRelease(5.5, Double.NaN) + " " + sD);
        log("compareAndExchangeRelease", "" + (double) h.compareAndExchangeRelease(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("getAndSet", "" + (double) h.getAndSet(5.5) + " " + sD);
        sD = 0.0; log("getAndSetAcquire", "" + (double) h.getAndSetAcquire(5.5) + " " + sD);
        sD = 0.0; log("getAndSetRelease", "" + (double) h.getAndSetRelease(5.5) + " " + sD);
        sD = 0.0;
        log("getAndAdd", "" + (double) h.getAndAdd(5.5) + " " + sD);
        log("getAndAdd", "" + (double) h.getAndAdd(5.5) + " " + sD);
        sD = 0.0;
        log("getAndAddAcquire", "" + (double) h.getAndAddAcquire(5.5) + " " + sD);
        log("getAndAddAcquire", "" + (double) h.getAndAddAcquire(5.5) + " " + sD);
        sD = 0.0;
        log("getAndAddRelease", "" + (double) h.getAndAddRelease(5.5) + " " + sD);
        log("getAndAddRelease", "" + (double) h.getAndAddRelease(5.5) + " " + sD);
        sD = 0.0;
        try { h.getAndBitwiseOr(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseOrRelease(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseOrAcquire(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseAnd(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseAndRelease(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseAndAcquire(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseXor(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseXorRelease(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        sD = 0.0;
        try { h.getAndBitwiseXorAcquire(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void instanceR(VarHandle h, VarHandleVirtual o) {
        h.set(o, "a"); log("set", "" + o.iR);
        h.set(o, "b"); log("set", "" + o.iR);
        h.setVolatile(o, "a"); log("setVolatile", "" + o.iR);
        h.setVolatile(o, "b"); log("setVolatile", "" + o.iR);
        h.setRelease(o, "a"); log("setRelease", "" + o.iR);
        h.setRelease(o, "b"); log("setRelease", "" + o.iR);
        h.setOpaque(o, "a"); log("setOpaque", "" + o.iR);
        h.setOpaque(o, "b"); log("setOpaque", "" + o.iR);
        log("get", "" + (String) h.get(o));
        log("getVolatile", "" + (String) h.getVolatile(o));
        log("getAcquire", "" + (String) h.getAcquire(o));
        log("getOpaque", "" + (String) h.getOpaque(o));
        o.iR = "a"; log("compareAndSet", "" + h.compareAndSet(o, "b", "c") + " " + o.iR);
        log("compareAndSet", "" + h.compareAndSet(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain(o, "b", "c") + " " + o.iR);
        while (!h.weakCompareAndSetPlain(o, "a", "c")) { } log("weakCompareAndSetPlain", "" + o.iR);
        o.iR = "a"; log("weakCompareAndSet", "" + h.weakCompareAndSet(o, "b", "c") + " " + o.iR);
        while (!h.weakCompareAndSet(o, "a", "c")) { } log("weakCompareAndSet", "" + o.iR);
        o.iR = "a"; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire(o, "b", "c") + " " + o.iR);
        while (!h.weakCompareAndSetAcquire(o, "a", "c")) { } log("weakCompareAndSetAcquire", "" + o.iR);
        o.iR = "a"; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease(o, "b", "c") + " " + o.iR);
        while (!h.weakCompareAndSetRelease(o, "a", "c")) { } log("weakCompareAndSetRelease", "" + o.iR);
        o.iR = "a"; log("compareAndExchange", "" + (String) h.compareAndExchange(o, "b", "c") + " " + o.iR);
        log("compareAndExchange", "" + (String) h.compareAndExchange(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("compareAndExchangeAcquire", "" + (String) h.compareAndExchangeAcquire(o, "b", "c") + " " + o.iR);
        log("compareAndExchangeAcquire", "" + (String) h.compareAndExchangeAcquire(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("compareAndExchangeRelease", "" + (String) h.compareAndExchangeRelease(o, "b", "c") + " " + o.iR);
        log("compareAndExchangeRelease", "" + (String) h.compareAndExchangeRelease(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("getAndSet", "" + (String) h.getAndSet(o, "b") + " " + o.iR);
        o.iR = "a"; log("getAndSetAcquire", "" + (String) h.getAndSetAcquire(o, "b") + " " + o.iR);
        o.iR = "a"; log("getAndSetRelease", "" + (String) h.getAndSetRelease(o, "b") + " " + o.iR);
        o.iR = "a";
        try { h.getAndAdd(o, "b"); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        o.iR = "a";
        try { h.getAndAddAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        o.iR = "a";
        try { h.getAndAddRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseOr(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseOrRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseOrAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseAnd(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseAndRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseAndAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseXor(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseXorRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        o.iR = "a";
        try { h.getAndBitwiseXorAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void staticR(VarHandle h) {
        h.set("a"); log("set", "" + sR);
        h.set("b"); log("set", "" + sR);
        h.setVolatile("a"); log("setVolatile", "" + sR);
        h.setVolatile("b"); log("setVolatile", "" + sR);
        h.setRelease("a"); log("setRelease", "" + sR);
        h.setRelease("b"); log("setRelease", "" + sR);
        h.setOpaque("a"); log("setOpaque", "" + sR);
        h.setOpaque("b"); log("setOpaque", "" + sR);
        log("get", "" + (String) h.get());
        log("getVolatile", "" + (String) h.getVolatile());
        log("getAcquire", "" + (String) h.getAcquire());
        log("getOpaque", "" + (String) h.getOpaque());
        sR = "a"; log("compareAndSet", "" + h.compareAndSet("b", "c") + " " + sR);
        log("compareAndSet", "" + h.compareAndSet("a", "c") + " " + sR);
        sR = "a"; log("weakCompareAndSetPlain", "" + h.weakCompareAndSetPlain("b", "c") + " " + sR);
        while (!h.weakCompareAndSetPlain("a", "c")) { } log("weakCompareAndSetPlain", "" + sR);
        sR = "a"; log("weakCompareAndSet", "" + h.weakCompareAndSet("b", "c") + " " + sR);
        while (!h.weakCompareAndSet("a", "c")) { } log("weakCompareAndSet", "" + sR);
        sR = "a"; log("weakCompareAndSetAcquire", "" + h.weakCompareAndSetAcquire("b", "c") + " " + sR);
        while (!h.weakCompareAndSetAcquire("a", "c")) { } log("weakCompareAndSetAcquire", "" + sR);
        sR = "a"; log("weakCompareAndSetRelease", "" + h.weakCompareAndSetRelease("b", "c") + " " + sR);
        while (!h.weakCompareAndSetRelease("a", "c")) { } log("weakCompareAndSetRelease", "" + sR);
        sR = "a"; log("compareAndExchange", "" + (String) h.compareAndExchange("b", "c") + " " + sR);
        log("compareAndExchange", "" + (String) h.compareAndExchange("a", "c") + " " + sR);
        sR = "a"; log("compareAndExchangeAcquire", "" + (String) h.compareAndExchangeAcquire("b", "c") + " " + sR);
        log("compareAndExchangeAcquire", "" + (String) h.compareAndExchangeAcquire("a", "c") + " " + sR);
        sR = "a"; log("compareAndExchangeRelease", "" + (String) h.compareAndExchangeRelease("b", "c") + " " + sR);
        log("compareAndExchangeRelease", "" + (String) h.compareAndExchangeRelease("a", "c") + " " + sR);
        sR = "a"; log("getAndSet", "" + (String) h.getAndSet("b") + " " + sR);
        sR = "a"; log("getAndSetAcquire", "" + (String) h.getAndSetAcquire("b") + " " + sR);
        sR = "a"; log("getAndSetRelease", "" + (String) h.getAndSetRelease("b") + " " + sR);
        sR = "a";
        try { h.getAndAdd("b"); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        sR = "a";
        try { h.getAndAddAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        sR = "a";
        try { h.getAndAddRelease("b"); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseOr("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseOrRelease("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseOrAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseAnd("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseAndRelease("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseAndAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseXor("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseXorRelease("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        sR = "a";
        try { h.getAndBitwiseXorAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    public static void main(String[] args) {
        instanceI(II, new VarHandleVirtual());
        staticI(SI);
        instanceJ(IJ, new VarHandleVirtual());
        staticJ(SJ);
        instanceZ(IZ, new VarHandleVirtual());
        staticZ(SZ);
        instanceB(IB, new VarHandleVirtual());
        staticB(SB);
        instanceC(IC, new VarHandleVirtual());
        staticC(SC);
        instanceS(IS, new VarHandleVirtual());
        staticS(SS);
        instanceF(IF, new VarHandleVirtual());
        staticF(SF);
        instanceD(ID, new VarHandleVirtual());
        staticD(SD);
        instanceR(IR, new VarHandleVirtual());
        staticR(SR);
        System.out.print(LOG);
    }
}
