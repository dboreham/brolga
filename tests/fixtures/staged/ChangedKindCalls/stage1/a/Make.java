package a;

public class Make {
    public static ClsAbsentOpen clsAbsentOpen() {
        return new ClsAbsentOpen();
    }

    public static ClsPublicOpen clsPublicOpen() {
        return new ClsPublicOpen();
    }

    public static ClsPrivateOpen clsPrivateOpen() {
        return new ClsPrivateOpen();
    }

    public static ItfAbsentOpen itfAbsentOpen() {
        return new ItfAbsentOpen() {};
    }

    public static ItfPublicOpen itfPublicOpen() {
        return new ItfPublicOpen() {};
    }

    public static ItfPrivateOpen itfPrivateOpen() {
        return new ItfPrivateOpen() {};
    }

    public static ItfPackageOpen itfPackageOpen() {
        return new ItfPackageOpen() {};
    }
}
