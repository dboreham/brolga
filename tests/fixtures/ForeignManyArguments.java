import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/** A callback with more arguments than one 64-bit mask of argument kinds holds. */
public class ForeignManyArguments {
    static long sum(long a0, long a1, long a2, long a3, long a4, long a5, long a6, long a7, long a8, long a9,
            long a10, long a11, long a12, long a13, long a14, long a15, long a16, long a17, long a18, long a19,
            long a20, long a21, long a22, long a23, long a24, long a25, long a26, long a27, long a28, long a29,
            long a30, long a31, long a32, long a33, long a34, long a35, long a36, long a37, long a38, long a39,
            long a40, long a41, long a42, long a43, long a44, long a45, long a46, long a47, long a48, long a49,
            long a50, long a51, long a52, long a53, long a54, long a55, long a56, long a57, long a58, long a59,
            long a60, long a61, long a62, long a63, long a64, double a65, long a66, double a67) {
        System.out.println(a0 + " " + a1 + " " + a63 + " " + a64 + " " + a65 + " " + a66 + " " + a67);
        return a0 + a1 + a63 + a64 + (long) (a65 * 10) + a66 + (long) (a67 * 10);
    }

    public static void main(String[] args) throws Throwable {
        Class<?>[] types = new Class<?>[68];
        Arrays.fill(types, long.class);
        types[65] = double.class;
        types[67] = double.class;
        var layouts = new java.lang.foreign.MemoryLayout[68];
        Arrays.fill(layouts, JAVA_LONG);
        layouts[65] = JAVA_DOUBLE;
        layouts[67] = JAVA_DOUBLE;
        MethodHandle target = MethodHandles.lookup()
                .findStatic(ForeignManyArguments.class, "sum", MethodType.methodType(long.class, types));
        FunctionDescriptor descriptor = FunctionDescriptor.of(JAVA_LONG, layouts);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment stub = Linker.nativeLinker().upcallStub(target, descriptor, arena);
            MethodHandle call = Linker.nativeLinker().downcallHandle(stub, descriptor);
            System.out.println((long) call.invokeExact(
                    1000L, 1001L, 1002L, 1003L, 1004L, 1005L, 1006L, 1007L, 1008L, 1009L,
                    1010L, 1011L, 1012L, 1013L, 1014L, 1015L, 1016L, 1017L, 1018L, 1019L,
                    1020L, 1021L, 1022L, 1023L, 1024L, 1025L, 1026L, 1027L, 1028L, 1029L,
                    1030L, 1031L, 1032L, 1033L, 1034L, 1035L, 1036L, 1037L, 1038L, 1039L,
                    1040L, 1041L, 1042L, 1043L, 1044L, 1045L, 1046L, 1047L, 1048L, 1049L,
                    1050L, 1051L, 1052L, 1053L, 1054L, 1055L, 1056L, 1057L, 1058L, 1059L,
                    1060L, 1061L, 1062L, 1063L, 1064L, 2.5, 1066L, 7.5));
        }
    }
}
