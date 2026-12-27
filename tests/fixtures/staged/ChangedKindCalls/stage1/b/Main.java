package b;

public class Main {
    public static void main(String[] args) {
        try {
            clsAbsentOpenStatic();
            System.out.println("ClsAbsentOpenStatic ok");
        } catch (Throwable t) {
            System.out.println("ClsAbsentOpenStatic " + t);
        }
        try {
            clsAbsentOpenInstance();
            System.out.println("ClsAbsentOpenInstance ok");
        } catch (Throwable t) {
            System.out.println("ClsAbsentOpenInstance " + t);
        }
        try {
            clsAbsentOpenOnNull();
            System.out.println("ClsAbsentOpenOnNull ok");
        } catch (Throwable t) {
            System.out.println("ClsAbsentOpenOnNull " + t);
        }
        try {
            clsAbsentOpenNew();
            System.out.println("ClsAbsentOpenNew ok");
        } catch (Throwable t) {
            System.out.println("ClsAbsentOpenNew " + t);
        }
        try {
            clsPublicOpenStatic();
            System.out.println("ClsPublicOpenStatic ok");
        } catch (Throwable t) {
            System.out.println("ClsPublicOpenStatic " + t);
        }
        try {
            clsPublicOpenInstance();
            System.out.println("ClsPublicOpenInstance ok");
        } catch (Throwable t) {
            System.out.println("ClsPublicOpenInstance " + t);
        }
        try {
            clsPublicOpenOnNull();
            System.out.println("ClsPublicOpenOnNull ok");
        } catch (Throwable t) {
            System.out.println("ClsPublicOpenOnNull " + t);
        }
        try {
            clsPublicOpenNew();
            System.out.println("ClsPublicOpenNew ok");
        } catch (Throwable t) {
            System.out.println("ClsPublicOpenNew " + t);
        }
        try {
            clsPrivateOpenStatic();
            System.out.println("ClsPrivateOpenStatic ok");
        } catch (Throwable t) {
            System.out.println("ClsPrivateOpenStatic " + t);
        }
        try {
            clsPrivateOpenInstance();
            System.out.println("ClsPrivateOpenInstance ok");
        } catch (Throwable t) {
            System.out.println("ClsPrivateOpenInstance " + t);
        }
        try {
            clsPrivateOpenOnNull();
            System.out.println("ClsPrivateOpenOnNull ok");
        } catch (Throwable t) {
            System.out.println("ClsPrivateOpenOnNull " + t);
        }
        try {
            clsPrivateOpenNew();
            System.out.println("ClsPrivateOpenNew ok");
        } catch (Throwable t) {
            System.out.println("ClsPrivateOpenNew " + t);
        }
        try {
            itfAbsentOpenStatic();
            System.out.println("ItfAbsentOpenStatic ok");
        } catch (Throwable t) {
            System.out.println("ItfAbsentOpenStatic " + t);
        }
        try {
            itfAbsentOpenInstance();
            System.out.println("ItfAbsentOpenInstance ok");
        } catch (Throwable t) {
            System.out.println("ItfAbsentOpenInstance " + t);
        }
        try {
            itfAbsentOpenOnNull();
            System.out.println("ItfAbsentOpenOnNull ok");
        } catch (Throwable t) {
            System.out.println("ItfAbsentOpenOnNull " + t);
        }
        try {
            itfPublicOpenStatic();
            System.out.println("ItfPublicOpenStatic ok");
        } catch (Throwable t) {
            System.out.println("ItfPublicOpenStatic " + t);
        }
        try {
            itfPublicOpenInstance();
            System.out.println("ItfPublicOpenInstance ok");
        } catch (Throwable t) {
            System.out.println("ItfPublicOpenInstance " + t);
        }
        try {
            itfPublicOpenOnNull();
            System.out.println("ItfPublicOpenOnNull ok");
        } catch (Throwable t) {
            System.out.println("ItfPublicOpenOnNull " + t);
        }
        try {
            itfPrivateOpenStatic();
            System.out.println("ItfPrivateOpenStatic ok");
        } catch (Throwable t) {
            System.out.println("ItfPrivateOpenStatic " + t);
        }
        try {
            itfPrivateOpenInstance();
            System.out.println("ItfPrivateOpenInstance ok");
        } catch (Throwable t) {
            System.out.println("ItfPrivateOpenInstance " + t);
        }
        try {
            itfPrivateOpenOnNull();
            System.out.println("ItfPrivateOpenOnNull ok");
        } catch (Throwable t) {
            System.out.println("ItfPrivateOpenOnNull " + t);
        }
        try {
            itfPackageOpenStatic();
            System.out.println("ItfPackageOpenStatic ok");
        } catch (Throwable t) {
            System.out.println("ItfPackageOpenStatic " + t);
        }
        try {
            itfPackageOpenInstance();
            System.out.println("ItfPackageOpenInstance ok");
        } catch (Throwable t) {
            System.out.println("ItfPackageOpenInstance " + t);
        }
        try {
            itfPackageOpenOnNull();
            System.out.println("ItfPackageOpenOnNull ok");
        } catch (Throwable t) {
            System.out.println("ItfPackageOpenOnNull " + t);
        }
    }

    static void clsAbsentOpenStatic() {
        a.ClsAbsentOpen.s();
    }

    static void clsAbsentOpenInstance() {
        a.Make.clsAbsentOpen().i();
    }

    static void clsAbsentOpenOnNull() {
        ((a.ClsAbsentOpen) null).i();
    }

    static void clsAbsentOpenNew() {
        new a.ClsAbsentOpen();
    }

    static void clsPublicOpenStatic() {
        a.ClsPublicOpen.s();
    }

    static void clsPublicOpenInstance() {
        a.Make.clsPublicOpen().i();
    }

    static void clsPublicOpenOnNull() {
        ((a.ClsPublicOpen) null).i();
    }

    static void clsPublicOpenNew() {
        new a.ClsPublicOpen();
    }

    static void clsPrivateOpenStatic() {
        a.ClsPrivateOpen.s();
    }

    static void clsPrivateOpenInstance() {
        a.Make.clsPrivateOpen().i();
    }

    static void clsPrivateOpenOnNull() {
        ((a.ClsPrivateOpen) null).i();
    }

    static void clsPrivateOpenNew() {
        new a.ClsPrivateOpen();
    }

    static void itfAbsentOpenStatic() {
        a.ItfAbsentOpen.s();
    }

    static void itfAbsentOpenInstance() {
        a.Make.itfAbsentOpen().i();
    }

    static void itfAbsentOpenOnNull() {
        ((a.ItfAbsentOpen) null).i();
    }

    static void itfPublicOpenStatic() {
        a.ItfPublicOpen.s();
    }

    static void itfPublicOpenInstance() {
        a.Make.itfPublicOpen().i();
    }

    static void itfPublicOpenOnNull() {
        ((a.ItfPublicOpen) null).i();
    }

    static void itfPrivateOpenStatic() {
        a.ItfPrivateOpen.s();
    }

    static void itfPrivateOpenInstance() {
        a.Make.itfPrivateOpen().i();
    }

    static void itfPrivateOpenOnNull() {
        ((a.ItfPrivateOpen) null).i();
    }

    static void itfPackageOpenStatic() {
        a.ItfPackageOpen.s();
    }

    static void itfPackageOpenInstance() {
        a.Make.itfPackageOpen().i();
    }

    static void itfPackageOpenOnNull() {
        ((a.ItfPackageOpen) null).i();
    }
}
