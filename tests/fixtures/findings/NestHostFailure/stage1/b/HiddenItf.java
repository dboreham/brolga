package b;

import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

public class HiddenItf implements a.HiddenItf {
    static class X {
        private static int sf = 1;
        private int f = 2;
        int open;

        private X() {}

        static X make() {
            return new X();
        }

        private static int sm() {
            return 3;
        }

        private int m() {
            return 4;
        }
    }

    interface I {
        private static int ps() {
            return 5;
        }

        private int pi() {
            return 6;
        }
    }

    public static class Y {
        private static int own;

        private static int ownMethod() {
            return 7;
        }

        static void getStatic() {
            int v = X.sf;
        }

        static void putStatic() {
            X.sf = 2;
        }

        static void getField() {
            int v = X.make().f;
        }

        static void putField() {
            X.make().f = 2;
        }

        static void staticMethod() {
            X.sm();
        }

        static void instanceMethod() {
            X.make().m();
        }

        static void construct() {
            new X();
        }

        static void staticRef() {
            IntSupplier s = X::sm;
            s.getAsInt();
        }

        static void boundRef() {
            IntSupplier s = X.make()::m;
            s.getAsInt();
        }

        static void unboundRef() {
            ToIntFunction<X> s = X::m;
            s.applyAsInt(X.make());
        }

        static void constructorRef() {
            Supplier<X> s = X::new;
            s.get();
        }

        static void interfaceStatic() {
            I.ps();
        }

        static void interfaceInstance() {
            ((I) null).pi();
        }

        static void interfaceStaticRef() {
            IntSupplier s = I::ps;
            s.getAsInt();
        }

        static void interfaceUnboundRef() {
            ToIntFunction<I> s = I::pi;
            s.applyAsInt(null);
        }

        static void ownMembers() {
            own++;
            IntSupplier s = Y::ownMethod;
            s.getAsInt();
        }

        static void publicUses() {
            X.make().open++;
            new Object().hashCode();
        }
    }
}
