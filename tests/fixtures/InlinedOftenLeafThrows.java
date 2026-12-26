// `wide` calls nothing and is over the callee limits. `run`, which a loop calls,
// takes it, with its class initialization, its loop and a division that throws when `n` is 0.
public class InlinedOftenLeafThrows {
    static class State {
        static int value = init();

        static int init() {
            System.out.println("init");
            return 7;
        }
    }

    static int wide(int x, int n) {
        switch (x & 15) {
            case 0:
                x += 1;
                break;
            case 1:
                x += 2;
                break;
            case 2:
                x += 3;
                break;
            default:
                x -= 4;
        }
        for (int j = 0; j < n; j++) {
            x += j;
        }
        return x / n + State.value;
    }

    static int run(int n) {
        return wide(13, n);
    }

    public static void main(String[] args) {
        int sum = 0;
        for (int i = 1; i < 30; i++) {
            sum += run(i);
        }
        System.out.println(sum);
        try {
            run(0);
        } catch (ArithmeticException e) {
            e.printStackTrace(System.out);
        }
    }
}
