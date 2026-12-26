/** Pattern switches and instanceof chains, whose class tests share one load of the class id. */
public class ClassSwitch {
    static class Shape {}
    static class Round extends Shape {}
    static class Circle extends Round {}
    static final class Dot extends Circle {}
    static class Ellipse extends Round {}
    static class Box extends Shape {}
    static class Square extends Box {}
    static final class Line extends Shape {}
    static final class Point extends Shape {}
    static final class Never extends Shape {}
    static final class Other {}

    interface Named {}
    static final class Tag implements Named {}
    static final class Label extends Shape implements Named {}

    enum Color { RED, GREEN, BLUE }

    record Pair(Object a, Object b) {}

    /** Subclasses before their superclasses, and a class nothing creates. */
    static String hierarchy(Object o) {
        return switch (o) {
            case Dot d -> "dot";
            case Circle c -> "circle";
            case Never n -> "never";
            case Ellipse e -> "ellipse";
            case Round r -> "round";
            case Square s -> "square";
            case Line l -> "line";
            case Box b -> "box";
            case Shape s -> "shape";
            default -> "other";
        };
    }

    static String withNull(Shape s) {
        return switch (s) {
            case Dot d -> "dot";
            case Line l -> "line";
            case null -> "null";
            case Point p -> "point";
            case Square q -> "square";
            case Ellipse e -> "ellipse";
            default -> "default";
        };
    }

    static String throwsOnNull(Object o) {
        try {
            return hierarchy(o);
        } catch (NullPointerException e) {
            return "NPE";
        }
    }

    /** Guards restart the switch after the label that matched. */
    static String guarded(Object o, int n) {
        return switch (o) {
            case Dot d when n > 2 -> "dot>2";
            case Circle c when n > 1 -> "circle>1";
            case Line l when n > 0 -> "line>0";
            case Point p -> "point";
            case Dot d -> "dot";
            case Square s when n > 0 -> "square>0";
            case Box b -> "box";
            case Ellipse e -> "ellipse";
            case Line l -> "line";
            case Circle c -> "circle";
            case Shape s when n > 3 -> "shape>3";
            default -> "default";
        };
    }

    /** Interfaces, arrays, enum and string constants and boxes end a run of classes. */
    static String mixed(Object o) {
        return switch (o) {
            case Dot d -> "dot";
            case Line l -> "line";
            case Point p -> "point";
            case Square s -> "square";
            case Named n -> "named";
            case Ellipse e -> "ellipse";
            case Circle c -> "circle";
            case Box b -> "box";
            case Other x -> "Other";
            case int[] a -> "ints";
            case String[] a -> "strings";
            case Object[] a -> "objects";
            case Color c when c == Color.RED -> "red";
            case Color c -> "color";
            case String s when s.isEmpty() -> "empty";
            case Integer i -> "int";
            case Long i -> "long";
            case Character i -> "char";
            case Double i -> "double";
            case Cloneable c -> "cloneable";
            default -> "default";
        };
    }

    static String constants(Color c) {
        return switch (c) {
            case RED -> "r";
            case GREEN -> "g";
            case Color x -> "x " + x;
        };
    }

    static String early(Object o) {
        return switch (o) {
            case Dot d -> "dot";
            case Line l -> "line";
            case Point p -> "point";
            case Square q -> "square";
            default -> "default";
            case Color.GREEN -> "green";
        };
    }

    /** By hand, where a superclass test may come before its subclass's. */
    static String chain(Object o) {
        if (o instanceof Line) {
            return "line";
        } else if (o instanceof Round) {
            return "round";
        } else if (o instanceof Circle) {
            return "unreachable";
        } else if (o instanceof Never) {
            return "never";
        } else if (o instanceof Square s) {
            return "square " + s.getClass().getSimpleName();
        } else if (o instanceof Object[]) {
            return "objects";
        } else if (o instanceof Point) {
            return "point";
        } else if (o instanceof Box) {
            return "box";
        } else if (o instanceof Named) {
            return "named";
        } else if (o instanceof Shape) {
            return "shape";
        }
        return "none";
    }

    /** Each branch leaves a value for the code after the chain. */
    static int chainValue(Object o, int seed) {
        int x = seed;
        if (o instanceof Dot) {
            x += 1;
        } else if (o instanceof Line) {
            x += 2;
        } else if (o instanceof Point) {
            x *= 3;
        } else if (o instanceof Square) {
            x -= 4;
        } else if (o instanceof Ellipse) {
            x ^= 5;
        }
        return x * 7;
    }

    static String records(Object o) {
        return switch (o) {
            case Pair(Dot d, Line l) -> "dot line";
            case Pair(Line l, Dot d) -> "line dot";
            case Pair(Point p, Object b) -> "point any";
            case Pair(Square s, Object b) -> "square any";
            case Pair(Box x, Object b) -> "box any";
            case Pair p -> "pair";
            default -> "no";
        };
    }

    public static void main(String[] args) {
        Object[] values = {
            new Shape(), new Round(), new Circle(), new Dot(), new Ellipse(), new Box(),
            new Square(), new Line(), new Point(), new Other(), new Tag(), new Label(),
            new int[0], new String[0], new Integer[0], new long[0], Color.RED, Color.BLUE, "", "s",
            1, 2L, 'c', 1.5, 1.5f, new Object(), null
        };
        for (Object o : values) {
            String name = o == null ? "null" : o.getClass().getSimpleName();
            System.out.print(name + ": " + throwsOnNull(o) + ", " + chain(o) + ", "
                    + chainValue(o, 10));
            if (o != null) {
                System.out.print(", " + early(o) + ", " + mixed(o));
                for (int n = 0; n < 5; n++) {
                    System.out.print(", " + guarded(o, n));
                }
            }
            if (o == null || o instanceof Shape) {
                System.out.print(", " + withNull((Shape) o));
            }
            System.out.println();
        }
        for (Color c : Color.values()) {
            System.out.println(constants(c));
        }
        for (Object a : values) {
            System.out.println(records(new Pair(a, new Line())) + ", " + records(new Pair(a, new Dot())));
        }
    }
}
