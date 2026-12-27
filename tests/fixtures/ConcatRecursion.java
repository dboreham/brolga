/**
 * A deep recursion through a method with many concatenations: their pieces share one place on the
 * stack, so 3,000 calls fit.
 */
public class ConcatRecursion {
    static String text = "";
    static int length;

    static void down(int depth) {
        switch (depth % 100) {
            case 0 -> text = "a" + depth + "-" + (depth ^ 0);
            case 1 -> text = "b" + depth + "-" + (depth ^ 1);
            case 2 -> text = "c" + depth + "-" + (depth ^ 2);
            case 3 -> text = "d" + depth + "-" + (depth ^ 3);
            case 4 -> text = "e" + depth + "-" + (depth ^ 4);
            case 5 -> text = "f" + depth + "-" + (depth ^ 5);
            case 6 -> text = "g" + depth + "-" + (depth ^ 6);
            case 7 -> text = "h" + depth + "-" + (depth ^ 7);
            case 8 -> text = "i" + depth + "-" + (depth ^ 8);
            case 9 -> text = "j" + depth + "-" + (depth ^ 9);
            case 10 -> text = "k" + depth + "-" + (depth ^ 10);
            case 11 -> text = "l" + depth + "-" + (depth ^ 11);
            case 12 -> text = "m" + depth + "-" + (depth ^ 12);
            case 13 -> text = "n" + depth + "-" + (depth ^ 13);
            case 14 -> text = "o" + depth + "-" + (depth ^ 14);
            case 15 -> text = "p" + depth + "-" + (depth ^ 15);
            case 16 -> text = "q" + depth + "-" + (depth ^ 16);
            case 17 -> text = "r" + depth + "-" + (depth ^ 17);
            case 18 -> text = "s" + depth + "-" + (depth ^ 18);
            case 19 -> text = "t" + depth + "-" + (depth ^ 19);
            default -> { }
        }
        length += text.length();
        if (depth > 0) {
            down(depth - 1);
        }
        length++;
    }

    public static void main(String[] args) {
        down(3000);
        System.out.println(length + " " + text);
    }
}
