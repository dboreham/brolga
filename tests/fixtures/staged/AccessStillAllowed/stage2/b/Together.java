package b;

import a.*;

// Compiled against the changed classes, so `javac` reaches the `protected` members of `Base`
// from the anonymous class through accessors that take the outer object.
public class Together extends Base {
    void run() {
        new Object() {
            void use() {
                Together.super.f = 20;
                System.out.println(Together.super.f + Together.super.im() + Together.this.f);
            }
        }.use();
    }

    public static void main(String[] args) {
        Main.main(args);
        new Together().run();
    }
}
