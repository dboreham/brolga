import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import static java.lang.foreign.ValueLayout.*;

// C calls Java back, from C that keeps no frame pointer.
public class ForeignUpcalls {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());
    static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();

    static MethodHandle down(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIB.find(name).orElseThrow(), descriptor);
    }

    static MemorySegment stub(String name, FunctionDescriptor descriptor, Arena arena) throws Exception {
        MethodHandle target = LOOKUP.findStatic(ForeignUpcalls.class, name, descriptor.toMethodType());
        return LINKER.upcallStub(target, descriptor, arena);
    }

    record Item(int key, String name) {}

    static final FunctionDescriptor COMPARE = FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_LONG);
    static final FunctionDescriptor UNARY = FunctionDescriptor.of(JAVA_LONG, JAVA_LONG);
    static final FunctionDescriptor ACTION = FunctionDescriptor.ofVoid();

    static int calls;
    static boolean nesting;

    // Each comparison allocates and keeps what it made across a collection.
    static int compare(long a, long b) {
        Item first = new Item((int) a, "item " + a);
        List<Item> more = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            more.add(new Item((int) b, "item " + b));
        }
        if (++calls % 7 == 0) {
            System.gc();
        }
        if (!nesting && calls % 11 == 0) {
            nesting = true;
            try {
                sort("sort_junk", 5);
            } finally {
                nesting = false;
            }
        }
        if (!first.name().equals("item " + a) || !more.get(3).name().equals("item " + b)) {
            throw new AssertionError("lost an object");
        }
        return Integer.compare(first.key(), more.get(3).key());
    }

    static String sort(String how, int count) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment items = arena.allocate(JAVA_LONG, count);
            for (int i = 0; i < count; i++) {
                items.setAtIndex(JAVA_LONG, i, (i * 37 + 11) % 101);
            }
            Item own = new Item(count, "own " + count);
            var sorter = down(how, FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
            MemorySegment by = stub("compare", COMPARE, arena);
            String inner = "inner " + how;
            sorter.invokeExact(items, (long) count, by);
            StringBuilder out = new StringBuilder(own.name()).append(", ").append(inner).append(':');
            for (int i = 0; i < count; i++) {
                out.append(' ').append(items.getAtIndex(JAVA_LONG, i));
            }
            return out.toString();
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static void sorts() {
        for (String how : new String[] {"sort_plain", "sort_junk"}) {
            Item above = new Item(1, "above " + how);
            System.out.println(sort(how, 30));
            System.out.println(above.name());
        }
    }

    static long triple(long x) {
        return new Item((int) x, "x").key() * 3L;
    }

    static long pair(Item a, long x, Item b, long y) {
        return a.key() * 1000 + x * 100 + b.key() * 10 + y;
    }

    // Two calls on one line, each with other live objects, and a handle that takes its function.
    static void sites() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment times = stub("triple", UNARY, arena);
            MethodHandle apply = down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
            for (int i = 0; i < 20; i++) {
                Item a = new Item(i, "a" + i);
                Item b = new Item(i + 1, "b" + i);
                long x = (long) apply.invokeExact(times, (long) i), y = (long) apply.invokeExact(times, x);
                System.out.println(pair(a, x, b, y) + a.name() + b.name());
            }
            MethodHandle any = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
            MemorySegment twice = LIB.find("apply_twice").orElseThrow();
            Item kept = new Item(9, "kept");
            long nine = (long) any.invokeExact(twice, times, 1L);
            System.out.println(nine + " " + kept);
            // No reference is live across this call.
            System.out.println((long) apply.invokeExact(times, 14L));
        }
    }

    static long many(long a, long b, long c, long d, long e, long f, long g, long h, double i,
            double j, double k, double l, double m, double n, double o, double p, double q,
            double r, float s, int t) {
        System.out.println("" + a + b + c + d + e + f + g + h + " " + i + " " + j + " " + k + " "
                + l + " " + m + " " + n + " " + o + " " + p + " " + q + " " + r + " " + s + " " + t);
        return a + h + (long) r + t;
    }

    static long narrow(byte b, short s, char c, boolean z, int i, float f) {
        System.out.println(b + " " + s + " " + (int) c + " " + z + " " + i + " " + f);
        return b + s + c + (z ? 1 : 0) + i + (long) f;
    }

    static byte aByte() { return -1; }
    static short aShort() { return -2; }
    static char aChar() { return 40000; }
    static boolean aBoolean() { return true; }
    static int anInt() { return -5; }
    static float aFloat() { return 6.5f; }
    static double aDouble() { return -7.25; }
    static long aLong() { return 8; }

    static void types() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            var manyType = FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG,
                    JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE,
                    JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE,
                    JAVA_DOUBLE, JAVA_FLOAT, JAVA_INT);
            var one = down("many", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            System.out.println((long) one.invokeExact(stub("many", manyType, arena)));
            var narrowType = FunctionDescriptor.of(JAVA_LONG, JAVA_BYTE, JAVA_SHORT, JAVA_CHAR,
                    JAVA_BOOLEAN, JAVA_INT, JAVA_FLOAT);
            var two = down("narrow", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            System.out.println((long) two.invokeExact(stub("narrow", narrowType, arena)));
            var returns = down("returns", FunctionDescriptor.of(JAVA_DOUBLE, ADDRESS, ADDRESS, ADDRESS,
                    ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
            var dirtyType = FunctionDescriptor.of(JAVA_LONG, JAVA_BYTE, JAVA_SHORT, JAVA_CHAR, JAVA_BOOLEAN,
                    JAVA_BOOLEAN, JAVA_INT, JAVA_BYTE, JAVA_SHORT, JAVA_CHAR, JAVA_BOOLEAN, JAVA_FLOAT);
            var dirty = down("dirty", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            System.out.println((long) dirty.invokeExact(stub("dirty", dirtyType, arena)));
            down("run", FunctionDescriptor.ofVoid(ADDRESS)).invokeExact(stub("timedWaits", ACTION, arena));
            System.out.println((double) returns.invokeExact(
                    stub("aByte", FunctionDescriptor.of(JAVA_BYTE), arena),
                    stub("aShort", FunctionDescriptor.of(JAVA_SHORT), arena),
                    stub("aChar", FunctionDescriptor.of(JAVA_CHAR), arena),
                    stub("aBoolean", FunctionDescriptor.of(JAVA_BOOLEAN), arena),
                    stub("anInt", FunctionDescriptor.of(JAVA_INT), arena),
                    stub("aFloat", FunctionDescriptor.of(JAVA_FLOAT), arena),
                    stub("aDouble", FunctionDescriptor.of(JAVA_DOUBLE), arena),
                    stub("aLong", FunctionDescriptor.of(JAVA_LONG), arena)));
        }
    }

    // A class whose initializer calls C, which calls back and reads the field before its store.
    static class Early {
        static final int VALUE;
        static final String NAME;
        static String seen;

        static void look() {
            seen = VALUE + " " + (NAME == null);
        }

        static {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment look = LINKER.upcallStub(
                        LOOKUP.findStatic(Early.class, "look", MethodType.methodType(void.class)), ACTION, arena);
                down("run", FunctionDescriptor.ofVoid(ADDRESS)).invokeExact(look);
            } catch (Throwable e) {
                throw new AssertionError(e);
            }
            VALUE = 2;
            NAME = "early";
        }
    }

    // The field facts of the optimizer are that a field is never null. Each of these has one a
    // callback reads while it still is: a static field before its store in an initializer, and a
    // field of an object whose constructor calls C before it assigns it.
    static class Unset {
        static final String TEXT;
        static final Item ITEM;
        static MethodHandle run;
        static MemorySegment look;

        static void look() {
            System.out.println((TEXT == null) + " " + (ITEM == null) + " " + TEXT + " " + ITEM);
        }

        static {
            try {
                look = LINKER.upcallStub(
                        LOOKUP.findStatic(Unset.class, "look", MethodType.methodType(void.class)),
                        ACTION, Arena.global());
                run = down("run", FunctionDescriptor.ofVoid(ADDRESS));
                run.invokeExact(look);
            } catch (Throwable e) {
                throw new AssertionError(e);
            }
            TEXT = "text";
            ITEM = new Item(3, "item");
        }

        static void touch() {
        }
    }

    static final class Half {
        static Half current;
        final String name;

        Half(MethodHandle run, MemorySegment look) throws Throwable {
            current = this;
            run.invokeExact(look);
            name = "whole";
            run.invokeExact(look);
        }

        static void look() {
            System.out.println((current.name == null) + " " + current.name);
        }
    }

    static void unset() throws Throwable {
        Unset.touch();
        Unset.look();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment look = LINKER.upcallStub(
                    LOOKUP.findStatic(Half.class, "look", MethodType.methodType(void.class)), ACTION, arena);
            new Half(down("run", FunctionDescriptor.ofVoid(ADDRESS)), look);
        }
    }

    static long dirty(byte a, short b, char c, boolean d, boolean e, int f, byte g, short h, char i,
            boolean j, float k) {
        System.out.println(a + " " + b + " " + (int) c + " " + d + " " + e + " " + f + " " + g + " "
                + h + " " + (int) i + " " + j + " " + k);
        return a + b + c + (d ? 1 : 0) + (e ? 2 : 0) + f + g + h + i + (j ? 4 : 0) + (long) k;
    }

    static int counter;

    static void bump() {
        counter += 10;
    }

    // What the program knows of a static field does not live across a call to C.
    static void fields() throws Throwable {
        System.out.println(Early.VALUE + " " + Early.NAME + " " + Early.seen);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment up = stub("bump", ACTION, arena);
            MethodHandle run = down("run", FunctionDescriptor.ofVoid(ADDRESS));
            counter = 1;
            run.invokeExact(up);
            System.out.println(counter);
        }
    }

    static final class Adder {
        final long amount;

        Adder(long amount) {
            this.amount = amount;
        }

        long add(long to) {
            System.gc();
            return to + amount;
        }
    }

    static MemorySegment bound(Arena arena, long amount) throws Exception {
        MethodHandle add = LOOKUP.findVirtual(Adder.class, "add", MethodType.methodType(long.class, long.class));
        return LINKER.upcallStub(add.bindTo(new Adder(amount)), UNARY, arena);
    }

    static Arena closing;

    static long close(long x) {
        try {
            closing.close();
        } catch (IllegalStateException e) {
            System.out.println("in the callback: " + e.getMessage());
        }
        return x + 1;
    }

    // Only the stub holds these receivers.
    static void lifetimes() throws Throwable {
        MethodHandle apply = down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
        MemorySegment forever = bound(Arena.global(), 100);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment confined = bound(arena, 200);
            for (int i = 0; i < 3; i++) {
                System.gc();
                new Adder(-1);
                System.out.println((long) apply.invokeExact(forever, 1L) + " " + (long) apply.invokeExact(confined, 1L));
            }
        }
        closing = Arena.ofConfined();
        MemorySegment itself = stub("close", UNARY, closing);
        System.out.println((long) apply.invokeExact(itself, 1L));
        closing.close();
        try {
            System.out.println((long) apply.invokeExact(itself, 1L));
        } catch (IllegalStateException e) {
            System.out.println("closed: " + e.getMessage());
        }
    }

    static long depth;

    static long deeper(long n) {
        if (n == 0) {
            return 0;
        }
        try (Arena arena = Arena.ofConfined()) {
            Item own = new Item((int) n, "n");
            var apply = down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
            long below = (long) apply.invokeExact(stub("deeper", UNARY, arena), n - 1);
            return below + own.key();
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static void nest() {
        System.out.println(deeper(200));
        Thread thread = new Thread(() -> System.out.println("thread " + deeper(100)));
        Thread virtual = Thread.ofVirtual().unstarted(() -> System.out.println("virtual " + deeper(100)));
        try {
            thread.start();
            thread.join();
            virtual.start();
            virtual.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static long waits(long x) {
        try {
            Thread.sleep(2);
        } catch (InterruptedException e) {
            return -1;
        }
        Thread.yield();
        synchronized (LOOKUP) {
            return x + 1;
        }
    }

    // Waits with a time limit, for what no other thread will do.
    static void timedWaits() {
        Object lock = new Object();
        try {
            synchronized (lock) {
                lock.wait(2);
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        LockSupport.parkNanos(2_000_000);
        System.out.println("waited");
    }

    // Threads switch between calls to C, never inside a callback.
    static void threads() throws Throwable {
        List<Thread> threads = new ArrayList<>();
        long[] sums = new long[4];
        for (int t = 0; t < 4; t++) {
            int at = t;
            threads.add(new Thread(() -> {
                try (Arena arena = Arena.ofConfined()) {
                    var apply = down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
                    MemorySegment up = stub("waits", UNARY, arena);
                    for (int i = 0; i < 5; i++) {
                        Item own = new Item(i, "own");
                        sums[at] += (long) apply.invokeExact(up, (long) i) + own.key();
                        Thread.yield();
                    }
                } catch (Throwable e) {
                    throw new AssertionError(e);
                }
            }));
        }
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }
        System.out.println(java.util.Arrays.toString(sums));
    }

    static long soft(long n) {
        try {
            return soft(n + 1);
        } catch (StackOverflowError e) {
            return 1;
        }
    }

    static double divide(double a, double b) {
        return a / b;
    }

    static void trace() {
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            System.out.println("at " + frame.getMethodName() + ":" + frame.getLineNumber());
        }
    }

    // A callback rounds to nearest whatever C has set, and a trace taken in one goes on into
    // the frames that called C.
    static void settings() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            var type = FunctionDescriptor.of(JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE);
            var upward = down("rounding_upward", FunctionDescriptor.of(JAVA_DOUBLE, ADDRESS));
            System.out.println((double) upward.invokeExact(stub("divide", type, arena)));
            down("run", FunctionDescriptor.ofVoid(ADDRESS)).invokeExact(stub("trace", ACTION, arena));
        }
    }

    static int signals;

    static void onSignal() {
        Item own = new Item(++signals, "signal");
        System.gc();
        System.out.println(own.name() + " " + own.key() + " " + triple(own.key()));
    }

    // A handler of C's calls a stub while C runs, from Java and then from inside a callback.
    static void signalHandlers() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            var raise = down("run_on_signal", FunctionDescriptor.ofVoid(ADDRESS));
            MemorySegment handled = stub("onSignal", ACTION, arena);
            Item kept = new Item(5, "kept");
            raise.invokeExact(handled);
            raisedBy = handled;
            down("run", FunctionDescriptor.ofVoid(ADDRESS)).invokeExact(stub("raiseInCallback", ACTION, arena));
            System.out.println(kept);
        }
    }

    static MemorySegment raisedBy;

    static void raiseInCallback() {
        Item own = new Item(6, "outer");
        try {
            down("run_on_signal", FunctionDescriptor.ofVoid(ADDRESS)).invokeExact(raisedBy);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
        System.out.println(own);
    }

    // So many references are live across these calls that the frame is past the most a method
    // may have without a stack check, and the compiler translates the method again.
    static void wide() throws Throwable {
        Item[] items = new Item[400];
        for (int i = 0; i < items.length; i++) {
            items[i] = new Item(i, "w");
        }
        Item w0 = items[0];
        Item w1 = items[1];
        Item w2 = items[2];
        Item w3 = items[3];
        Item w4 = items[4];
        Item w5 = items[5];
        Item w6 = items[6];
        Item w7 = items[7];
        Item w8 = items[8];
        Item w9 = items[9];
        Item w10 = items[10];
        Item w11 = items[11];
        Item w12 = items[12];
        Item w13 = items[13];
        Item w14 = items[14];
        Item w15 = items[15];
        Item w16 = items[16];
        Item w17 = items[17];
        Item w18 = items[18];
        Item w19 = items[19];
        Item w20 = items[20];
        Item w21 = items[21];
        Item w22 = items[22];
        Item w23 = items[23];
        Item w24 = items[24];
        Item w25 = items[25];
        Item w26 = items[26];
        Item w27 = items[27];
        Item w28 = items[28];
        Item w29 = items[29];
        Item w30 = items[30];
        Item w31 = items[31];
        Item w32 = items[32];
        Item w33 = items[33];
        Item w34 = items[34];
        Item w35 = items[35];
        Item w36 = items[36];
        Item w37 = items[37];
        Item w38 = items[38];
        Item w39 = items[39];
        Item w40 = items[40];
        Item w41 = items[41];
        Item w42 = items[42];
        Item w43 = items[43];
        Item w44 = items[44];
        Item w45 = items[45];
        Item w46 = items[46];
        Item w47 = items[47];
        Item w48 = items[48];
        Item w49 = items[49];
        Item w50 = items[50];
        Item w51 = items[51];
        Item w52 = items[52];
        Item w53 = items[53];
        Item w54 = items[54];
        Item w55 = items[55];
        Item w56 = items[56];
        Item w57 = items[57];
        Item w58 = items[58];
        Item w59 = items[59];
        Item w60 = items[60];
        Item w61 = items[61];
        Item w62 = items[62];
        Item w63 = items[63];
        Item w64 = items[64];
        Item w65 = items[65];
        Item w66 = items[66];
        Item w67 = items[67];
        Item w68 = items[68];
        Item w69 = items[69];
        Item w70 = items[70];
        Item w71 = items[71];
        Item w72 = items[72];
        Item w73 = items[73];
        Item w74 = items[74];
        Item w75 = items[75];
        Item w76 = items[76];
        Item w77 = items[77];
        Item w78 = items[78];
        Item w79 = items[79];
        Item w80 = items[80];
        Item w81 = items[81];
        Item w82 = items[82];
        Item w83 = items[83];
        Item w84 = items[84];
        Item w85 = items[85];
        Item w86 = items[86];
        Item w87 = items[87];
        Item w88 = items[88];
        Item w89 = items[89];
        Item w90 = items[90];
        Item w91 = items[91];
        Item w92 = items[92];
        Item w93 = items[93];
        Item w94 = items[94];
        Item w95 = items[95];
        Item w96 = items[96];
        Item w97 = items[97];
        Item w98 = items[98];
        Item w99 = items[99];
        Item w100 = items[100];
        Item w101 = items[101];
        Item w102 = items[102];
        Item w103 = items[103];
        Item w104 = items[104];
        Item w105 = items[105];
        Item w106 = items[106];
        Item w107 = items[107];
        Item w108 = items[108];
        Item w109 = items[109];
        Item w110 = items[110];
        Item w111 = items[111];
        Item w112 = items[112];
        Item w113 = items[113];
        Item w114 = items[114];
        Item w115 = items[115];
        Item w116 = items[116];
        Item w117 = items[117];
        Item w118 = items[118];
        Item w119 = items[119];
        Item w120 = items[120];
        Item w121 = items[121];
        Item w122 = items[122];
        Item w123 = items[123];
        Item w124 = items[124];
        Item w125 = items[125];
        Item w126 = items[126];
        Item w127 = items[127];
        Item w128 = items[128];
        Item w129 = items[129];
        Item w130 = items[130];
        Item w131 = items[131];
        Item w132 = items[132];
        Item w133 = items[133];
        Item w134 = items[134];
        Item w135 = items[135];
        Item w136 = items[136];
        Item w137 = items[137];
        Item w138 = items[138];
        Item w139 = items[139];
        Item w140 = items[140];
        Item w141 = items[141];
        Item w142 = items[142];
        Item w143 = items[143];
        Item w144 = items[144];
        Item w145 = items[145];
        Item w146 = items[146];
        Item w147 = items[147];
        Item w148 = items[148];
        Item w149 = items[149];
        Item w150 = items[150];
        Item w151 = items[151];
        Item w152 = items[152];
        Item w153 = items[153];
        Item w154 = items[154];
        Item w155 = items[155];
        Item w156 = items[156];
        Item w157 = items[157];
        Item w158 = items[158];
        Item w159 = items[159];
        Item w160 = items[160];
        Item w161 = items[161];
        Item w162 = items[162];
        Item w163 = items[163];
        Item w164 = items[164];
        Item w165 = items[165];
        Item w166 = items[166];
        Item w167 = items[167];
        Item w168 = items[168];
        Item w169 = items[169];
        Item w170 = items[170];
        Item w171 = items[171];
        Item w172 = items[172];
        Item w173 = items[173];
        Item w174 = items[174];
        Item w175 = items[175];
        Item w176 = items[176];
        Item w177 = items[177];
        Item w178 = items[178];
        Item w179 = items[179];
        Item w180 = items[180];
        Item w181 = items[181];
        Item w182 = items[182];
        Item w183 = items[183];
        Item w184 = items[184];
        Item w185 = items[185];
        Item w186 = items[186];
        Item w187 = items[187];
        Item w188 = items[188];
        Item w189 = items[189];
        Item w190 = items[190];
        Item w191 = items[191];
        Item w192 = items[192];
        Item w193 = items[193];
        Item w194 = items[194];
        Item w195 = items[195];
        Item w196 = items[196];
        Item w197 = items[197];
        Item w198 = items[198];
        Item w199 = items[199];
        Item w200 = items[200];
        Item w201 = items[201];
        Item w202 = items[202];
        Item w203 = items[203];
        Item w204 = items[204];
        Item w205 = items[205];
        Item w206 = items[206];
        Item w207 = items[207];
        Item w208 = items[208];
        Item w209 = items[209];
        Item w210 = items[210];
        Item w211 = items[211];
        Item w212 = items[212];
        Item w213 = items[213];
        Item w214 = items[214];
        Item w215 = items[215];
        Item w216 = items[216];
        Item w217 = items[217];
        Item w218 = items[218];
        Item w219 = items[219];
        Item w220 = items[220];
        Item w221 = items[221];
        Item w222 = items[222];
        Item w223 = items[223];
        Item w224 = items[224];
        Item w225 = items[225];
        Item w226 = items[226];
        Item w227 = items[227];
        Item w228 = items[228];
        Item w229 = items[229];
        Item w230 = items[230];
        Item w231 = items[231];
        Item w232 = items[232];
        Item w233 = items[233];
        Item w234 = items[234];
        Item w235 = items[235];
        Item w236 = items[236];
        Item w237 = items[237];
        Item w238 = items[238];
        Item w239 = items[239];
        Item w240 = items[240];
        Item w241 = items[241];
        Item w242 = items[242];
        Item w243 = items[243];
        Item w244 = items[244];
        Item w245 = items[245];
        Item w246 = items[246];
        Item w247 = items[247];
        Item w248 = items[248];
        Item w249 = items[249];
        Item w250 = items[250];
        Item w251 = items[251];
        Item w252 = items[252];
        Item w253 = items[253];
        Item w254 = items[254];
        Item w255 = items[255];
        Item w256 = items[256];
        Item w257 = items[257];
        Item w258 = items[258];
        Item w259 = items[259];
        Item w260 = items[260];
        Item w261 = items[261];
        Item w262 = items[262];
        Item w263 = items[263];
        Item w264 = items[264];
        Item w265 = items[265];
        Item w266 = items[266];
        Item w267 = items[267];
        Item w268 = items[268];
        Item w269 = items[269];
        Item w270 = items[270];
        Item w271 = items[271];
        Item w272 = items[272];
        Item w273 = items[273];
        Item w274 = items[274];
        Item w275 = items[275];
        Item w276 = items[276];
        Item w277 = items[277];
        Item w278 = items[278];
        Item w279 = items[279];
        Item w280 = items[280];
        Item w281 = items[281];
        Item w282 = items[282];
        Item w283 = items[283];
        Item w284 = items[284];
        Item w285 = items[285];
        Item w286 = items[286];
        Item w287 = items[287];
        Item w288 = items[288];
        Item w289 = items[289];
        Item w290 = items[290];
        Item w291 = items[291];
        Item w292 = items[292];
        Item w293 = items[293];
        Item w294 = items[294];
        Item w295 = items[295];
        Item w296 = items[296];
        Item w297 = items[297];
        Item w298 = items[298];
        Item w299 = items[299];
        Item w300 = items[300];
        Item w301 = items[301];
        Item w302 = items[302];
        Item w303 = items[303];
        Item w304 = items[304];
        Item w305 = items[305];
        Item w306 = items[306];
        Item w307 = items[307];
        Item w308 = items[308];
        Item w309 = items[309];
        Item w310 = items[310];
        Item w311 = items[311];
        Item w312 = items[312];
        Item w313 = items[313];
        Item w314 = items[314];
        Item w315 = items[315];
        Item w316 = items[316];
        Item w317 = items[317];
        Item w318 = items[318];
        Item w319 = items[319];
        Item w320 = items[320];
        Item w321 = items[321];
        Item w322 = items[322];
        Item w323 = items[323];
        Item w324 = items[324];
        Item w325 = items[325];
        Item w326 = items[326];
        Item w327 = items[327];
        Item w328 = items[328];
        Item w329 = items[329];
        Item w330 = items[330];
        Item w331 = items[331];
        Item w332 = items[332];
        Item w333 = items[333];
        Item w334 = items[334];
        Item w335 = items[335];
        Item w336 = items[336];
        Item w337 = items[337];
        Item w338 = items[338];
        Item w339 = items[339];
        Item w340 = items[340];
        Item w341 = items[341];
        Item w342 = items[342];
        Item w343 = items[343];
        Item w344 = items[344];
        Item w345 = items[345];
        Item w346 = items[346];
        Item w347 = items[347];
        Item w348 = items[348];
        Item w349 = items[349];
        Item w350 = items[350];
        Item w351 = items[351];
        Item w352 = items[352];
        Item w353 = items[353];
        Item w354 = items[354];
        Item w355 = items[355];
        Item w356 = items[356];
        Item w357 = items[357];
        Item w358 = items[358];
        Item w359 = items[359];
        Item w360 = items[360];
        Item w361 = items[361];
        Item w362 = items[362];
        Item w363 = items[363];
        Item w364 = items[364];
        Item w365 = items[365];
        Item w366 = items[366];
        Item w367 = items[367];
        Item w368 = items[368];
        Item w369 = items[369];
        Item w370 = items[370];
        Item w371 = items[371];
        Item w372 = items[372];
        Item w373 = items[373];
        Item w374 = items[374];
        Item w375 = items[375];
        Item w376 = items[376];
        Item w377 = items[377];
        Item w378 = items[378];
        Item w379 = items[379];
        Item w380 = items[380];
        Item w381 = items[381];
        Item w382 = items[382];
        Item w383 = items[383];
        Item w384 = items[384];
        Item w385 = items[385];
        Item w386 = items[386];
        Item w387 = items[387];
        Item w388 = items[388];
        Item w389 = items[389];
        Item w390 = items[390];
        Item w391 = items[391];
        Item w392 = items[392];
        Item w393 = items[393];
        Item w394 = items[394];
        Item w395 = items[395];
        Item w396 = items[396];
        Item w397 = items[397];
        Item w398 = items[398];
        Item w399 = items[399];
        java.util.Arrays.fill(items, null);
        try (Arena arena = Arena.ofConfined()) {
            var apply = down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
            MemorySegment up = stub("collect", UNARY, arena);
            long sum = (long) apply.invokeExact(up, 1L) + (long) apply.invokeExact(up, 2L);
            sum += w0.key() + w1.key() + w2.key() + w3.key() + w4.key() + w5.key() + w6.key() + w7.key();
            sum += w8.key() + w9.key() + w10.key() + w11.key() + w12.key() + w13.key() + w14.key() + w15.key();
            sum += w16.key() + w17.key() + w18.key() + w19.key() + w20.key() + w21.key() + w22.key() + w23.key();
            sum += w24.key() + w25.key() + w26.key() + w27.key() + w28.key() + w29.key() + w30.key() + w31.key();
            sum += w32.key() + w33.key() + w34.key() + w35.key() + w36.key() + w37.key() + w38.key() + w39.key();
            sum += w40.key() + w41.key() + w42.key() + w43.key() + w44.key() + w45.key() + w46.key() + w47.key();
            sum += w48.key() + w49.key() + w50.key() + w51.key() + w52.key() + w53.key() + w54.key() + w55.key();
            sum += w56.key() + w57.key() + w58.key() + w59.key() + w60.key() + w61.key() + w62.key() + w63.key();
            sum += w64.key() + w65.key() + w66.key() + w67.key() + w68.key() + w69.key() + w70.key() + w71.key();
            sum += w72.key() + w73.key() + w74.key() + w75.key() + w76.key() + w77.key() + w78.key() + w79.key();
            sum += w80.key() + w81.key() + w82.key() + w83.key() + w84.key() + w85.key() + w86.key() + w87.key();
            sum += w88.key() + w89.key() + w90.key() + w91.key() + w92.key() + w93.key() + w94.key() + w95.key();
            sum += w96.key() + w97.key() + w98.key() + w99.key() + w100.key() + w101.key() + w102.key() + w103.key();
            sum += w104.key() + w105.key() + w106.key() + w107.key() + w108.key() + w109.key() + w110.key() + w111.key();
            sum += w112.key() + w113.key() + w114.key() + w115.key() + w116.key() + w117.key() + w118.key() + w119.key();
            sum += w120.key() + w121.key() + w122.key() + w123.key() + w124.key() + w125.key() + w126.key() + w127.key();
            sum += w128.key() + w129.key() + w130.key() + w131.key() + w132.key() + w133.key() + w134.key() + w135.key();
            sum += w136.key() + w137.key() + w138.key() + w139.key() + w140.key() + w141.key() + w142.key() + w143.key();
            sum += w144.key() + w145.key() + w146.key() + w147.key() + w148.key() + w149.key() + w150.key() + w151.key();
            sum += w152.key() + w153.key() + w154.key() + w155.key() + w156.key() + w157.key() + w158.key() + w159.key();
            sum += w160.key() + w161.key() + w162.key() + w163.key() + w164.key() + w165.key() + w166.key() + w167.key();
            sum += w168.key() + w169.key() + w170.key() + w171.key() + w172.key() + w173.key() + w174.key() + w175.key();
            sum += w176.key() + w177.key() + w178.key() + w179.key() + w180.key() + w181.key() + w182.key() + w183.key();
            sum += w184.key() + w185.key() + w186.key() + w187.key() + w188.key() + w189.key() + w190.key() + w191.key();
            sum += w192.key() + w193.key() + w194.key() + w195.key() + w196.key() + w197.key() + w198.key() + w199.key();
            sum += w200.key() + w201.key() + w202.key() + w203.key() + w204.key() + w205.key() + w206.key() + w207.key();
            sum += w208.key() + w209.key() + w210.key() + w211.key() + w212.key() + w213.key() + w214.key() + w215.key();
            sum += w216.key() + w217.key() + w218.key() + w219.key() + w220.key() + w221.key() + w222.key() + w223.key();
            sum += w224.key() + w225.key() + w226.key() + w227.key() + w228.key() + w229.key() + w230.key() + w231.key();
            sum += w232.key() + w233.key() + w234.key() + w235.key() + w236.key() + w237.key() + w238.key() + w239.key();
            sum += w240.key() + w241.key() + w242.key() + w243.key() + w244.key() + w245.key() + w246.key() + w247.key();
            sum += w248.key() + w249.key() + w250.key() + w251.key() + w252.key() + w253.key() + w254.key() + w255.key();
            sum += w256.key() + w257.key() + w258.key() + w259.key() + w260.key() + w261.key() + w262.key() + w263.key();
            sum += w264.key() + w265.key() + w266.key() + w267.key() + w268.key() + w269.key() + w270.key() + w271.key();
            sum += w272.key() + w273.key() + w274.key() + w275.key() + w276.key() + w277.key() + w278.key() + w279.key();
            sum += w280.key() + w281.key() + w282.key() + w283.key() + w284.key() + w285.key() + w286.key() + w287.key();
            sum += w288.key() + w289.key() + w290.key() + w291.key() + w292.key() + w293.key() + w294.key() + w295.key();
            sum += w296.key() + w297.key() + w298.key() + w299.key() + w300.key() + w301.key() + w302.key() + w303.key();
            sum += w304.key() + w305.key() + w306.key() + w307.key() + w308.key() + w309.key() + w310.key() + w311.key();
            sum += w312.key() + w313.key() + w314.key() + w315.key() + w316.key() + w317.key() + w318.key() + w319.key();
            sum += w320.key() + w321.key() + w322.key() + w323.key() + w324.key() + w325.key() + w326.key() + w327.key();
            sum += w328.key() + w329.key() + w330.key() + w331.key() + w332.key() + w333.key() + w334.key() + w335.key();
            sum += w336.key() + w337.key() + w338.key() + w339.key() + w340.key() + w341.key() + w342.key() + w343.key();
            sum += w344.key() + w345.key() + w346.key() + w347.key() + w348.key() + w349.key() + w350.key() + w351.key();
            sum += w352.key() + w353.key() + w354.key() + w355.key() + w356.key() + w357.key() + w358.key() + w359.key();
            sum += w360.key() + w361.key() + w362.key() + w363.key() + w364.key() + w365.key() + w366.key() + w367.key();
            sum += w368.key() + w369.key() + w370.key() + w371.key() + w372.key() + w373.key() + w374.key() + w375.key();
            sum += w376.key() + w377.key() + w378.key() + w379.key() + w380.key() + w381.key() + w382.key() + w383.key();
            sum += w384.key() + w385.key() + w386.key() + w387.key() + w388.key() + w389.key() + w390.key() + w391.key();
            sum += w392.key() + w393.key() + w394.key() + w395.key() + w396.key() + w397.key() + w398.key() + w399.key();
            System.out.println("wide " + sum);
        }
    }

    static long collect(long x) {
        System.gc();
        for (int i = 0; i < 1000; i++) {
            new Item(-1, "x");
        }
        return x;
    }

    public static void main(String[] args) throws Throwable {
        settings();
        signalHandlers();
        sorts();
        sites();
        types();
        fields();
        unset();
        lifetimes();
        nest();
        wide();
        threads();
        try (Arena arena = Arena.ofConfined()) {
            var apply = down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
            System.out.println((long) apply.invokeExact(stub("soft", UNARY, arena), 0L) > 0);
        }
    }
}
