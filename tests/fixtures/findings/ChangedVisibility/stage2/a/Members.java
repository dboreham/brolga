package a;

public class Members {
    static int sfPackage = 1;
    int fPackage = 2;
    static int smPackage() {
        return 3;
    }
    int imPackage() {
        return 4;
    }
    protected static int sfProtected = 1;
    protected int fProtected = 2;
    protected static int smProtected() {
        return 3;
    }
    protected int imProtected() {
        return 4;
    }
    private static int sfPrivate = 1;
    private int fPrivate = 2;
    private static int smPrivate() {
        return 3;
    }
    private int imPrivate() {
        return 4;
    }
    Members(int x) {}
    protected Members(long x) {}
    private Members(char x) {}
    public Members() {}
}
