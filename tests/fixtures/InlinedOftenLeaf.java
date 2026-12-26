// `grad` calls nothing and has more blocks than the callee limit. `cell` has no loop and is
// called from one, so its sites run often, as do those of `corner`, which `cell` calls. `once`
// is called from no loop.
public class InlinedOftenLeaf {
    static double grad(int hash, double x, double y, double z) {
        int h = hash & 15;
        double u = h < 8 ? x : y;
        double v = h < 4 ? y : (h == 12 || h == 14 ? x : z);
        return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
    }

    static double corner(int h, double x) {
        double sum = x;
        sum += grad(h, x, x + 1, x + 2) * 3;
        sum += grad(h + 9, x + 2, x, x + 1) * 5;
        sum += sum * 0.5 + h;
        sum += sum * 0.25 - h;
        sum += sum * 0.125 + x;
        sum += sum * 0.0625 - x;
        sum += sum * 0.5 + h;
        sum += sum * 0.25 - h;
        sum += sum * 0.125 + x;
        sum += sum * 0.0625 - x;
        return sum;
    }

    static double cell(int h, double x, double y, double z) {
        return grad(h, x, y, z) + grad(h + 1, x - 1, y, z) + corner(h, z);
    }

    static double once(int h, double x) {
        return grad(h, x, -x, x * x);
    }

    public static void main(String[] args) {
        double sum = 0;
        for (int i = 0; i < 2000; i++) {
            double f = (i & 63) / 64.0;
            sum += cell(i * 31, f, 1 - f, f * f);
        }
        System.out.println(Double.doubleToLongBits(sum));
        System.out.println(Double.doubleToLongBits(once(args.length + 13, 0.5)));
    }
}
