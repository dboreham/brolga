import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What a new thread copies from the instances its parent lists. The order of the childValue calls
 * is unspecified, so each case is one where every order prints the same.
 */
public class InheritListed {
    static final List<String> calls = new ArrayList<>();

    static class Local extends InheritableThreadLocal<String> {
        @Override
        protected String childValue(String parent) {
            calls.add(String.valueOf(parent));
            return parent + "'";
        }
    }

    static void child(String label, Runnable body) throws InterruptedException {
        calls.clear();
        Thread thread = new Thread(body);
        Collections.sort(calls);
        System.out.println(label + " calls " + calls);
        thread.start();
        thread.join();
    }

    public static void main(String[] args) throws InterruptedException {
        List<Local> locals = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            locals.add(new Local());
            locals.get(i).set("v" + i);
        }
        locals.get(3).remove();
        locals.get(4).set(null);
        locals.get(5).remove();
        locals.get(5).set("again");
        locals.get(6).remove();
        System.out.println("initial " + locals.get(6).get());
        child("many", () -> {
            List<String> seen = new ArrayList<>();
            for (Local local : locals) {
                seen.add(local.get());
            }
            System.out.println(seen);
        });
        for (Local local : locals) {
            local.remove();
        }
        child("none", () -> { });

        // Whichever is called first removes the others, which are then not called.
        List<Local> removing = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            removing.add(new Local() {
                @Override
                protected String childValue(String parent) {
                    for (Local other : removing) {
                        if (other != this) {
                            other.remove();
                        }
                    }
                    return super.childValue(parent);
                }
            });
            removing.get(i).set("r");
        }
        child("removing", () -> { });
        removing.forEach(Local::remove);

        // Whichever is called first changes the others, which are then copied changed.
        List<Local> changing = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            changing.add(new Local() {
                private boolean done;

                @Override
                protected String childValue(String parent) {
                    if (parent.equals("old")) {
                        for (Local other : changing) {
                            if (other != this) {
                                other.set("new");
                            }
                        }
                    }
                    return super.childValue(parent);
                }
            });
            changing.get(i).set("old");
        }
        child("changing", () -> { });
        changing.forEach(Local::remove);

        // A childValue that stores in instances the parent has not listed.
        List<Local> late = new ArrayList<>();
        Local adding = new Local() {
            @Override
            protected String childValue(String parent) {
                for (int i = 0; i < 20; i++) {
                    Local added = new Local();
                    added.set("late");
                    late.add(added);
                }
                return "added";
            }
        };
        adding.set("a");
        calls.clear();
        Thread first = new Thread(() -> System.out.println("adding " + adding.get()));
        first.start();
        first.join();
        adding.remove();
        child("after adding", () -> System.out.println("late " + late.get(19).get()));

        // A grandchild copies what its parent inherited.
        Local passed = new Local();
        passed.set("g");
        late.forEach(Local::remove);
        child("first", () -> {
            try {
                child("second", () -> System.out.println("grandchild " + passed.get()));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });

        // Made and never started, then dropped, beside instances that stay.
        for (int i = 0; i < 2000; i++) {
            new Thread(() -> { });
        }
        for (int i = 0; i < 2000; i++) {
            new Local().set("dropped");
        }
        System.out.println("kept " + passed.get());
        // Which dropped instances are still there is the collector's business, so no calls print.
        Thread last = new Thread(() -> System.out.println("child " + passed.get()));
        last.start();
        last.join();
    }
}
