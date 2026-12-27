import java.lang.reflect.Array;
import java.util.Arrays;

public class ReflectArrayClasses {
    static class Base {}

    static class Only extends Base {}

    static class Other extends Base {}

    interface Shape {}

    static class Square implements Shape {}

    static class Circle implements Shape {}

    // No code names an array of any of these three.
    static class Unnamed {}

    static class Deep {}

    static class Holder {}

    enum Colour { RED }

    static Class<?> pick(int which) {
        Class<?>[] types = {
            Only.class, Square.class, Unnamed.class, Deep.class, Colour.class, String.class,
            Runnable.class, Object.class,
        };
        return types[which];
    }

    static void store(Object[] array, Object value) {
        try {
            array[0] = value;
            System.out.println("stored " + array.getClass().getSimpleName());
        } catch (ArrayStoreException e) {
            System.out.println("ArrayStoreException " + e.getMessage());
        }
    }

    static void storeBase(Base[] array, Base value) {
        try {
            array[0] = value;
            System.out.println("stored " + array.getClass().getSimpleName());
        } catch (ArrayStoreException e) {
            System.out.println("ArrayStoreException " + e.getMessage());
        }
    }

    static void storeShape(Shape[] array, Shape value) {
        try {
            array[0] = value;
            System.out.println("stored " + array.getClass().getSimpleName());
        } catch (ArrayStoreException e) {
            System.out.println("ArrayStoreException " + e.getMessage());
        }
    }

    static void describe(Object array) {
        Class<?> type = array.getClass();
        System.out.println(type.getName() + " " + type.getSimpleName() + " " + type.isArray() + " "
                + type.getComponentType().getName() + " " + type.getModifiers() + " "
                + (array instanceof Object[]) + " " + (array instanceof Cloneable) + " "
                + (array instanceof Base[]) + " " + (array instanceof Shape[]) + " "
                + Object[].class.isAssignableFrom(type) + " " + type.isInstance(array));
    }

    static void same(Object first, Object second) {
        System.out.println((first.getClass() == second.getClass()) + " "
                + (first.getClass().hashCode() == second.getClass().hashCode()) + " "
                + first.getClass().equals(second.getClass()));
    }

    public static void main(String[] args) {
        // The only arrays of Only are made here, and they are used as arrays of Base.
        Base[] bases = (Base[]) Array.newInstance(pick(args.length), 2);
        for (int round = 0; round < 2; round++) {
            storeBase(bases, new Only());
            storeBase(bases, new Other());
            storeBase(bases, new Base());
            storeBase(bases, null);
        }
        Base[] merged = args.length == 0 ? bases : new Base[1];
        storeBase(merged, new Other());
        Shape[] shapes = (Shape[]) Array.newInstance(pick(1 + args.length), 2);
        storeShape(shapes, new Square());
        storeShape(shapes, new Circle());
        store(shapes, "text");
        Object[] unnamed = (Object[]) Array.newInstance(pick(2 + args.length), 1);
        store(unnamed, new Unnamed());
        store(unnamed, new Base());
        describe(bases);
        describe(shapes);
        describe(unnamed);

        // Built records: the same one each time, through clone, copies and nesting.
        Object deep = Array.newInstance(pick(3 + args.length), 1);
        Object nested = Array.newInstance(deep.getClass(), 2);
        Object twice = Array.newInstance(pick(3 + args.length), 2, 3);
        Object cube = Array.newInstance(pick(3 + args.length), 2, 2, 2);
        same(nested, twice);
        same(deep, Array.newInstance(pick(3 + args.length), 4));
        same(deep, ((Object[]) deep).clone());
        same(deep, Arrays.copyOf((Object[]) deep, 3));
        same(deep, ((Object[]) twice)[0]);
        same(nested, ((Object[]) cube)[1]);
        System.out.println(nested.getClass().getComponentType() == deep.getClass());
        System.out.println(cube.getClass().getComponentType() == nested.getClass());
        describe(nested);
        describe(cube);
        store((Object[]) nested, deep);
        store((Object[]) nested, unnamed);
        store((Object[]) cube, nested);
        store((Object[]) cube, deep);
        store((Object[]) deep, new Deep());
        store((Object[]) deep, new Holder());

        // A record the program was compiled with, asked for before the program's own array.
        Object early = Array.newInstance(Holder.class, 1);
        Object earlyNested = Array.newInstance(early.getClass(), 1);
        Object earlyInts = Array.newInstance(int.class, 1);
        Object rows = Array.newInstance(int[].class, 2);
        same(early, new Holder[1]);
        System.out.println(early.getClass() == Holder[].class);
        System.out.println(earlyNested.getClass().getComponentType() == Holder[].class);
        same(earlyInts, new int[1]);
        System.out.println(earlyInts.getClass() == int[].class);
        System.out.println(rows.getClass() == int[][].class);
        // And the other way round: the program's array first.
        String[] strings = new String[1];
        same(strings, Array.newInstance(pick(5 + args.length), 1));
        Object stringRows = Array.newInstance(strings.getClass(), 1);
        same(stringRows, new String[0][0]);
        store((Object[]) stringRows, strings);
        store((Object[]) stringRows, unnamed);
        describe(Array.newInstance(pick(4 + args.length), 1));
        describe(Array.newInstance(pick(6 + args.length), 1));
        describe(Array.newInstance(pick(7 + args.length), 1));
        Object runnables = Array.newInstance(pick(6 + args.length), 1);
        Runnable task = () -> {};
        store((Object[]) runnables, task);
        store((Object[]) runnables, "text");
        describe(Array.newInstance(task.getClass().getInterfaces()[0], 1));

        // The collector follows the elements of a built record.
        Object[] kept = (Object[]) Array.newInstance(pick(3 + args.length), 100);
        for (int i = 0; i < kept.length; i++) {
            kept[i] = new Deep();
        }
        for (int i = 0; i < 2000; i++) {
            Object unused = new int[1000];
        }
        System.gc();
        int live = 0;
        for (Object each : kept) {
            if (each.getClass() == Deep.class) {
                live++;
            }
        }
        System.out.println(live);
    }
}
