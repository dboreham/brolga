package b;

import a.*;

public class Main extends Base {
    static a.Named held;
    Main other;

    static class Sibling extends Main {}

    record Holder(a.Named value) {}

    static void take(a.Named value) {
        System.out.println(value);
    }

    void run(boolean choose) {
        // `super.f` names `Base`, so the compiler has to see that the object is `this`.
        super.f = choose ? 10 : 11;
        System.out.println(super.f + this.f + f);
        super.f += 1;
        System.out.println(super.f);
        System.out.println(im() + super.im());
        System.out.println(sf + sm() + Base.sf + Mid.sm() + Sibling.sf);
        System.out.println(new Sibling().f + new Sibling().im());
        System.out.println(new Base() {}.getClass() != null);
        java.util.function.IntSupplier own = this::im;
        java.util.function.IntSupplier parent = super::im;
        java.util.function.IntSupplier statics = Base::sm;
        java.util.function.ToIntFunction<Main> unbound = Main::im;
        System.out.println(own.getAsInt() + parent.getAsInt() + statics.getAsInt());
        System.out.println(unbound.applyAsInt(this));
        Runnable read = () -> System.out.println(f + super.f);
        read.run();
    }

    public static void main(String[] args) {
        new Main().run(args.length == 0);
        System.out.println(Public.sf + Public.sm() + new Public().f + new Public().im());
        System.out.println("" + held + new Holder(held));
        System.out.println("x" + Source.named());
        System.out.println(new Holder(null).hashCode());
        take(null);
        Object color = "red";
        System.out.println(switch (color) {
            case a.Color.RED -> 1;
            default -> 2;
        });
    }
}
