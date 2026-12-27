public class CheckModeGaps {
    public static int cleanAdd(int a, int b) {
        return a + b;
    }

    public static int legacySubroutine(int x) {
        return LegacySubroutine.run(x);
    }

    public static long callMissingSystemAndSourceVersion(int x) {
        legacySubroutine(x);
        long t = Character.getName(65).length();
        int abs = javax.lang.model.SourceVersion.isKeyword("a") ? 1 : 0;
        int clamped = javax.lang.model.SourceVersion.isIdentifier("a" + abs) ? 1 : 0;
        return t + clamped;
    }

    public static String useMissingDepAndErr() {
        java.util.logging.Logger.global.getName();
        return MissingDep.formatValue(7);
    }

    public static class Secondary {
        public static Object castToMissing(Object obj) {
            int n = javax.lang.model.SourceVersion.isKeyword("b") ? 1 : 0;
            return n >= 0 ? (MissingDep) obj : null;
        }

        public static int[][] multiArray(int n) {
            return new int[n][n];
        }
    }

    public static class CleanHelper {
        public static int square(int x) {
            return x * x;
        }
    }
}
