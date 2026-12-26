import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// Every access mode on every kind of field, instance and static, through handles that are
// static final fields, so that each access is the field's own.
public class VarHandleModes {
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
            II = l.findVarHandle(VarHandleModes.class, "iI", int.class);
            SI = l.findStaticVarHandle(VarHandleModes.class, "sI", int.class);
            IJ = l.findVarHandle(VarHandleModes.class, "iJ", long.class);
            SJ = l.findStaticVarHandle(VarHandleModes.class, "sJ", long.class);
            IZ = l.findVarHandle(VarHandleModes.class, "iZ", boolean.class);
            SZ = l.findStaticVarHandle(VarHandleModes.class, "sZ", boolean.class);
            IB = l.findVarHandle(VarHandleModes.class, "iB", byte.class);
            SB = l.findStaticVarHandle(VarHandleModes.class, "sB", byte.class);
            IC = l.findVarHandle(VarHandleModes.class, "iC", char.class);
            SC = l.findStaticVarHandle(VarHandleModes.class, "sC", char.class);
            IS = l.findVarHandle(VarHandleModes.class, "iS", short.class);
            SS = l.findStaticVarHandle(VarHandleModes.class, "sS", short.class);
            IF = l.findVarHandle(VarHandleModes.class, "iF", float.class);
            SF = l.findStaticVarHandle(VarHandleModes.class, "sF", float.class);
            ID = l.findVarHandle(VarHandleModes.class, "iD", double.class);
            SD = l.findStaticVarHandle(VarHandleModes.class, "sD", double.class);
            IR = l.findVarHandle(VarHandleModes.class, "iR", String.class);
            SR = l.findStaticVarHandle(VarHandleModes.class, "sR", String.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static final StringBuilder LOG = new StringBuilder();
    private static String last = "";

    private static void log(String mode, String text) {
        LOG.append(mode).append(' ').append(text).append('\n');
    }

    private static void instanceI(VarHandleModes o) {
        II.set(o, 1); log("set", "" + o.iI);
        II.set(o, 5); log("set", "" + o.iI);
        II.setVolatile(o, 1); log("setVolatile", "" + o.iI);
        II.setVolatile(o, 5); log("setVolatile", "" + o.iI);
        II.setRelease(o, 1); log("setRelease", "" + o.iI);
        II.setRelease(o, 5); log("setRelease", "" + o.iI);
        II.setOpaque(o, 1); log("setOpaque", "" + o.iI);
        II.setOpaque(o, 5); log("setOpaque", "" + o.iI);
        log("get", "" + (int) II.get(o));
        log("getVolatile", "" + (int) II.getVolatile(o));
        log("getAcquire", "" + (int) II.getAcquire(o));
        log("getOpaque", "" + (int) II.getOpaque(o));
        o.iI = 1; log("compareAndSet", "" + II.compareAndSet(o, 5, 9) + " " + o.iI);
        log("compareAndSet", "" + II.compareAndSet(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("weakCompareAndSetPlain", "" + II.weakCompareAndSetPlain(o, 5, 9) + " " + o.iI);
        while (!II.weakCompareAndSetPlain(o, 1, 9)) { } log("weakCompareAndSetPlain", "" + o.iI);
        o.iI = 1; log("weakCompareAndSet", "" + II.weakCompareAndSet(o, 5, 9) + " " + o.iI);
        while (!II.weakCompareAndSet(o, 1, 9)) { } log("weakCompareAndSet", "" + o.iI);
        o.iI = 1; log("weakCompareAndSetAcquire", "" + II.weakCompareAndSetAcquire(o, 5, 9) + " " + o.iI);
        while (!II.weakCompareAndSetAcquire(o, 1, 9)) { } log("weakCompareAndSetAcquire", "" + o.iI);
        o.iI = 1; log("weakCompareAndSetRelease", "" + II.weakCompareAndSetRelease(o, 5, 9) + " " + o.iI);
        while (!II.weakCompareAndSetRelease(o, 1, 9)) { } log("weakCompareAndSetRelease", "" + o.iI);
        o.iI = 1; log("compareAndExchange", "" + (int) II.compareAndExchange(o, 5, 9) + " " + o.iI);
        log("compareAndExchange", "" + (int) II.compareAndExchange(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("compareAndExchangeAcquire", "" + (int) II.compareAndExchangeAcquire(o, 5, 9) + " " + o.iI);
        log("compareAndExchangeAcquire", "" + (int) II.compareAndExchangeAcquire(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("compareAndExchangeRelease", "" + (int) II.compareAndExchangeRelease(o, 5, 9) + " " + o.iI);
        log("compareAndExchangeRelease", "" + (int) II.compareAndExchangeRelease(o, 1, 9) + " " + o.iI);
        o.iI = 1; log("getAndSet", "" + (int) II.getAndSet(o, 5) + " " + o.iI);
        o.iI = 1; log("getAndSetAcquire", "" + (int) II.getAndSetAcquire(o, 5) + " " + o.iI);
        o.iI = 1; log("getAndSetRelease", "" + (int) II.getAndSetRelease(o, 5) + " " + o.iI);
        o.iI = 1;
        log("getAndAdd", "" + (int) II.getAndAdd(o, 5) + " " + o.iI);
        log("getAndAdd", "" + (int) II.getAndAdd(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndAddAcquire", "" + (int) II.getAndAddAcquire(o, 5) + " " + o.iI);
        log("getAndAddAcquire", "" + (int) II.getAndAddAcquire(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndAddRelease", "" + (int) II.getAndAddRelease(o, 5) + " " + o.iI);
        log("getAndAddRelease", "" + (int) II.getAndAddRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseOr", "" + (int) II.getAndBitwiseOr(o, 5) + " " + o.iI);
        log("getAndBitwiseOr", "" + (int) II.getAndBitwiseOr(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseOrRelease", "" + (int) II.getAndBitwiseOrRelease(o, 5) + " " + o.iI);
        log("getAndBitwiseOrRelease", "" + (int) II.getAndBitwiseOrRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseOrAcquire", "" + (int) II.getAndBitwiseOrAcquire(o, 5) + " " + o.iI);
        log("getAndBitwiseOrAcquire", "" + (int) II.getAndBitwiseOrAcquire(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseAnd", "" + (int) II.getAndBitwiseAnd(o, 5) + " " + o.iI);
        log("getAndBitwiseAnd", "" + (int) II.getAndBitwiseAnd(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseAndRelease", "" + (int) II.getAndBitwiseAndRelease(o, 5) + " " + o.iI);
        log("getAndBitwiseAndRelease", "" + (int) II.getAndBitwiseAndRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseAndAcquire", "" + (int) II.getAndBitwiseAndAcquire(o, 5) + " " + o.iI);
        log("getAndBitwiseAndAcquire", "" + (int) II.getAndBitwiseAndAcquire(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseXor", "" + (int) II.getAndBitwiseXor(o, 5) + " " + o.iI);
        log("getAndBitwiseXor", "" + (int) II.getAndBitwiseXor(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseXorRelease", "" + (int) II.getAndBitwiseXorRelease(o, 5) + " " + o.iI);
        log("getAndBitwiseXorRelease", "" + (int) II.getAndBitwiseXorRelease(o, 9) + " " + o.iI);
        o.iI = 1;
        log("getAndBitwiseXorAcquire", "" + (int) II.getAndBitwiseXorAcquire(o, 5) + " " + o.iI);
        log("getAndBitwiseXorAcquire", "" + (int) II.getAndBitwiseXorAcquire(o, 9) + " " + o.iI);
    }

    private static void staticI() {
        SI.set(1); log("set", "" + sI);
        SI.set(5); log("set", "" + sI);
        SI.setVolatile(1); log("setVolatile", "" + sI);
        SI.setVolatile(5); log("setVolatile", "" + sI);
        SI.setRelease(1); log("setRelease", "" + sI);
        SI.setRelease(5); log("setRelease", "" + sI);
        SI.setOpaque(1); log("setOpaque", "" + sI);
        SI.setOpaque(5); log("setOpaque", "" + sI);
        log("get", "" + (int) SI.get());
        log("getVolatile", "" + (int) SI.getVolatile());
        log("getAcquire", "" + (int) SI.getAcquire());
        log("getOpaque", "" + (int) SI.getOpaque());
        sI = 1; log("compareAndSet", "" + SI.compareAndSet(5, 9) + " " + sI);
        log("compareAndSet", "" + SI.compareAndSet(1, 9) + " " + sI);
        sI = 1; log("weakCompareAndSetPlain", "" + SI.weakCompareAndSetPlain(5, 9) + " " + sI);
        while (!SI.weakCompareAndSetPlain(1, 9)) { } log("weakCompareAndSetPlain", "" + sI);
        sI = 1; log("weakCompareAndSet", "" + SI.weakCompareAndSet(5, 9) + " " + sI);
        while (!SI.weakCompareAndSet(1, 9)) { } log("weakCompareAndSet", "" + sI);
        sI = 1; log("weakCompareAndSetAcquire", "" + SI.weakCompareAndSetAcquire(5, 9) + " " + sI);
        while (!SI.weakCompareAndSetAcquire(1, 9)) { } log("weakCompareAndSetAcquire", "" + sI);
        sI = 1; log("weakCompareAndSetRelease", "" + SI.weakCompareAndSetRelease(5, 9) + " " + sI);
        while (!SI.weakCompareAndSetRelease(1, 9)) { } log("weakCompareAndSetRelease", "" + sI);
        sI = 1; log("compareAndExchange", "" + (int) SI.compareAndExchange(5, 9) + " " + sI);
        log("compareAndExchange", "" + (int) SI.compareAndExchange(1, 9) + " " + sI);
        sI = 1; log("compareAndExchangeAcquire", "" + (int) SI.compareAndExchangeAcquire(5, 9) + " " + sI);
        log("compareAndExchangeAcquire", "" + (int) SI.compareAndExchangeAcquire(1, 9) + " " + sI);
        sI = 1; log("compareAndExchangeRelease", "" + (int) SI.compareAndExchangeRelease(5, 9) + " " + sI);
        log("compareAndExchangeRelease", "" + (int) SI.compareAndExchangeRelease(1, 9) + " " + sI);
        sI = 1; log("getAndSet", "" + (int) SI.getAndSet(5) + " " + sI);
        sI = 1; log("getAndSetAcquire", "" + (int) SI.getAndSetAcquire(5) + " " + sI);
        sI = 1; log("getAndSetRelease", "" + (int) SI.getAndSetRelease(5) + " " + sI);
        sI = 1;
        log("getAndAdd", "" + (int) SI.getAndAdd(5) + " " + sI);
        log("getAndAdd", "" + (int) SI.getAndAdd(9) + " " + sI);
        sI = 1;
        log("getAndAddAcquire", "" + (int) SI.getAndAddAcquire(5) + " " + sI);
        log("getAndAddAcquire", "" + (int) SI.getAndAddAcquire(9) + " " + sI);
        sI = 1;
        log("getAndAddRelease", "" + (int) SI.getAndAddRelease(5) + " " + sI);
        log("getAndAddRelease", "" + (int) SI.getAndAddRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseOr", "" + (int) SI.getAndBitwiseOr(5) + " " + sI);
        log("getAndBitwiseOr", "" + (int) SI.getAndBitwiseOr(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseOrRelease", "" + (int) SI.getAndBitwiseOrRelease(5) + " " + sI);
        log("getAndBitwiseOrRelease", "" + (int) SI.getAndBitwiseOrRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseOrAcquire", "" + (int) SI.getAndBitwiseOrAcquire(5) + " " + sI);
        log("getAndBitwiseOrAcquire", "" + (int) SI.getAndBitwiseOrAcquire(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseAnd", "" + (int) SI.getAndBitwiseAnd(5) + " " + sI);
        log("getAndBitwiseAnd", "" + (int) SI.getAndBitwiseAnd(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseAndRelease", "" + (int) SI.getAndBitwiseAndRelease(5) + " " + sI);
        log("getAndBitwiseAndRelease", "" + (int) SI.getAndBitwiseAndRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseAndAcquire", "" + (int) SI.getAndBitwiseAndAcquire(5) + " " + sI);
        log("getAndBitwiseAndAcquire", "" + (int) SI.getAndBitwiseAndAcquire(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseXor", "" + (int) SI.getAndBitwiseXor(5) + " " + sI);
        log("getAndBitwiseXor", "" + (int) SI.getAndBitwiseXor(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseXorRelease", "" + (int) SI.getAndBitwiseXorRelease(5) + " " + sI);
        log("getAndBitwiseXorRelease", "" + (int) SI.getAndBitwiseXorRelease(9) + " " + sI);
        sI = 1;
        log("getAndBitwiseXorAcquire", "" + (int) SI.getAndBitwiseXorAcquire(5) + " " + sI);
        log("getAndBitwiseXorAcquire", "" + (int) SI.getAndBitwiseXorAcquire(9) + " " + sI);
    }

    private static void instanceJ(VarHandleModes o) {
        IJ.set(o, 1L); log("set", "" + o.iJ);
        IJ.set(o, 5L); log("set", "" + o.iJ);
        IJ.setVolatile(o, 1L); log("setVolatile", "" + o.iJ);
        IJ.setVolatile(o, 5L); log("setVolatile", "" + o.iJ);
        IJ.setRelease(o, 1L); log("setRelease", "" + o.iJ);
        IJ.setRelease(o, 5L); log("setRelease", "" + o.iJ);
        IJ.setOpaque(o, 1L); log("setOpaque", "" + o.iJ);
        IJ.setOpaque(o, 5L); log("setOpaque", "" + o.iJ);
        log("get", "" + (long) IJ.get(o));
        log("getVolatile", "" + (long) IJ.getVolatile(o));
        log("getAcquire", "" + (long) IJ.getAcquire(o));
        log("getOpaque", "" + (long) IJ.getOpaque(o));
        o.iJ = 1L; log("compareAndSet", "" + IJ.compareAndSet(o, 5L, 9L) + " " + o.iJ);
        log("compareAndSet", "" + IJ.compareAndSet(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("weakCompareAndSetPlain", "" + IJ.weakCompareAndSetPlain(o, 5L, 9L) + " " + o.iJ);
        while (!IJ.weakCompareAndSetPlain(o, 1L, 9L)) { } log("weakCompareAndSetPlain", "" + o.iJ);
        o.iJ = 1L; log("weakCompareAndSet", "" + IJ.weakCompareAndSet(o, 5L, 9L) + " " + o.iJ);
        while (!IJ.weakCompareAndSet(o, 1L, 9L)) { } log("weakCompareAndSet", "" + o.iJ);
        o.iJ = 1L; log("weakCompareAndSetAcquire", "" + IJ.weakCompareAndSetAcquire(o, 5L, 9L) + " " + o.iJ);
        while (!IJ.weakCompareAndSetAcquire(o, 1L, 9L)) { } log("weakCompareAndSetAcquire", "" + o.iJ);
        o.iJ = 1L; log("weakCompareAndSetRelease", "" + IJ.weakCompareAndSetRelease(o, 5L, 9L) + " " + o.iJ);
        while (!IJ.weakCompareAndSetRelease(o, 1L, 9L)) { } log("weakCompareAndSetRelease", "" + o.iJ);
        o.iJ = 1L; log("compareAndExchange", "" + (long) IJ.compareAndExchange(o, 5L, 9L) + " " + o.iJ);
        log("compareAndExchange", "" + (long) IJ.compareAndExchange(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("compareAndExchangeAcquire", "" + (long) IJ.compareAndExchangeAcquire(o, 5L, 9L) + " " + o.iJ);
        log("compareAndExchangeAcquire", "" + (long) IJ.compareAndExchangeAcquire(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("compareAndExchangeRelease", "" + (long) IJ.compareAndExchangeRelease(o, 5L, 9L) + " " + o.iJ);
        log("compareAndExchangeRelease", "" + (long) IJ.compareAndExchangeRelease(o, 1L, 9L) + " " + o.iJ);
        o.iJ = 1L; log("getAndSet", "" + (long) IJ.getAndSet(o, 5L) + " " + o.iJ);
        o.iJ = 1L; log("getAndSetAcquire", "" + (long) IJ.getAndSetAcquire(o, 5L) + " " + o.iJ);
        o.iJ = 1L; log("getAndSetRelease", "" + (long) IJ.getAndSetRelease(o, 5L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndAdd", "" + (long) IJ.getAndAdd(o, 5L) + " " + o.iJ);
        log("getAndAdd", "" + (long) IJ.getAndAdd(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndAddAcquire", "" + (long) IJ.getAndAddAcquire(o, 5L) + " " + o.iJ);
        log("getAndAddAcquire", "" + (long) IJ.getAndAddAcquire(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndAddRelease", "" + (long) IJ.getAndAddRelease(o, 5L) + " " + o.iJ);
        log("getAndAddRelease", "" + (long) IJ.getAndAddRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseOr", "" + (long) IJ.getAndBitwiseOr(o, 5L) + " " + o.iJ);
        log("getAndBitwiseOr", "" + (long) IJ.getAndBitwiseOr(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseOrRelease", "" + (long) IJ.getAndBitwiseOrRelease(o, 5L) + " " + o.iJ);
        log("getAndBitwiseOrRelease", "" + (long) IJ.getAndBitwiseOrRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseOrAcquire", "" + (long) IJ.getAndBitwiseOrAcquire(o, 5L) + " " + o.iJ);
        log("getAndBitwiseOrAcquire", "" + (long) IJ.getAndBitwiseOrAcquire(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseAnd", "" + (long) IJ.getAndBitwiseAnd(o, 5L) + " " + o.iJ);
        log("getAndBitwiseAnd", "" + (long) IJ.getAndBitwiseAnd(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseAndRelease", "" + (long) IJ.getAndBitwiseAndRelease(o, 5L) + " " + o.iJ);
        log("getAndBitwiseAndRelease", "" + (long) IJ.getAndBitwiseAndRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseAndAcquire", "" + (long) IJ.getAndBitwiseAndAcquire(o, 5L) + " " + o.iJ);
        log("getAndBitwiseAndAcquire", "" + (long) IJ.getAndBitwiseAndAcquire(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseXor", "" + (long) IJ.getAndBitwiseXor(o, 5L) + " " + o.iJ);
        log("getAndBitwiseXor", "" + (long) IJ.getAndBitwiseXor(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseXorRelease", "" + (long) IJ.getAndBitwiseXorRelease(o, 5L) + " " + o.iJ);
        log("getAndBitwiseXorRelease", "" + (long) IJ.getAndBitwiseXorRelease(o, 9L) + " " + o.iJ);
        o.iJ = 1L;
        log("getAndBitwiseXorAcquire", "" + (long) IJ.getAndBitwiseXorAcquire(o, 5L) + " " + o.iJ);
        log("getAndBitwiseXorAcquire", "" + (long) IJ.getAndBitwiseXorAcquire(o, 9L) + " " + o.iJ);
    }

    private static void staticJ() {
        SJ.set(1L); log("set", "" + sJ);
        SJ.set(5L); log("set", "" + sJ);
        SJ.setVolatile(1L); log("setVolatile", "" + sJ);
        SJ.setVolatile(5L); log("setVolatile", "" + sJ);
        SJ.setRelease(1L); log("setRelease", "" + sJ);
        SJ.setRelease(5L); log("setRelease", "" + sJ);
        SJ.setOpaque(1L); log("setOpaque", "" + sJ);
        SJ.setOpaque(5L); log("setOpaque", "" + sJ);
        log("get", "" + (long) SJ.get());
        log("getVolatile", "" + (long) SJ.getVolatile());
        log("getAcquire", "" + (long) SJ.getAcquire());
        log("getOpaque", "" + (long) SJ.getOpaque());
        sJ = 1L; log("compareAndSet", "" + SJ.compareAndSet(5L, 9L) + " " + sJ);
        log("compareAndSet", "" + SJ.compareAndSet(1L, 9L) + " " + sJ);
        sJ = 1L; log("weakCompareAndSetPlain", "" + SJ.weakCompareAndSetPlain(5L, 9L) + " " + sJ);
        while (!SJ.weakCompareAndSetPlain(1L, 9L)) { } log("weakCompareAndSetPlain", "" + sJ);
        sJ = 1L; log("weakCompareAndSet", "" + SJ.weakCompareAndSet(5L, 9L) + " " + sJ);
        while (!SJ.weakCompareAndSet(1L, 9L)) { } log("weakCompareAndSet", "" + sJ);
        sJ = 1L; log("weakCompareAndSetAcquire", "" + SJ.weakCompareAndSetAcquire(5L, 9L) + " " + sJ);
        while (!SJ.weakCompareAndSetAcquire(1L, 9L)) { } log("weakCompareAndSetAcquire", "" + sJ);
        sJ = 1L; log("weakCompareAndSetRelease", "" + SJ.weakCompareAndSetRelease(5L, 9L) + " " + sJ);
        while (!SJ.weakCompareAndSetRelease(1L, 9L)) { } log("weakCompareAndSetRelease", "" + sJ);
        sJ = 1L; log("compareAndExchange", "" + (long) SJ.compareAndExchange(5L, 9L) + " " + sJ);
        log("compareAndExchange", "" + (long) SJ.compareAndExchange(1L, 9L) + " " + sJ);
        sJ = 1L; log("compareAndExchangeAcquire", "" + (long) SJ.compareAndExchangeAcquire(5L, 9L) + " " + sJ);
        log("compareAndExchangeAcquire", "" + (long) SJ.compareAndExchangeAcquire(1L, 9L) + " " + sJ);
        sJ = 1L; log("compareAndExchangeRelease", "" + (long) SJ.compareAndExchangeRelease(5L, 9L) + " " + sJ);
        log("compareAndExchangeRelease", "" + (long) SJ.compareAndExchangeRelease(1L, 9L) + " " + sJ);
        sJ = 1L; log("getAndSet", "" + (long) SJ.getAndSet(5L) + " " + sJ);
        sJ = 1L; log("getAndSetAcquire", "" + (long) SJ.getAndSetAcquire(5L) + " " + sJ);
        sJ = 1L; log("getAndSetRelease", "" + (long) SJ.getAndSetRelease(5L) + " " + sJ);
        sJ = 1L;
        log("getAndAdd", "" + (long) SJ.getAndAdd(5L) + " " + sJ);
        log("getAndAdd", "" + (long) SJ.getAndAdd(9L) + " " + sJ);
        sJ = 1L;
        log("getAndAddAcquire", "" + (long) SJ.getAndAddAcquire(5L) + " " + sJ);
        log("getAndAddAcquire", "" + (long) SJ.getAndAddAcquire(9L) + " " + sJ);
        sJ = 1L;
        log("getAndAddRelease", "" + (long) SJ.getAndAddRelease(5L) + " " + sJ);
        log("getAndAddRelease", "" + (long) SJ.getAndAddRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseOr", "" + (long) SJ.getAndBitwiseOr(5L) + " " + sJ);
        log("getAndBitwiseOr", "" + (long) SJ.getAndBitwiseOr(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseOrRelease", "" + (long) SJ.getAndBitwiseOrRelease(5L) + " " + sJ);
        log("getAndBitwiseOrRelease", "" + (long) SJ.getAndBitwiseOrRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseOrAcquire", "" + (long) SJ.getAndBitwiseOrAcquire(5L) + " " + sJ);
        log("getAndBitwiseOrAcquire", "" + (long) SJ.getAndBitwiseOrAcquire(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseAnd", "" + (long) SJ.getAndBitwiseAnd(5L) + " " + sJ);
        log("getAndBitwiseAnd", "" + (long) SJ.getAndBitwiseAnd(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseAndRelease", "" + (long) SJ.getAndBitwiseAndRelease(5L) + " " + sJ);
        log("getAndBitwiseAndRelease", "" + (long) SJ.getAndBitwiseAndRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseAndAcquire", "" + (long) SJ.getAndBitwiseAndAcquire(5L) + " " + sJ);
        log("getAndBitwiseAndAcquire", "" + (long) SJ.getAndBitwiseAndAcquire(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseXor", "" + (long) SJ.getAndBitwiseXor(5L) + " " + sJ);
        log("getAndBitwiseXor", "" + (long) SJ.getAndBitwiseXor(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseXorRelease", "" + (long) SJ.getAndBitwiseXorRelease(5L) + " " + sJ);
        log("getAndBitwiseXorRelease", "" + (long) SJ.getAndBitwiseXorRelease(9L) + " " + sJ);
        sJ = 1L;
        log("getAndBitwiseXorAcquire", "" + (long) SJ.getAndBitwiseXorAcquire(5L) + " " + sJ);
        log("getAndBitwiseXorAcquire", "" + (long) SJ.getAndBitwiseXorAcquire(9L) + " " + sJ);
    }

    private static void instanceZ(VarHandleModes o) {
        IZ.set(o, true); log("set", "" + o.iZ);
        IZ.set(o, false); log("set", "" + o.iZ);
        IZ.setVolatile(o, true); log("setVolatile", "" + o.iZ);
        IZ.setVolatile(o, false); log("setVolatile", "" + o.iZ);
        IZ.setRelease(o, true); log("setRelease", "" + o.iZ);
        IZ.setRelease(o, false); log("setRelease", "" + o.iZ);
        IZ.setOpaque(o, true); log("setOpaque", "" + o.iZ);
        IZ.setOpaque(o, false); log("setOpaque", "" + o.iZ);
        log("get", "" + (boolean) IZ.get(o));
        log("getVolatile", "" + (boolean) IZ.getVolatile(o));
        log("getAcquire", "" + (boolean) IZ.getAcquire(o));
        log("getOpaque", "" + (boolean) IZ.getOpaque(o));
        o.iZ = true; log("compareAndSet", "" + IZ.compareAndSet(o, false, true) + " " + o.iZ);
        log("compareAndSet", "" + IZ.compareAndSet(o, true, true) + " " + o.iZ);
        o.iZ = true; log("weakCompareAndSetPlain", "" + IZ.weakCompareAndSetPlain(o, false, true) + " " + o.iZ);
        while (!IZ.weakCompareAndSetPlain(o, true, true)) { } log("weakCompareAndSetPlain", "" + o.iZ);
        o.iZ = true; log("weakCompareAndSet", "" + IZ.weakCompareAndSet(o, false, true) + " " + o.iZ);
        while (!IZ.weakCompareAndSet(o, true, true)) { } log("weakCompareAndSet", "" + o.iZ);
        o.iZ = true; log("weakCompareAndSetAcquire", "" + IZ.weakCompareAndSetAcquire(o, false, true) + " " + o.iZ);
        while (!IZ.weakCompareAndSetAcquire(o, true, true)) { } log("weakCompareAndSetAcquire", "" + o.iZ);
        o.iZ = true; log("weakCompareAndSetRelease", "" + IZ.weakCompareAndSetRelease(o, false, true) + " " + o.iZ);
        while (!IZ.weakCompareAndSetRelease(o, true, true)) { } log("weakCompareAndSetRelease", "" + o.iZ);
        o.iZ = true; log("compareAndExchange", "" + (boolean) IZ.compareAndExchange(o, false, true) + " " + o.iZ);
        log("compareAndExchange", "" + (boolean) IZ.compareAndExchange(o, true, true) + " " + o.iZ);
        o.iZ = true; log("compareAndExchangeAcquire", "" + (boolean) IZ.compareAndExchangeAcquire(o, false, true) + " " + o.iZ);
        log("compareAndExchangeAcquire", "" + (boolean) IZ.compareAndExchangeAcquire(o, true, true) + " " + o.iZ);
        o.iZ = true; log("compareAndExchangeRelease", "" + (boolean) IZ.compareAndExchangeRelease(o, false, true) + " " + o.iZ);
        log("compareAndExchangeRelease", "" + (boolean) IZ.compareAndExchangeRelease(o, true, true) + " " + o.iZ);
        o.iZ = true; log("getAndSet", "" + (boolean) IZ.getAndSet(o, false) + " " + o.iZ);
        o.iZ = true; log("getAndSetAcquire", "" + (boolean) IZ.getAndSetAcquire(o, false) + " " + o.iZ);
        o.iZ = true; log("getAndSetRelease", "" + (boolean) IZ.getAndSetRelease(o, false) + " " + o.iZ);
        o.iZ = true;
        try { IZ.getAndAdd(o, false); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        o.iZ = true;
        try { IZ.getAndAddAcquire(o, false); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        o.iZ = true;
        try { IZ.getAndAddRelease(o, false); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        o.iZ = true;
        log("getAndBitwiseOr", "" + (boolean) IZ.getAndBitwiseOr(o, false) + " " + o.iZ);
        log("getAndBitwiseOr", "" + (boolean) IZ.getAndBitwiseOr(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseOrRelease", "" + (boolean) IZ.getAndBitwiseOrRelease(o, false) + " " + o.iZ);
        log("getAndBitwiseOrRelease", "" + (boolean) IZ.getAndBitwiseOrRelease(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseOrAcquire", "" + (boolean) IZ.getAndBitwiseOrAcquire(o, false) + " " + o.iZ);
        log("getAndBitwiseOrAcquire", "" + (boolean) IZ.getAndBitwiseOrAcquire(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseAnd", "" + (boolean) IZ.getAndBitwiseAnd(o, false) + " " + o.iZ);
        log("getAndBitwiseAnd", "" + (boolean) IZ.getAndBitwiseAnd(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseAndRelease", "" + (boolean) IZ.getAndBitwiseAndRelease(o, false) + " " + o.iZ);
        log("getAndBitwiseAndRelease", "" + (boolean) IZ.getAndBitwiseAndRelease(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseAndAcquire", "" + (boolean) IZ.getAndBitwiseAndAcquire(o, false) + " " + o.iZ);
        log("getAndBitwiseAndAcquire", "" + (boolean) IZ.getAndBitwiseAndAcquire(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseXor", "" + (boolean) IZ.getAndBitwiseXor(o, false) + " " + o.iZ);
        log("getAndBitwiseXor", "" + (boolean) IZ.getAndBitwiseXor(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseXorRelease", "" + (boolean) IZ.getAndBitwiseXorRelease(o, false) + " " + o.iZ);
        log("getAndBitwiseXorRelease", "" + (boolean) IZ.getAndBitwiseXorRelease(o, true) + " " + o.iZ);
        o.iZ = true;
        log("getAndBitwiseXorAcquire", "" + (boolean) IZ.getAndBitwiseXorAcquire(o, false) + " " + o.iZ);
        log("getAndBitwiseXorAcquire", "" + (boolean) IZ.getAndBitwiseXorAcquire(o, true) + " " + o.iZ);
    }

    private static void staticZ() {
        SZ.set(true); log("set", "" + sZ);
        SZ.set(false); log("set", "" + sZ);
        SZ.setVolatile(true); log("setVolatile", "" + sZ);
        SZ.setVolatile(false); log("setVolatile", "" + sZ);
        SZ.setRelease(true); log("setRelease", "" + sZ);
        SZ.setRelease(false); log("setRelease", "" + sZ);
        SZ.setOpaque(true); log("setOpaque", "" + sZ);
        SZ.setOpaque(false); log("setOpaque", "" + sZ);
        log("get", "" + (boolean) SZ.get());
        log("getVolatile", "" + (boolean) SZ.getVolatile());
        log("getAcquire", "" + (boolean) SZ.getAcquire());
        log("getOpaque", "" + (boolean) SZ.getOpaque());
        sZ = true; log("compareAndSet", "" + SZ.compareAndSet(false, true) + " " + sZ);
        log("compareAndSet", "" + SZ.compareAndSet(true, true) + " " + sZ);
        sZ = true; log("weakCompareAndSetPlain", "" + SZ.weakCompareAndSetPlain(false, true) + " " + sZ);
        while (!SZ.weakCompareAndSetPlain(true, true)) { } log("weakCompareAndSetPlain", "" + sZ);
        sZ = true; log("weakCompareAndSet", "" + SZ.weakCompareAndSet(false, true) + " " + sZ);
        while (!SZ.weakCompareAndSet(true, true)) { } log("weakCompareAndSet", "" + sZ);
        sZ = true; log("weakCompareAndSetAcquire", "" + SZ.weakCompareAndSetAcquire(false, true) + " " + sZ);
        while (!SZ.weakCompareAndSetAcquire(true, true)) { } log("weakCompareAndSetAcquire", "" + sZ);
        sZ = true; log("weakCompareAndSetRelease", "" + SZ.weakCompareAndSetRelease(false, true) + " " + sZ);
        while (!SZ.weakCompareAndSetRelease(true, true)) { } log("weakCompareAndSetRelease", "" + sZ);
        sZ = true; log("compareAndExchange", "" + (boolean) SZ.compareAndExchange(false, true) + " " + sZ);
        log("compareAndExchange", "" + (boolean) SZ.compareAndExchange(true, true) + " " + sZ);
        sZ = true; log("compareAndExchangeAcquire", "" + (boolean) SZ.compareAndExchangeAcquire(false, true) + " " + sZ);
        log("compareAndExchangeAcquire", "" + (boolean) SZ.compareAndExchangeAcquire(true, true) + " " + sZ);
        sZ = true; log("compareAndExchangeRelease", "" + (boolean) SZ.compareAndExchangeRelease(false, true) + " " + sZ);
        log("compareAndExchangeRelease", "" + (boolean) SZ.compareAndExchangeRelease(true, true) + " " + sZ);
        sZ = true; log("getAndSet", "" + (boolean) SZ.getAndSet(false) + " " + sZ);
        sZ = true; log("getAndSetAcquire", "" + (boolean) SZ.getAndSetAcquire(false) + " " + sZ);
        sZ = true; log("getAndSetRelease", "" + (boolean) SZ.getAndSetRelease(false) + " " + sZ);
        sZ = true;
        try { SZ.getAndAdd(false); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        sZ = true;
        try { SZ.getAndAddAcquire(false); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        sZ = true;
        try { SZ.getAndAddRelease(false); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        sZ = true;
        log("getAndBitwiseOr", "" + (boolean) SZ.getAndBitwiseOr(false) + " " + sZ);
        log("getAndBitwiseOr", "" + (boolean) SZ.getAndBitwiseOr(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseOrRelease", "" + (boolean) SZ.getAndBitwiseOrRelease(false) + " " + sZ);
        log("getAndBitwiseOrRelease", "" + (boolean) SZ.getAndBitwiseOrRelease(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseOrAcquire", "" + (boolean) SZ.getAndBitwiseOrAcquire(false) + " " + sZ);
        log("getAndBitwiseOrAcquire", "" + (boolean) SZ.getAndBitwiseOrAcquire(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseAnd", "" + (boolean) SZ.getAndBitwiseAnd(false) + " " + sZ);
        log("getAndBitwiseAnd", "" + (boolean) SZ.getAndBitwiseAnd(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseAndRelease", "" + (boolean) SZ.getAndBitwiseAndRelease(false) + " " + sZ);
        log("getAndBitwiseAndRelease", "" + (boolean) SZ.getAndBitwiseAndRelease(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseAndAcquire", "" + (boolean) SZ.getAndBitwiseAndAcquire(false) + " " + sZ);
        log("getAndBitwiseAndAcquire", "" + (boolean) SZ.getAndBitwiseAndAcquire(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseXor", "" + (boolean) SZ.getAndBitwiseXor(false) + " " + sZ);
        log("getAndBitwiseXor", "" + (boolean) SZ.getAndBitwiseXor(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseXorRelease", "" + (boolean) SZ.getAndBitwiseXorRelease(false) + " " + sZ);
        log("getAndBitwiseXorRelease", "" + (boolean) SZ.getAndBitwiseXorRelease(true) + " " + sZ);
        sZ = true;
        log("getAndBitwiseXorAcquire", "" + (boolean) SZ.getAndBitwiseXorAcquire(false) + " " + sZ);
        log("getAndBitwiseXorAcquire", "" + (boolean) SZ.getAndBitwiseXorAcquire(true) + " " + sZ);
    }

    private static void instanceB(VarHandleModes o) {
        IB.set(o, (byte) 127); log("set", "" + o.iB);
        IB.set(o, (byte) 5); log("set", "" + o.iB);
        IB.setVolatile(o, (byte) 127); log("setVolatile", "" + o.iB);
        IB.setVolatile(o, (byte) 5); log("setVolatile", "" + o.iB);
        IB.setRelease(o, (byte) 127); log("setRelease", "" + o.iB);
        IB.setRelease(o, (byte) 5); log("setRelease", "" + o.iB);
        IB.setOpaque(o, (byte) 127); log("setOpaque", "" + o.iB);
        IB.setOpaque(o, (byte) 5); log("setOpaque", "" + o.iB);
        log("get", "" + (byte) IB.get(o));
        log("getVolatile", "" + (byte) IB.getVolatile(o));
        log("getAcquire", "" + (byte) IB.getAcquire(o));
        log("getOpaque", "" + (byte) IB.getOpaque(o));
        o.iB = (byte) 127; log("compareAndSet", "" + IB.compareAndSet(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndSet", "" + IB.compareAndSet(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSetPlain", "" + IB.weakCompareAndSetPlain(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!IB.weakCompareAndSetPlain(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSetPlain", "" + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSet", "" + IB.weakCompareAndSet(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!IB.weakCompareAndSet(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSet", "" + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSetAcquire", "" + IB.weakCompareAndSetAcquire(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!IB.weakCompareAndSetAcquire(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSetAcquire", "" + o.iB);
        o.iB = (byte) 127; log("weakCompareAndSetRelease", "" + IB.weakCompareAndSetRelease(o, (byte) 5, (byte) -9) + " " + o.iB);
        while (!IB.weakCompareAndSetRelease(o, (byte) 127, (byte) -9)) { } log("weakCompareAndSetRelease", "" + o.iB);
        o.iB = (byte) 127; log("compareAndExchange", "" + (byte) IB.compareAndExchange(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndExchange", "" + (byte) IB.compareAndExchange(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("compareAndExchangeAcquire", "" + (byte) IB.compareAndExchangeAcquire(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndExchangeAcquire", "" + (byte) IB.compareAndExchangeAcquire(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("compareAndExchangeRelease", "" + (byte) IB.compareAndExchangeRelease(o, (byte) 5, (byte) -9) + " " + o.iB);
        log("compareAndExchangeRelease", "" + (byte) IB.compareAndExchangeRelease(o, (byte) 127, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127; log("getAndSet", "" + (byte) IB.getAndSet(o, (byte) 5) + " " + o.iB);
        o.iB = (byte) 127; log("getAndSetAcquire", "" + (byte) IB.getAndSetAcquire(o, (byte) 5) + " " + o.iB);
        o.iB = (byte) 127; log("getAndSetRelease", "" + (byte) IB.getAndSetRelease(o, (byte) 5) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndAdd", "" + (byte) IB.getAndAdd(o, (byte) 5) + " " + o.iB);
        log("getAndAdd", "" + (byte) IB.getAndAdd(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndAddAcquire", "" + (byte) IB.getAndAddAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndAddAcquire", "" + (byte) IB.getAndAddAcquire(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndAddRelease", "" + (byte) IB.getAndAddRelease(o, (byte) 5) + " " + o.iB);
        log("getAndAddRelease", "" + (byte) IB.getAndAddRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseOr", "" + (byte) IB.getAndBitwiseOr(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseOr", "" + (byte) IB.getAndBitwiseOr(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseOrRelease", "" + (byte) IB.getAndBitwiseOrRelease(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseOrRelease", "" + (byte) IB.getAndBitwiseOrRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseOrAcquire", "" + (byte) IB.getAndBitwiseOrAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseOrAcquire", "" + (byte) IB.getAndBitwiseOrAcquire(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseAnd", "" + (byte) IB.getAndBitwiseAnd(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseAnd", "" + (byte) IB.getAndBitwiseAnd(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseAndRelease", "" + (byte) IB.getAndBitwiseAndRelease(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseAndRelease", "" + (byte) IB.getAndBitwiseAndRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseAndAcquire", "" + (byte) IB.getAndBitwiseAndAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseAndAcquire", "" + (byte) IB.getAndBitwiseAndAcquire(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseXor", "" + (byte) IB.getAndBitwiseXor(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseXor", "" + (byte) IB.getAndBitwiseXor(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseXorRelease", "" + (byte) IB.getAndBitwiseXorRelease(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseXorRelease", "" + (byte) IB.getAndBitwiseXorRelease(o, (byte) -9) + " " + o.iB);
        o.iB = (byte) 127;
        log("getAndBitwiseXorAcquire", "" + (byte) IB.getAndBitwiseXorAcquire(o, (byte) 5) + " " + o.iB);
        log("getAndBitwiseXorAcquire", "" + (byte) IB.getAndBitwiseXorAcquire(o, (byte) -9) + " " + o.iB);
    }

    private static void staticB() {
        SB.set((byte) 127); log("set", "" + sB);
        SB.set((byte) 5); log("set", "" + sB);
        SB.setVolatile((byte) 127); log("setVolatile", "" + sB);
        SB.setVolatile((byte) 5); log("setVolatile", "" + sB);
        SB.setRelease((byte) 127); log("setRelease", "" + sB);
        SB.setRelease((byte) 5); log("setRelease", "" + sB);
        SB.setOpaque((byte) 127); log("setOpaque", "" + sB);
        SB.setOpaque((byte) 5); log("setOpaque", "" + sB);
        log("get", "" + (byte) SB.get());
        log("getVolatile", "" + (byte) SB.getVolatile());
        log("getAcquire", "" + (byte) SB.getAcquire());
        log("getOpaque", "" + (byte) SB.getOpaque());
        sB = (byte) 127; log("compareAndSet", "" + SB.compareAndSet((byte) 5, (byte) -9) + " " + sB);
        log("compareAndSet", "" + SB.compareAndSet((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("weakCompareAndSetPlain", "" + SB.weakCompareAndSetPlain((byte) 5, (byte) -9) + " " + sB);
        while (!SB.weakCompareAndSetPlain((byte) 127, (byte) -9)) { } log("weakCompareAndSetPlain", "" + sB);
        sB = (byte) 127; log("weakCompareAndSet", "" + SB.weakCompareAndSet((byte) 5, (byte) -9) + " " + sB);
        while (!SB.weakCompareAndSet((byte) 127, (byte) -9)) { } log("weakCompareAndSet", "" + sB);
        sB = (byte) 127; log("weakCompareAndSetAcquire", "" + SB.weakCompareAndSetAcquire((byte) 5, (byte) -9) + " " + sB);
        while (!SB.weakCompareAndSetAcquire((byte) 127, (byte) -9)) { } log("weakCompareAndSetAcquire", "" + sB);
        sB = (byte) 127; log("weakCompareAndSetRelease", "" + SB.weakCompareAndSetRelease((byte) 5, (byte) -9) + " " + sB);
        while (!SB.weakCompareAndSetRelease((byte) 127, (byte) -9)) { } log("weakCompareAndSetRelease", "" + sB);
        sB = (byte) 127; log("compareAndExchange", "" + (byte) SB.compareAndExchange((byte) 5, (byte) -9) + " " + sB);
        log("compareAndExchange", "" + (byte) SB.compareAndExchange((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("compareAndExchangeAcquire", "" + (byte) SB.compareAndExchangeAcquire((byte) 5, (byte) -9) + " " + sB);
        log("compareAndExchangeAcquire", "" + (byte) SB.compareAndExchangeAcquire((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("compareAndExchangeRelease", "" + (byte) SB.compareAndExchangeRelease((byte) 5, (byte) -9) + " " + sB);
        log("compareAndExchangeRelease", "" + (byte) SB.compareAndExchangeRelease((byte) 127, (byte) -9) + " " + sB);
        sB = (byte) 127; log("getAndSet", "" + (byte) SB.getAndSet((byte) 5) + " " + sB);
        sB = (byte) 127; log("getAndSetAcquire", "" + (byte) SB.getAndSetAcquire((byte) 5) + " " + sB);
        sB = (byte) 127; log("getAndSetRelease", "" + (byte) SB.getAndSetRelease((byte) 5) + " " + sB);
        sB = (byte) 127;
        log("getAndAdd", "" + (byte) SB.getAndAdd((byte) 5) + " " + sB);
        log("getAndAdd", "" + (byte) SB.getAndAdd((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndAddAcquire", "" + (byte) SB.getAndAddAcquire((byte) 5) + " " + sB);
        log("getAndAddAcquire", "" + (byte) SB.getAndAddAcquire((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndAddRelease", "" + (byte) SB.getAndAddRelease((byte) 5) + " " + sB);
        log("getAndAddRelease", "" + (byte) SB.getAndAddRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseOr", "" + (byte) SB.getAndBitwiseOr((byte) 5) + " " + sB);
        log("getAndBitwiseOr", "" + (byte) SB.getAndBitwiseOr((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseOrRelease", "" + (byte) SB.getAndBitwiseOrRelease((byte) 5) + " " + sB);
        log("getAndBitwiseOrRelease", "" + (byte) SB.getAndBitwiseOrRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseOrAcquire", "" + (byte) SB.getAndBitwiseOrAcquire((byte) 5) + " " + sB);
        log("getAndBitwiseOrAcquire", "" + (byte) SB.getAndBitwiseOrAcquire((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseAnd", "" + (byte) SB.getAndBitwiseAnd((byte) 5) + " " + sB);
        log("getAndBitwiseAnd", "" + (byte) SB.getAndBitwiseAnd((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseAndRelease", "" + (byte) SB.getAndBitwiseAndRelease((byte) 5) + " " + sB);
        log("getAndBitwiseAndRelease", "" + (byte) SB.getAndBitwiseAndRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseAndAcquire", "" + (byte) SB.getAndBitwiseAndAcquire((byte) 5) + " " + sB);
        log("getAndBitwiseAndAcquire", "" + (byte) SB.getAndBitwiseAndAcquire((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseXor", "" + (byte) SB.getAndBitwiseXor((byte) 5) + " " + sB);
        log("getAndBitwiseXor", "" + (byte) SB.getAndBitwiseXor((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseXorRelease", "" + (byte) SB.getAndBitwiseXorRelease((byte) 5) + " " + sB);
        log("getAndBitwiseXorRelease", "" + (byte) SB.getAndBitwiseXorRelease((byte) -9) + " " + sB);
        sB = (byte) 127;
        log("getAndBitwiseXorAcquire", "" + (byte) SB.getAndBitwiseXorAcquire((byte) 5) + " " + sB);
        log("getAndBitwiseXorAcquire", "" + (byte) SB.getAndBitwiseXorAcquire((byte) -9) + " " + sB);
    }

    private static void instanceC(VarHandleModes o) {
        IC.set(o, (char) 65535); log("set", "" + o.iC);
        IC.set(o, (char) 5); log("set", "" + o.iC);
        IC.setVolatile(o, (char) 65535); log("setVolatile", "" + o.iC);
        IC.setVolatile(o, (char) 5); log("setVolatile", "" + o.iC);
        IC.setRelease(o, (char) 65535); log("setRelease", "" + o.iC);
        IC.setRelease(o, (char) 5); log("setRelease", "" + o.iC);
        IC.setOpaque(o, (char) 65535); log("setOpaque", "" + o.iC);
        IC.setOpaque(o, (char) 5); log("setOpaque", "" + o.iC);
        log("get", "" + (char) IC.get(o));
        log("getVolatile", "" + (char) IC.getVolatile(o));
        log("getAcquire", "" + (char) IC.getAcquire(o));
        log("getOpaque", "" + (char) IC.getOpaque(o));
        o.iC = (char) 65535; log("compareAndSet", "" + IC.compareAndSet(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndSet", "" + IC.compareAndSet(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSetPlain", "" + IC.weakCompareAndSetPlain(o, (char) 5, (char) 9) + " " + o.iC);
        while (!IC.weakCompareAndSetPlain(o, (char) 65535, (char) 9)) { } log("weakCompareAndSetPlain", "" + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSet", "" + IC.weakCompareAndSet(o, (char) 5, (char) 9) + " " + o.iC);
        while (!IC.weakCompareAndSet(o, (char) 65535, (char) 9)) { } log("weakCompareAndSet", "" + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSetAcquire", "" + IC.weakCompareAndSetAcquire(o, (char) 5, (char) 9) + " " + o.iC);
        while (!IC.weakCompareAndSetAcquire(o, (char) 65535, (char) 9)) { } log("weakCompareAndSetAcquire", "" + o.iC);
        o.iC = (char) 65535; log("weakCompareAndSetRelease", "" + IC.weakCompareAndSetRelease(o, (char) 5, (char) 9) + " " + o.iC);
        while (!IC.weakCompareAndSetRelease(o, (char) 65535, (char) 9)) { } log("weakCompareAndSetRelease", "" + o.iC);
        o.iC = (char) 65535; log("compareAndExchange", "" + (char) IC.compareAndExchange(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndExchange", "" + (char) IC.compareAndExchange(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("compareAndExchangeAcquire", "" + (char) IC.compareAndExchangeAcquire(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndExchangeAcquire", "" + (char) IC.compareAndExchangeAcquire(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("compareAndExchangeRelease", "" + (char) IC.compareAndExchangeRelease(o, (char) 5, (char) 9) + " " + o.iC);
        log("compareAndExchangeRelease", "" + (char) IC.compareAndExchangeRelease(o, (char) 65535, (char) 9) + " " + o.iC);
        o.iC = (char) 65535; log("getAndSet", "" + (char) IC.getAndSet(o, (char) 5) + " " + o.iC);
        o.iC = (char) 65535; log("getAndSetAcquire", "" + (char) IC.getAndSetAcquire(o, (char) 5) + " " + o.iC);
        o.iC = (char) 65535; log("getAndSetRelease", "" + (char) IC.getAndSetRelease(o, (char) 5) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndAdd", "" + (char) IC.getAndAdd(o, (char) 5) + " " + o.iC);
        log("getAndAdd", "" + (char) IC.getAndAdd(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndAddAcquire", "" + (char) IC.getAndAddAcquire(o, (char) 5) + " " + o.iC);
        log("getAndAddAcquire", "" + (char) IC.getAndAddAcquire(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndAddRelease", "" + (char) IC.getAndAddRelease(o, (char) 5) + " " + o.iC);
        log("getAndAddRelease", "" + (char) IC.getAndAddRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseOr", "" + (char) IC.getAndBitwiseOr(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseOr", "" + (char) IC.getAndBitwiseOr(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseOrRelease", "" + (char) IC.getAndBitwiseOrRelease(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseOrRelease", "" + (char) IC.getAndBitwiseOrRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseOrAcquire", "" + (char) IC.getAndBitwiseOrAcquire(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseOrAcquire", "" + (char) IC.getAndBitwiseOrAcquire(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseAnd", "" + (char) IC.getAndBitwiseAnd(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseAnd", "" + (char) IC.getAndBitwiseAnd(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseAndRelease", "" + (char) IC.getAndBitwiseAndRelease(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseAndRelease", "" + (char) IC.getAndBitwiseAndRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseAndAcquire", "" + (char) IC.getAndBitwiseAndAcquire(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseAndAcquire", "" + (char) IC.getAndBitwiseAndAcquire(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseXor", "" + (char) IC.getAndBitwiseXor(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseXor", "" + (char) IC.getAndBitwiseXor(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseXorRelease", "" + (char) IC.getAndBitwiseXorRelease(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseXorRelease", "" + (char) IC.getAndBitwiseXorRelease(o, (char) 9) + " " + o.iC);
        o.iC = (char) 65535;
        log("getAndBitwiseXorAcquire", "" + (char) IC.getAndBitwiseXorAcquire(o, (char) 5) + " " + o.iC);
        log("getAndBitwiseXorAcquire", "" + (char) IC.getAndBitwiseXorAcquire(o, (char) 9) + " " + o.iC);
    }

    private static void staticC() {
        SC.set((char) 65535); log("set", "" + sC);
        SC.set((char) 5); log("set", "" + sC);
        SC.setVolatile((char) 65535); log("setVolatile", "" + sC);
        SC.setVolatile((char) 5); log("setVolatile", "" + sC);
        SC.setRelease((char) 65535); log("setRelease", "" + sC);
        SC.setRelease((char) 5); log("setRelease", "" + sC);
        SC.setOpaque((char) 65535); log("setOpaque", "" + sC);
        SC.setOpaque((char) 5); log("setOpaque", "" + sC);
        log("get", "" + (char) SC.get());
        log("getVolatile", "" + (char) SC.getVolatile());
        log("getAcquire", "" + (char) SC.getAcquire());
        log("getOpaque", "" + (char) SC.getOpaque());
        sC = (char) 65535; log("compareAndSet", "" + SC.compareAndSet((char) 5, (char) 9) + " " + sC);
        log("compareAndSet", "" + SC.compareAndSet((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("weakCompareAndSetPlain", "" + SC.weakCompareAndSetPlain((char) 5, (char) 9) + " " + sC);
        while (!SC.weakCompareAndSetPlain((char) 65535, (char) 9)) { } log("weakCompareAndSetPlain", "" + sC);
        sC = (char) 65535; log("weakCompareAndSet", "" + SC.weakCompareAndSet((char) 5, (char) 9) + " " + sC);
        while (!SC.weakCompareAndSet((char) 65535, (char) 9)) { } log("weakCompareAndSet", "" + sC);
        sC = (char) 65535; log("weakCompareAndSetAcquire", "" + SC.weakCompareAndSetAcquire((char) 5, (char) 9) + " " + sC);
        while (!SC.weakCompareAndSetAcquire((char) 65535, (char) 9)) { } log("weakCompareAndSetAcquire", "" + sC);
        sC = (char) 65535; log("weakCompareAndSetRelease", "" + SC.weakCompareAndSetRelease((char) 5, (char) 9) + " " + sC);
        while (!SC.weakCompareAndSetRelease((char) 65535, (char) 9)) { } log("weakCompareAndSetRelease", "" + sC);
        sC = (char) 65535; log("compareAndExchange", "" + (char) SC.compareAndExchange((char) 5, (char) 9) + " " + sC);
        log("compareAndExchange", "" + (char) SC.compareAndExchange((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("compareAndExchangeAcquire", "" + (char) SC.compareAndExchangeAcquire((char) 5, (char) 9) + " " + sC);
        log("compareAndExchangeAcquire", "" + (char) SC.compareAndExchangeAcquire((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("compareAndExchangeRelease", "" + (char) SC.compareAndExchangeRelease((char) 5, (char) 9) + " " + sC);
        log("compareAndExchangeRelease", "" + (char) SC.compareAndExchangeRelease((char) 65535, (char) 9) + " " + sC);
        sC = (char) 65535; log("getAndSet", "" + (char) SC.getAndSet((char) 5) + " " + sC);
        sC = (char) 65535; log("getAndSetAcquire", "" + (char) SC.getAndSetAcquire((char) 5) + " " + sC);
        sC = (char) 65535; log("getAndSetRelease", "" + (char) SC.getAndSetRelease((char) 5) + " " + sC);
        sC = (char) 65535;
        log("getAndAdd", "" + (char) SC.getAndAdd((char) 5) + " " + sC);
        log("getAndAdd", "" + (char) SC.getAndAdd((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndAddAcquire", "" + (char) SC.getAndAddAcquire((char) 5) + " " + sC);
        log("getAndAddAcquire", "" + (char) SC.getAndAddAcquire((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndAddRelease", "" + (char) SC.getAndAddRelease((char) 5) + " " + sC);
        log("getAndAddRelease", "" + (char) SC.getAndAddRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseOr", "" + (char) SC.getAndBitwiseOr((char) 5) + " " + sC);
        log("getAndBitwiseOr", "" + (char) SC.getAndBitwiseOr((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseOrRelease", "" + (char) SC.getAndBitwiseOrRelease((char) 5) + " " + sC);
        log("getAndBitwiseOrRelease", "" + (char) SC.getAndBitwiseOrRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseOrAcquire", "" + (char) SC.getAndBitwiseOrAcquire((char) 5) + " " + sC);
        log("getAndBitwiseOrAcquire", "" + (char) SC.getAndBitwiseOrAcquire((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseAnd", "" + (char) SC.getAndBitwiseAnd((char) 5) + " " + sC);
        log("getAndBitwiseAnd", "" + (char) SC.getAndBitwiseAnd((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseAndRelease", "" + (char) SC.getAndBitwiseAndRelease((char) 5) + " " + sC);
        log("getAndBitwiseAndRelease", "" + (char) SC.getAndBitwiseAndRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseAndAcquire", "" + (char) SC.getAndBitwiseAndAcquire((char) 5) + " " + sC);
        log("getAndBitwiseAndAcquire", "" + (char) SC.getAndBitwiseAndAcquire((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseXor", "" + (char) SC.getAndBitwiseXor((char) 5) + " " + sC);
        log("getAndBitwiseXor", "" + (char) SC.getAndBitwiseXor((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseXorRelease", "" + (char) SC.getAndBitwiseXorRelease((char) 5) + " " + sC);
        log("getAndBitwiseXorRelease", "" + (char) SC.getAndBitwiseXorRelease((char) 9) + " " + sC);
        sC = (char) 65535;
        log("getAndBitwiseXorAcquire", "" + (char) SC.getAndBitwiseXorAcquire((char) 5) + " " + sC);
        log("getAndBitwiseXorAcquire", "" + (char) SC.getAndBitwiseXorAcquire((char) 9) + " " + sC);
    }

    private static void instanceS(VarHandleModes o) {
        IS.set(o, (short) 32767); log("set", "" + o.iS);
        IS.set(o, (short) 5); log("set", "" + o.iS);
        IS.setVolatile(o, (short) 32767); log("setVolatile", "" + o.iS);
        IS.setVolatile(o, (short) 5); log("setVolatile", "" + o.iS);
        IS.setRelease(o, (short) 32767); log("setRelease", "" + o.iS);
        IS.setRelease(o, (short) 5); log("setRelease", "" + o.iS);
        IS.setOpaque(o, (short) 32767); log("setOpaque", "" + o.iS);
        IS.setOpaque(o, (short) 5); log("setOpaque", "" + o.iS);
        log("get", "" + (short) IS.get(o));
        log("getVolatile", "" + (short) IS.getVolatile(o));
        log("getAcquire", "" + (short) IS.getAcquire(o));
        log("getOpaque", "" + (short) IS.getOpaque(o));
        o.iS = (short) 32767; log("compareAndSet", "" + IS.compareAndSet(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndSet", "" + IS.compareAndSet(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSetPlain", "" + IS.weakCompareAndSetPlain(o, (short) 5, (short) -9) + " " + o.iS);
        while (!IS.weakCompareAndSetPlain(o, (short) 32767, (short) -9)) { } log("weakCompareAndSetPlain", "" + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSet", "" + IS.weakCompareAndSet(o, (short) 5, (short) -9) + " " + o.iS);
        while (!IS.weakCompareAndSet(o, (short) 32767, (short) -9)) { } log("weakCompareAndSet", "" + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSetAcquire", "" + IS.weakCompareAndSetAcquire(o, (short) 5, (short) -9) + " " + o.iS);
        while (!IS.weakCompareAndSetAcquire(o, (short) 32767, (short) -9)) { } log("weakCompareAndSetAcquire", "" + o.iS);
        o.iS = (short) 32767; log("weakCompareAndSetRelease", "" + IS.weakCompareAndSetRelease(o, (short) 5, (short) -9) + " " + o.iS);
        while (!IS.weakCompareAndSetRelease(o, (short) 32767, (short) -9)) { } log("weakCompareAndSetRelease", "" + o.iS);
        o.iS = (short) 32767; log("compareAndExchange", "" + (short) IS.compareAndExchange(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndExchange", "" + (short) IS.compareAndExchange(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("compareAndExchangeAcquire", "" + (short) IS.compareAndExchangeAcquire(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndExchangeAcquire", "" + (short) IS.compareAndExchangeAcquire(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("compareAndExchangeRelease", "" + (short) IS.compareAndExchangeRelease(o, (short) 5, (short) -9) + " " + o.iS);
        log("compareAndExchangeRelease", "" + (short) IS.compareAndExchangeRelease(o, (short) 32767, (short) -9) + " " + o.iS);
        o.iS = (short) 32767; log("getAndSet", "" + (short) IS.getAndSet(o, (short) 5) + " " + o.iS);
        o.iS = (short) 32767; log("getAndSetAcquire", "" + (short) IS.getAndSetAcquire(o, (short) 5) + " " + o.iS);
        o.iS = (short) 32767; log("getAndSetRelease", "" + (short) IS.getAndSetRelease(o, (short) 5) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndAdd", "" + (short) IS.getAndAdd(o, (short) 5) + " " + o.iS);
        log("getAndAdd", "" + (short) IS.getAndAdd(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndAddAcquire", "" + (short) IS.getAndAddAcquire(o, (short) 5) + " " + o.iS);
        log("getAndAddAcquire", "" + (short) IS.getAndAddAcquire(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndAddRelease", "" + (short) IS.getAndAddRelease(o, (short) 5) + " " + o.iS);
        log("getAndAddRelease", "" + (short) IS.getAndAddRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseOr", "" + (short) IS.getAndBitwiseOr(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseOr", "" + (short) IS.getAndBitwiseOr(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseOrRelease", "" + (short) IS.getAndBitwiseOrRelease(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseOrRelease", "" + (short) IS.getAndBitwiseOrRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseOrAcquire", "" + (short) IS.getAndBitwiseOrAcquire(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseOrAcquire", "" + (short) IS.getAndBitwiseOrAcquire(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseAnd", "" + (short) IS.getAndBitwiseAnd(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseAnd", "" + (short) IS.getAndBitwiseAnd(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseAndRelease", "" + (short) IS.getAndBitwiseAndRelease(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseAndRelease", "" + (short) IS.getAndBitwiseAndRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseAndAcquire", "" + (short) IS.getAndBitwiseAndAcquire(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseAndAcquire", "" + (short) IS.getAndBitwiseAndAcquire(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseXor", "" + (short) IS.getAndBitwiseXor(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseXor", "" + (short) IS.getAndBitwiseXor(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseXorRelease", "" + (short) IS.getAndBitwiseXorRelease(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseXorRelease", "" + (short) IS.getAndBitwiseXorRelease(o, (short) -9) + " " + o.iS);
        o.iS = (short) 32767;
        log("getAndBitwiseXorAcquire", "" + (short) IS.getAndBitwiseXorAcquire(o, (short) 5) + " " + o.iS);
        log("getAndBitwiseXorAcquire", "" + (short) IS.getAndBitwiseXorAcquire(o, (short) -9) + " " + o.iS);
    }

    private static void staticS() {
        SS.set((short) 32767); log("set", "" + sS);
        SS.set((short) 5); log("set", "" + sS);
        SS.setVolatile((short) 32767); log("setVolatile", "" + sS);
        SS.setVolatile((short) 5); log("setVolatile", "" + sS);
        SS.setRelease((short) 32767); log("setRelease", "" + sS);
        SS.setRelease((short) 5); log("setRelease", "" + sS);
        SS.setOpaque((short) 32767); log("setOpaque", "" + sS);
        SS.setOpaque((short) 5); log("setOpaque", "" + sS);
        log("get", "" + (short) SS.get());
        log("getVolatile", "" + (short) SS.getVolatile());
        log("getAcquire", "" + (short) SS.getAcquire());
        log("getOpaque", "" + (short) SS.getOpaque());
        sS = (short) 32767; log("compareAndSet", "" + SS.compareAndSet((short) 5, (short) -9) + " " + sS);
        log("compareAndSet", "" + SS.compareAndSet((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("weakCompareAndSetPlain", "" + SS.weakCompareAndSetPlain((short) 5, (short) -9) + " " + sS);
        while (!SS.weakCompareAndSetPlain((short) 32767, (short) -9)) { } log("weakCompareAndSetPlain", "" + sS);
        sS = (short) 32767; log("weakCompareAndSet", "" + SS.weakCompareAndSet((short) 5, (short) -9) + " " + sS);
        while (!SS.weakCompareAndSet((short) 32767, (short) -9)) { } log("weakCompareAndSet", "" + sS);
        sS = (short) 32767; log("weakCompareAndSetAcquire", "" + SS.weakCompareAndSetAcquire((short) 5, (short) -9) + " " + sS);
        while (!SS.weakCompareAndSetAcquire((short) 32767, (short) -9)) { } log("weakCompareAndSetAcquire", "" + sS);
        sS = (short) 32767; log("weakCompareAndSetRelease", "" + SS.weakCompareAndSetRelease((short) 5, (short) -9) + " " + sS);
        while (!SS.weakCompareAndSetRelease((short) 32767, (short) -9)) { } log("weakCompareAndSetRelease", "" + sS);
        sS = (short) 32767; log("compareAndExchange", "" + (short) SS.compareAndExchange((short) 5, (short) -9) + " " + sS);
        log("compareAndExchange", "" + (short) SS.compareAndExchange((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("compareAndExchangeAcquire", "" + (short) SS.compareAndExchangeAcquire((short) 5, (short) -9) + " " + sS);
        log("compareAndExchangeAcquire", "" + (short) SS.compareAndExchangeAcquire((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("compareAndExchangeRelease", "" + (short) SS.compareAndExchangeRelease((short) 5, (short) -9) + " " + sS);
        log("compareAndExchangeRelease", "" + (short) SS.compareAndExchangeRelease((short) 32767, (short) -9) + " " + sS);
        sS = (short) 32767; log("getAndSet", "" + (short) SS.getAndSet((short) 5) + " " + sS);
        sS = (short) 32767; log("getAndSetAcquire", "" + (short) SS.getAndSetAcquire((short) 5) + " " + sS);
        sS = (short) 32767; log("getAndSetRelease", "" + (short) SS.getAndSetRelease((short) 5) + " " + sS);
        sS = (short) 32767;
        log("getAndAdd", "" + (short) SS.getAndAdd((short) 5) + " " + sS);
        log("getAndAdd", "" + (short) SS.getAndAdd((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndAddAcquire", "" + (short) SS.getAndAddAcquire((short) 5) + " " + sS);
        log("getAndAddAcquire", "" + (short) SS.getAndAddAcquire((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndAddRelease", "" + (short) SS.getAndAddRelease((short) 5) + " " + sS);
        log("getAndAddRelease", "" + (short) SS.getAndAddRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseOr", "" + (short) SS.getAndBitwiseOr((short) 5) + " " + sS);
        log("getAndBitwiseOr", "" + (short) SS.getAndBitwiseOr((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseOrRelease", "" + (short) SS.getAndBitwiseOrRelease((short) 5) + " " + sS);
        log("getAndBitwiseOrRelease", "" + (short) SS.getAndBitwiseOrRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseOrAcquire", "" + (short) SS.getAndBitwiseOrAcquire((short) 5) + " " + sS);
        log("getAndBitwiseOrAcquire", "" + (short) SS.getAndBitwiseOrAcquire((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseAnd", "" + (short) SS.getAndBitwiseAnd((short) 5) + " " + sS);
        log("getAndBitwiseAnd", "" + (short) SS.getAndBitwiseAnd((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseAndRelease", "" + (short) SS.getAndBitwiseAndRelease((short) 5) + " " + sS);
        log("getAndBitwiseAndRelease", "" + (short) SS.getAndBitwiseAndRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseAndAcquire", "" + (short) SS.getAndBitwiseAndAcquire((short) 5) + " " + sS);
        log("getAndBitwiseAndAcquire", "" + (short) SS.getAndBitwiseAndAcquire((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseXor", "" + (short) SS.getAndBitwiseXor((short) 5) + " " + sS);
        log("getAndBitwiseXor", "" + (short) SS.getAndBitwiseXor((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseXorRelease", "" + (short) SS.getAndBitwiseXorRelease((short) 5) + " " + sS);
        log("getAndBitwiseXorRelease", "" + (short) SS.getAndBitwiseXorRelease((short) -9) + " " + sS);
        sS = (short) 32767;
        log("getAndBitwiseXorAcquire", "" + (short) SS.getAndBitwiseXorAcquire((short) 5) + " " + sS);
        log("getAndBitwiseXorAcquire", "" + (short) SS.getAndBitwiseXorAcquire((short) -9) + " " + sS);
    }

    private static void instanceF(VarHandleModes o) {
        IF.set(o, -0.0f); log("set", "" + o.iF);
        IF.set(o, 5.5f); log("set", "" + o.iF);
        IF.setVolatile(o, -0.0f); log("setVolatile", "" + o.iF);
        IF.setVolatile(o, 5.5f); log("setVolatile", "" + o.iF);
        IF.setRelease(o, -0.0f); log("setRelease", "" + o.iF);
        IF.setRelease(o, 5.5f); log("setRelease", "" + o.iF);
        IF.setOpaque(o, -0.0f); log("setOpaque", "" + o.iF);
        IF.setOpaque(o, 5.5f); log("setOpaque", "" + o.iF);
        log("get", "" + (float) IF.get(o));
        log("getVolatile", "" + (float) IF.getVolatile(o));
        log("getAcquire", "" + (float) IF.getAcquire(o));
        log("getOpaque", "" + (float) IF.getOpaque(o));
        o.iF = -0.0f; log("compareAndSet", "" + IF.compareAndSet(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndSet", "" + IF.compareAndSet(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("weakCompareAndSetPlain", "" + IF.weakCompareAndSetPlain(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!IF.weakCompareAndSetPlain(o, -0.0f, Float.NaN)) { } log("weakCompareAndSetPlain", "" + o.iF);
        o.iF = -0.0f; log("weakCompareAndSet", "" + IF.weakCompareAndSet(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!IF.weakCompareAndSet(o, -0.0f, Float.NaN)) { } log("weakCompareAndSet", "" + o.iF);
        o.iF = -0.0f; log("weakCompareAndSetAcquire", "" + IF.weakCompareAndSetAcquire(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!IF.weakCompareAndSetAcquire(o, -0.0f, Float.NaN)) { } log("weakCompareAndSetAcquire", "" + o.iF);
        o.iF = -0.0f; log("weakCompareAndSetRelease", "" + IF.weakCompareAndSetRelease(o, 5.5f, Float.NaN) + " " + o.iF);
        while (!IF.weakCompareAndSetRelease(o, -0.0f, Float.NaN)) { } log("weakCompareAndSetRelease", "" + o.iF);
        o.iF = -0.0f; log("compareAndExchange", "" + (float) IF.compareAndExchange(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndExchange", "" + (float) IF.compareAndExchange(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("compareAndExchangeAcquire", "" + (float) IF.compareAndExchangeAcquire(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndExchangeAcquire", "" + (float) IF.compareAndExchangeAcquire(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("compareAndExchangeRelease", "" + (float) IF.compareAndExchangeRelease(o, 5.5f, Float.NaN) + " " + o.iF);
        log("compareAndExchangeRelease", "" + (float) IF.compareAndExchangeRelease(o, -0.0f, Float.NaN) + " " + o.iF);
        o.iF = -0.0f; log("getAndSet", "" + (float) IF.getAndSet(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f; log("getAndSetAcquire", "" + (float) IF.getAndSetAcquire(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f; log("getAndSetRelease", "" + (float) IF.getAndSetRelease(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        log("getAndAdd", "" + (float) IF.getAndAdd(o, 5.5f) + " " + o.iF);
        log("getAndAdd", "" + (float) IF.getAndAdd(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        log("getAndAddAcquire", "" + (float) IF.getAndAddAcquire(o, 5.5f) + " " + o.iF);
        log("getAndAddAcquire", "" + (float) IF.getAndAddAcquire(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        log("getAndAddRelease", "" + (float) IF.getAndAddRelease(o, 5.5f) + " " + o.iF);
        log("getAndAddRelease", "" + (float) IF.getAndAddRelease(o, 5.5f) + " " + o.iF);
        o.iF = -0.0f;
        try { IF.getAndBitwiseOr(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseOrRelease(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseOrAcquire(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseAnd(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseAndRelease(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseAndAcquire(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseXor(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseXorRelease(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        o.iF = -0.0f;
        try { IF.getAndBitwiseXorAcquire(o, 5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void staticF() {
        SF.set(-0.0f); log("set", "" + sF);
        SF.set(5.5f); log("set", "" + sF);
        SF.setVolatile(-0.0f); log("setVolatile", "" + sF);
        SF.setVolatile(5.5f); log("setVolatile", "" + sF);
        SF.setRelease(-0.0f); log("setRelease", "" + sF);
        SF.setRelease(5.5f); log("setRelease", "" + sF);
        SF.setOpaque(-0.0f); log("setOpaque", "" + sF);
        SF.setOpaque(5.5f); log("setOpaque", "" + sF);
        log("get", "" + (float) SF.get());
        log("getVolatile", "" + (float) SF.getVolatile());
        log("getAcquire", "" + (float) SF.getAcquire());
        log("getOpaque", "" + (float) SF.getOpaque());
        sF = -0.0f; log("compareAndSet", "" + SF.compareAndSet(5.5f, Float.NaN) + " " + sF);
        log("compareAndSet", "" + SF.compareAndSet(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("weakCompareAndSetPlain", "" + SF.weakCompareAndSetPlain(5.5f, Float.NaN) + " " + sF);
        while (!SF.weakCompareAndSetPlain(-0.0f, Float.NaN)) { } log("weakCompareAndSetPlain", "" + sF);
        sF = -0.0f; log("weakCompareAndSet", "" + SF.weakCompareAndSet(5.5f, Float.NaN) + " " + sF);
        while (!SF.weakCompareAndSet(-0.0f, Float.NaN)) { } log("weakCompareAndSet", "" + sF);
        sF = -0.0f; log("weakCompareAndSetAcquire", "" + SF.weakCompareAndSetAcquire(5.5f, Float.NaN) + " " + sF);
        while (!SF.weakCompareAndSetAcquire(-0.0f, Float.NaN)) { } log("weakCompareAndSetAcquire", "" + sF);
        sF = -0.0f; log("weakCompareAndSetRelease", "" + SF.weakCompareAndSetRelease(5.5f, Float.NaN) + " " + sF);
        while (!SF.weakCompareAndSetRelease(-0.0f, Float.NaN)) { } log("weakCompareAndSetRelease", "" + sF);
        sF = -0.0f; log("compareAndExchange", "" + (float) SF.compareAndExchange(5.5f, Float.NaN) + " " + sF);
        log("compareAndExchange", "" + (float) SF.compareAndExchange(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("compareAndExchangeAcquire", "" + (float) SF.compareAndExchangeAcquire(5.5f, Float.NaN) + " " + sF);
        log("compareAndExchangeAcquire", "" + (float) SF.compareAndExchangeAcquire(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("compareAndExchangeRelease", "" + (float) SF.compareAndExchangeRelease(5.5f, Float.NaN) + " " + sF);
        log("compareAndExchangeRelease", "" + (float) SF.compareAndExchangeRelease(-0.0f, Float.NaN) + " " + sF);
        sF = -0.0f; log("getAndSet", "" + (float) SF.getAndSet(5.5f) + " " + sF);
        sF = -0.0f; log("getAndSetAcquire", "" + (float) SF.getAndSetAcquire(5.5f) + " " + sF);
        sF = -0.0f; log("getAndSetRelease", "" + (float) SF.getAndSetRelease(5.5f) + " " + sF);
        sF = -0.0f;
        log("getAndAdd", "" + (float) SF.getAndAdd(5.5f) + " " + sF);
        log("getAndAdd", "" + (float) SF.getAndAdd(5.5f) + " " + sF);
        sF = -0.0f;
        log("getAndAddAcquire", "" + (float) SF.getAndAddAcquire(5.5f) + " " + sF);
        log("getAndAddAcquire", "" + (float) SF.getAndAddAcquire(5.5f) + " " + sF);
        sF = -0.0f;
        log("getAndAddRelease", "" + (float) SF.getAndAddRelease(5.5f) + " " + sF);
        log("getAndAddRelease", "" + (float) SF.getAndAddRelease(5.5f) + " " + sF);
        sF = -0.0f;
        try { SF.getAndBitwiseOr(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseOrRelease(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseOrAcquire(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseAnd(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseAndRelease(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseAndAcquire(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseXor(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseXorRelease(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        sF = -0.0f;
        try { SF.getAndBitwiseXorAcquire(5.5f); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void instanceD(VarHandleModes o) {
        ID.set(o, 0.0); log("set", "" + o.iD);
        ID.set(o, 5.5); log("set", "" + o.iD);
        ID.setVolatile(o, 0.0); log("setVolatile", "" + o.iD);
        ID.setVolatile(o, 5.5); log("setVolatile", "" + o.iD);
        ID.setRelease(o, 0.0); log("setRelease", "" + o.iD);
        ID.setRelease(o, 5.5); log("setRelease", "" + o.iD);
        ID.setOpaque(o, 0.0); log("setOpaque", "" + o.iD);
        ID.setOpaque(o, 5.5); log("setOpaque", "" + o.iD);
        log("get", "" + (double) ID.get(o));
        log("getVolatile", "" + (double) ID.getVolatile(o));
        log("getAcquire", "" + (double) ID.getAcquire(o));
        log("getOpaque", "" + (double) ID.getOpaque(o));
        o.iD = 0.0; log("compareAndSet", "" + ID.compareAndSet(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndSet", "" + ID.compareAndSet(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("weakCompareAndSetPlain", "" + ID.weakCompareAndSetPlain(o, 5.5, Double.NaN) + " " + o.iD);
        while (!ID.weakCompareAndSetPlain(o, 0.0, Double.NaN)) { } log("weakCompareAndSetPlain", "" + o.iD);
        o.iD = 0.0; log("weakCompareAndSet", "" + ID.weakCompareAndSet(o, 5.5, Double.NaN) + " " + o.iD);
        while (!ID.weakCompareAndSet(o, 0.0, Double.NaN)) { } log("weakCompareAndSet", "" + o.iD);
        o.iD = 0.0; log("weakCompareAndSetAcquire", "" + ID.weakCompareAndSetAcquire(o, 5.5, Double.NaN) + " " + o.iD);
        while (!ID.weakCompareAndSetAcquire(o, 0.0, Double.NaN)) { } log("weakCompareAndSetAcquire", "" + o.iD);
        o.iD = 0.0; log("weakCompareAndSetRelease", "" + ID.weakCompareAndSetRelease(o, 5.5, Double.NaN) + " " + o.iD);
        while (!ID.weakCompareAndSetRelease(o, 0.0, Double.NaN)) { } log("weakCompareAndSetRelease", "" + o.iD);
        o.iD = 0.0; log("compareAndExchange", "" + (double) ID.compareAndExchange(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndExchange", "" + (double) ID.compareAndExchange(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("compareAndExchangeAcquire", "" + (double) ID.compareAndExchangeAcquire(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndExchangeAcquire", "" + (double) ID.compareAndExchangeAcquire(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("compareAndExchangeRelease", "" + (double) ID.compareAndExchangeRelease(o, 5.5, Double.NaN) + " " + o.iD);
        log("compareAndExchangeRelease", "" + (double) ID.compareAndExchangeRelease(o, 0.0, Double.NaN) + " " + o.iD);
        o.iD = 0.0; log("getAndSet", "" + (double) ID.getAndSet(o, 5.5) + " " + o.iD);
        o.iD = 0.0; log("getAndSetAcquire", "" + (double) ID.getAndSetAcquire(o, 5.5) + " " + o.iD);
        o.iD = 0.0; log("getAndSetRelease", "" + (double) ID.getAndSetRelease(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        log("getAndAdd", "" + (double) ID.getAndAdd(o, 5.5) + " " + o.iD);
        log("getAndAdd", "" + (double) ID.getAndAdd(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        log("getAndAddAcquire", "" + (double) ID.getAndAddAcquire(o, 5.5) + " " + o.iD);
        log("getAndAddAcquire", "" + (double) ID.getAndAddAcquire(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        log("getAndAddRelease", "" + (double) ID.getAndAddRelease(o, 5.5) + " " + o.iD);
        log("getAndAddRelease", "" + (double) ID.getAndAddRelease(o, 5.5) + " " + o.iD);
        o.iD = 0.0;
        try { ID.getAndBitwiseOr(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseOrRelease(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseOrAcquire(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseAnd(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseAndRelease(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseAndAcquire(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseXor(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseXorRelease(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        o.iD = 0.0;
        try { ID.getAndBitwiseXorAcquire(o, 5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void staticD() {
        SD.set(0.0); log("set", "" + sD);
        SD.set(5.5); log("set", "" + sD);
        SD.setVolatile(0.0); log("setVolatile", "" + sD);
        SD.setVolatile(5.5); log("setVolatile", "" + sD);
        SD.setRelease(0.0); log("setRelease", "" + sD);
        SD.setRelease(5.5); log("setRelease", "" + sD);
        SD.setOpaque(0.0); log("setOpaque", "" + sD);
        SD.setOpaque(5.5); log("setOpaque", "" + sD);
        log("get", "" + (double) SD.get());
        log("getVolatile", "" + (double) SD.getVolatile());
        log("getAcquire", "" + (double) SD.getAcquire());
        log("getOpaque", "" + (double) SD.getOpaque());
        sD = 0.0; log("compareAndSet", "" + SD.compareAndSet(5.5, Double.NaN) + " " + sD);
        log("compareAndSet", "" + SD.compareAndSet(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("weakCompareAndSetPlain", "" + SD.weakCompareAndSetPlain(5.5, Double.NaN) + " " + sD);
        while (!SD.weakCompareAndSetPlain(0.0, Double.NaN)) { } log("weakCompareAndSetPlain", "" + sD);
        sD = 0.0; log("weakCompareAndSet", "" + SD.weakCompareAndSet(5.5, Double.NaN) + " " + sD);
        while (!SD.weakCompareAndSet(0.0, Double.NaN)) { } log("weakCompareAndSet", "" + sD);
        sD = 0.0; log("weakCompareAndSetAcquire", "" + SD.weakCompareAndSetAcquire(5.5, Double.NaN) + " " + sD);
        while (!SD.weakCompareAndSetAcquire(0.0, Double.NaN)) { } log("weakCompareAndSetAcquire", "" + sD);
        sD = 0.0; log("weakCompareAndSetRelease", "" + SD.weakCompareAndSetRelease(5.5, Double.NaN) + " " + sD);
        while (!SD.weakCompareAndSetRelease(0.0, Double.NaN)) { } log("weakCompareAndSetRelease", "" + sD);
        sD = 0.0; log("compareAndExchange", "" + (double) SD.compareAndExchange(5.5, Double.NaN) + " " + sD);
        log("compareAndExchange", "" + (double) SD.compareAndExchange(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("compareAndExchangeAcquire", "" + (double) SD.compareAndExchangeAcquire(5.5, Double.NaN) + " " + sD);
        log("compareAndExchangeAcquire", "" + (double) SD.compareAndExchangeAcquire(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("compareAndExchangeRelease", "" + (double) SD.compareAndExchangeRelease(5.5, Double.NaN) + " " + sD);
        log("compareAndExchangeRelease", "" + (double) SD.compareAndExchangeRelease(0.0, Double.NaN) + " " + sD);
        sD = 0.0; log("getAndSet", "" + (double) SD.getAndSet(5.5) + " " + sD);
        sD = 0.0; log("getAndSetAcquire", "" + (double) SD.getAndSetAcquire(5.5) + " " + sD);
        sD = 0.0; log("getAndSetRelease", "" + (double) SD.getAndSetRelease(5.5) + " " + sD);
        sD = 0.0;
        log("getAndAdd", "" + (double) SD.getAndAdd(5.5) + " " + sD);
        log("getAndAdd", "" + (double) SD.getAndAdd(5.5) + " " + sD);
        sD = 0.0;
        log("getAndAddAcquire", "" + (double) SD.getAndAddAcquire(5.5) + " " + sD);
        log("getAndAddAcquire", "" + (double) SD.getAndAddAcquire(5.5) + " " + sD);
        sD = 0.0;
        log("getAndAddRelease", "" + (double) SD.getAndAddRelease(5.5) + " " + sD);
        log("getAndAddRelease", "" + (double) SD.getAndAddRelease(5.5) + " " + sD);
        sD = 0.0;
        try { SD.getAndBitwiseOr(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseOrRelease(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseOrAcquire(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseAnd(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseAndRelease(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseAndAcquire(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseXor(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseXorRelease(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        sD = 0.0;
        try { SD.getAndBitwiseXorAcquire(5.5); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void instanceR(VarHandleModes o) {
        IR.set(o, "a"); log("set", "" + o.iR);
        IR.set(o, "b"); log("set", "" + o.iR);
        IR.setVolatile(o, "a"); log("setVolatile", "" + o.iR);
        IR.setVolatile(o, "b"); log("setVolatile", "" + o.iR);
        IR.setRelease(o, "a"); log("setRelease", "" + o.iR);
        IR.setRelease(o, "b"); log("setRelease", "" + o.iR);
        IR.setOpaque(o, "a"); log("setOpaque", "" + o.iR);
        IR.setOpaque(o, "b"); log("setOpaque", "" + o.iR);
        log("get", "" + (String) IR.get(o));
        log("getVolatile", "" + (String) IR.getVolatile(o));
        log("getAcquire", "" + (String) IR.getAcquire(o));
        log("getOpaque", "" + (String) IR.getOpaque(o));
        o.iR = "a"; log("compareAndSet", "" + IR.compareAndSet(o, "b", "c") + " " + o.iR);
        log("compareAndSet", "" + IR.compareAndSet(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("weakCompareAndSetPlain", "" + IR.weakCompareAndSetPlain(o, "b", "c") + " " + o.iR);
        while (!IR.weakCompareAndSetPlain(o, "a", "c")) { } log("weakCompareAndSetPlain", "" + o.iR);
        o.iR = "a"; log("weakCompareAndSet", "" + IR.weakCompareAndSet(o, "b", "c") + " " + o.iR);
        while (!IR.weakCompareAndSet(o, "a", "c")) { } log("weakCompareAndSet", "" + o.iR);
        o.iR = "a"; log("weakCompareAndSetAcquire", "" + IR.weakCompareAndSetAcquire(o, "b", "c") + " " + o.iR);
        while (!IR.weakCompareAndSetAcquire(o, "a", "c")) { } log("weakCompareAndSetAcquire", "" + o.iR);
        o.iR = "a"; log("weakCompareAndSetRelease", "" + IR.weakCompareAndSetRelease(o, "b", "c") + " " + o.iR);
        while (!IR.weakCompareAndSetRelease(o, "a", "c")) { } log("weakCompareAndSetRelease", "" + o.iR);
        o.iR = "a"; log("compareAndExchange", "" + (String) IR.compareAndExchange(o, "b", "c") + " " + o.iR);
        log("compareAndExchange", "" + (String) IR.compareAndExchange(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("compareAndExchangeAcquire", "" + (String) IR.compareAndExchangeAcquire(o, "b", "c") + " " + o.iR);
        log("compareAndExchangeAcquire", "" + (String) IR.compareAndExchangeAcquire(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("compareAndExchangeRelease", "" + (String) IR.compareAndExchangeRelease(o, "b", "c") + " " + o.iR);
        log("compareAndExchangeRelease", "" + (String) IR.compareAndExchangeRelease(o, "a", "c") + " " + o.iR);
        o.iR = "a"; log("getAndSet", "" + (String) IR.getAndSet(o, "b") + " " + o.iR);
        o.iR = "a"; log("getAndSetAcquire", "" + (String) IR.getAndSetAcquire(o, "b") + " " + o.iR);
        o.iR = "a"; log("getAndSetRelease", "" + (String) IR.getAndSetRelease(o, "b") + " " + o.iR);
        o.iR = "a";
        try { IR.getAndAdd(o, "b"); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndAddAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndAddRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseOr(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseOrRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseOrAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseAnd(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseAndRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseAndAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseXor(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseXorRelease(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        o.iR = "a";
        try { IR.getAndBitwiseXorAcquire(o, "b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    private static void staticR() {
        SR.set("a"); log("set", "" + sR);
        SR.set("b"); log("set", "" + sR);
        SR.setVolatile("a"); log("setVolatile", "" + sR);
        SR.setVolatile("b"); log("setVolatile", "" + sR);
        SR.setRelease("a"); log("setRelease", "" + sR);
        SR.setRelease("b"); log("setRelease", "" + sR);
        SR.setOpaque("a"); log("setOpaque", "" + sR);
        SR.setOpaque("b"); log("setOpaque", "" + sR);
        log("get", "" + (String) SR.get());
        log("getVolatile", "" + (String) SR.getVolatile());
        log("getAcquire", "" + (String) SR.getAcquire());
        log("getOpaque", "" + (String) SR.getOpaque());
        sR = "a"; log("compareAndSet", "" + SR.compareAndSet("b", "c") + " " + sR);
        log("compareAndSet", "" + SR.compareAndSet("a", "c") + " " + sR);
        sR = "a"; log("weakCompareAndSetPlain", "" + SR.weakCompareAndSetPlain("b", "c") + " " + sR);
        while (!SR.weakCompareAndSetPlain("a", "c")) { } log("weakCompareAndSetPlain", "" + sR);
        sR = "a"; log("weakCompareAndSet", "" + SR.weakCompareAndSet("b", "c") + " " + sR);
        while (!SR.weakCompareAndSet("a", "c")) { } log("weakCompareAndSet", "" + sR);
        sR = "a"; log("weakCompareAndSetAcquire", "" + SR.weakCompareAndSetAcquire("b", "c") + " " + sR);
        while (!SR.weakCompareAndSetAcquire("a", "c")) { } log("weakCompareAndSetAcquire", "" + sR);
        sR = "a"; log("weakCompareAndSetRelease", "" + SR.weakCompareAndSetRelease("b", "c") + " " + sR);
        while (!SR.weakCompareAndSetRelease("a", "c")) { } log("weakCompareAndSetRelease", "" + sR);
        sR = "a"; log("compareAndExchange", "" + (String) SR.compareAndExchange("b", "c") + " " + sR);
        log("compareAndExchange", "" + (String) SR.compareAndExchange("a", "c") + " " + sR);
        sR = "a"; log("compareAndExchangeAcquire", "" + (String) SR.compareAndExchangeAcquire("b", "c") + " " + sR);
        log("compareAndExchangeAcquire", "" + (String) SR.compareAndExchangeAcquire("a", "c") + " " + sR);
        sR = "a"; log("compareAndExchangeRelease", "" + (String) SR.compareAndExchangeRelease("b", "c") + " " + sR);
        log("compareAndExchangeRelease", "" + (String) SR.compareAndExchangeRelease("a", "c") + " " + sR);
        sR = "a"; log("getAndSet", "" + (String) SR.getAndSet("b") + " " + sR);
        sR = "a"; log("getAndSetAcquire", "" + (String) SR.getAndSetAcquire("b") + " " + sR);
        sR = "a"; log("getAndSetRelease", "" + (String) SR.getAndSetRelease("b") + " " + sR);
        sR = "a";
        try { SR.getAndAdd("b"); } catch (UnsupportedOperationException e) { log("getAndAdd", e.getMessage()); }
        sR = "a";
        try { SR.getAndAddAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndAddAcquire", e.getMessage()); }
        sR = "a";
        try { SR.getAndAddRelease("b"); } catch (UnsupportedOperationException e) { log("getAndAddRelease", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseOr("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOr", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseOrRelease("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrRelease", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseOrAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseOrAcquire", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseAnd("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAnd", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseAndRelease("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndRelease", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseAndAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseAndAcquire", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseXor("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXor", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseXorRelease("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorRelease", e.getMessage()); }
        sR = "a";
        try { SR.getAndBitwiseXorAcquire("b"); } catch (UnsupportedOperationException e) { log("getAndBitwiseXorAcquire", e.getMessage()); }
    }

    public static void main(String[] args) {
        instanceI(new VarHandleModes());
        staticI();
        instanceJ(new VarHandleModes());
        staticJ();
        instanceZ(new VarHandleModes());
        staticZ();
        instanceB(new VarHandleModes());
        staticB();
        instanceC(new VarHandleModes());
        staticC();
        instanceS(new VarHandleModes());
        staticS();
        instanceF(new VarHandleModes());
        staticF();
        instanceD(new VarHandleModes());
        staticD();
        instanceR(new VarHandleModes());
        staticR();
        System.out.print(LOG);
    }
}
