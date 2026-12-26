import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The class named by the message of an array copy that takes no such object. The program asks for
 * no class's simple name itself, so its records carry what the message alone needs.
 */
public class ForeignBulkNames {
    static final class Member {
        static final class Deeper {
        }
    }

    record Pair(int a, int b) {
    }

    enum Colour {
        RED {
            @Override
            public String toString() {
                return "red";
            }
        },
        GREEN
    }

    interface Shape {
    }

    static final class Dollar$Name {
    }

    static final class $ {
    }

    public static void main(String[] args) {
        class Local {
            class Inner {
            }
        }
        record LocalRecord() {
        }
        Object anonymous = new Object() {
        };
        Object shape = new Shape() {
        };
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(16, 8);
            Object[] objects = {
                "text", new Object(), 1, new Member(), new Member.Deeper(), new Pair(1, 2),
                Colour.RED, Colour.GREEN, new Dollar$Name(), new $(), new Local(),
                new Local().new Inner(), new LocalRecord(), anonymous, shape,
                new boolean[1], new boolean[1][1], new int[1][1], new float[1][1][1], new String[1],
                new Member[1], new Member.Deeper[1][1], new Local[1], new $[1], new Shape[1],
                new $Top(), new Top$Level(), new Top$Level[1],
            };
            for (Object object : objects) {
                try {
                    MemorySegment.copy(object, 0, segment, ValueLayout.JAVA_INT, 0, 0);
                    System.out.println("copied");
                } catch (IllegalArgumentException e) {
                    System.out.println(e.getMessage());
                }
                try {
                    MemorySegment.copy(segment, ValueLayout.JAVA_INT, 0, object, 0, 0);
                    System.out.println("copied");
                } catch (IllegalArgumentException e) {
                    System.out.println(e.getMessage());
                }
            }
        }
    }
}

class $Top {
}

class Top$Level {
}
