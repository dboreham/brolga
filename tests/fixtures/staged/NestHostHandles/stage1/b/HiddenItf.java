package b;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class HiddenItf implements a.HiddenItf {
    static class X {
        private static int sf = 1;
        private int f = 2;

        private X() {}

        private static int sm() {
            return 3;
        }

        private int m() {
            return 4;
        }

        public static int shared() {
            return 5;
        }
    }

    interface I {
        private static int ps() {
            return 6;
        }

        private int pi() {
            return 7;
        }
    }

    public static class Y {
        private static int ownMethod() {
            return 8;
        }

        static void findStatic() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findStatic(X.class, "sm", MethodType.methodType(int.class));
        }

        static void findVirtual() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findVirtual(X.class, "m", MethodType.methodType(int.class));
        }

        static void findVarHandle() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findVarHandle(X.class, "f", int.class);
        }

        static void findStaticVarHandle() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findStaticVarHandle(X.class, "sf", int.class);
        }

        static void interfaceStatic() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findStatic(I.class, "ps", MethodType.methodType(int.class));
        }

        static void interfaceVirtual() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findVirtual(I.class, "pi", MethodType.methodType(int.class));
        }

        static void ownMembers() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findStatic(Y.class, "ownMethod", MethodType.methodType(int.class));
        }

        static void publicMembers() throws ReflectiveOperationException {
            MethodHandles.Lookup l = MethodHandles.lookup();
            l.findStatic(X.class, "shared", MethodType.methodType(int.class));
        }
    }
}
