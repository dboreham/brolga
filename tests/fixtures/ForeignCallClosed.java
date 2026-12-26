import java.lang.foreign.*;

// Questions about a library whose arena is closed. The library says each time the loader runs its
// constructor or destructor, so every load and unload is a line of the output.
public class ForeignCallClosed {
    interface Action { Object run() throws Throwable; }

    static void t(String name, Action action) {
        try {
            System.out.println(name + " = " + action.run());
        } catch (NullPointerException e) {
            System.out.println(name + " ! NullPointerException");
        } catch (Throwable e) {
            System.out.println(name + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static void onAnotherThread(Runnable action) throws InterruptedException {
        Thread thread = new Thread(action);
        thread.start();
        thread.join();
    }

    public static void main(String[] args) throws Throwable {
        String path = System.getenv("FOREIGN_COUNTED");
        if (System.getenv("FOREIGN_UNLOADED") == null) {
            held(path);
        } else {
            unloaded(path);
        }
    }

    // Another arena keeps the library loaded while the closed one is asked. A JVM answers then,
    // though it finds nothing where this program throws for a name the library lacks.
    static void held(String path) throws Throwable {
        Arena closed = Arena.ofConfined();
        closed.close();
        t("opened with a closed arena", () -> SymbolLookup.libraryLookup(path, closed));
        Arena foreign = Arena.ofConfined();
        onAnotherThread(() -> t("opened with another thread's arena", () -> SymbolLookup.libraryLookup(path, foreign)));
        foreign.close();

        Arena holder = Arena.ofConfined();
        SymbolLookup held = SymbolLookup.libraryLookup(path, holder);
        Arena arena = Arena.ofConfined();
        SymbolLookup lookup = SymbolLookup.libraryLookup(path, arena);
        arena.close();
        t("known", () -> lookup.find("counted_answer"));
        t("known or-throw", () -> lookup.findOrThrow("counted_answer"));
        t("known before another lookup", () -> lookup.or(held).find("counted_answer"));
        t("null", () -> lookup.find(null));
        onAnotherThread(() -> t("known from another thread", () -> lookup.find("counted_answer")));
        t("still held", () -> held.find("counted_answer").isPresent());
        holder.close();
        t("done", () -> true);
    }

    // Nothing else holds the library, so closing unloads it. A JVM crashes in `find` after that.
    static void unloaded(String path) throws Throwable {
        Arena arena = Arena.ofConfined();
        SymbolLookup lookup = SymbolLookup.libraryLookup(path, arena);
        t("open", () -> lookup.find("counted_answer").isPresent());
        arena.close();
        for (String name : new String[] {"counted_answer", "no_such_function", "", "counted_".concat("answer")}) {
            t("closed '" + name + "'", () -> lookup.find(name));
        }
        t("or-throw", () -> lookup.findOrThrow("no_such_function"));
        t("before another lookup", () -> lookup.or(SymbolLookup.loaderLookup()).find("no_such_function"));
        t("null", () -> lookup.find(null));
        onAnotherThread(() -> {
            t("known from another thread", () -> lookup.find("counted_answer"));
            t("unknown from another thread", () -> lookup.find("no_such_function"));
        });
        t("done", () -> true);
    }
}
