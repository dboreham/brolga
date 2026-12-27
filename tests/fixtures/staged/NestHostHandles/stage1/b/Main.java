package b;

public class Main {
    interface Find {
        void run() throws ReflectiveOperationException;
    }

    static void report(String name, Find find) {
        try {
            find.run();
            System.out.println(name + " found");
        } catch (ReflectiveOperationException e) {
            System.out.println(name + " " + e.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) {
        good();
        hidden();
        hiddenItf();
        itfNowClass();
        classNowItf();
        finalSuper();
        goneSuper();
        missing();
    }

    static void good() {
        report("Good findStatic", Good.Y::findStatic);
        report("Good findVirtual", Good.Y::findVirtual);
        report("Good findVarHandle", Good.Y::findVarHandle);
        report("Good findStaticVarHandle", Good.Y::findStaticVarHandle);
        report("Good interfaceStatic", Good.Y::interfaceStatic);
        report("Good interfaceVirtual", Good.Y::interfaceVirtual);
        report("Good ownMembers", Good.Y::ownMembers);
        report("Good publicMembers", Good.Y::publicMembers);
    }

    static void hidden() {
        report("Hidden findStatic", Hidden.Y::findStatic);
        report("Hidden findVirtual", Hidden.Y::findVirtual);
        report("Hidden findVarHandle", Hidden.Y::findVarHandle);
        report("Hidden findStaticVarHandle", Hidden.Y::findStaticVarHandle);
        report("Hidden interfaceStatic", Hidden.Y::interfaceStatic);
        report("Hidden interfaceVirtual", Hidden.Y::interfaceVirtual);
        report("Hidden ownMembers", Hidden.Y::ownMembers);
        report("Hidden publicMembers", Hidden.Y::publicMembers);
    }

    static void hiddenItf() {
        report("HiddenItf findStatic", HiddenItf.Y::findStatic);
        report("HiddenItf findVirtual", HiddenItf.Y::findVirtual);
        report("HiddenItf findVarHandle", HiddenItf.Y::findVarHandle);
        report("HiddenItf findStaticVarHandle", HiddenItf.Y::findStaticVarHandle);
        report("HiddenItf interfaceStatic", HiddenItf.Y::interfaceStatic);
        report("HiddenItf interfaceVirtual", HiddenItf.Y::interfaceVirtual);
        report("HiddenItf ownMembers", HiddenItf.Y::ownMembers);
        report("HiddenItf publicMembers", HiddenItf.Y::publicMembers);
    }

    static void itfNowClass() {
        report("ItfNowClass findStatic", ItfNowClass.Y::findStatic);
        report("ItfNowClass findVirtual", ItfNowClass.Y::findVirtual);
        report("ItfNowClass findVarHandle", ItfNowClass.Y::findVarHandle);
        report("ItfNowClass findStaticVarHandle", ItfNowClass.Y::findStaticVarHandle);
        report("ItfNowClass interfaceStatic", ItfNowClass.Y::interfaceStatic);
        report("ItfNowClass interfaceVirtual", ItfNowClass.Y::interfaceVirtual);
        report("ItfNowClass ownMembers", ItfNowClass.Y::ownMembers);
        report("ItfNowClass publicMembers", ItfNowClass.Y::publicMembers);
    }

    static void classNowItf() {
        report("ClassNowItf findStatic", ClassNowItf.Y::findStatic);
        report("ClassNowItf findVirtual", ClassNowItf.Y::findVirtual);
        report("ClassNowItf findVarHandle", ClassNowItf.Y::findVarHandle);
        report("ClassNowItf findStaticVarHandle", ClassNowItf.Y::findStaticVarHandle);
        report("ClassNowItf interfaceStatic", ClassNowItf.Y::interfaceStatic);
        report("ClassNowItf interfaceVirtual", ClassNowItf.Y::interfaceVirtual);
        report("ClassNowItf ownMembers", ClassNowItf.Y::ownMembers);
        report("ClassNowItf publicMembers", ClassNowItf.Y::publicMembers);
    }

    static void finalSuper() {
        report("FinalSuper findStatic", FinalSuper.Y::findStatic);
        report("FinalSuper findVirtual", FinalSuper.Y::findVirtual);
        report("FinalSuper findVarHandle", FinalSuper.Y::findVarHandle);
        report("FinalSuper findStaticVarHandle", FinalSuper.Y::findStaticVarHandle);
        report("FinalSuper interfaceStatic", FinalSuper.Y::interfaceStatic);
        report("FinalSuper interfaceVirtual", FinalSuper.Y::interfaceVirtual);
        report("FinalSuper ownMembers", FinalSuper.Y::ownMembers);
        report("FinalSuper publicMembers", FinalSuper.Y::publicMembers);
    }

    static void goneSuper() {
        report("GoneSuper findStatic", GoneSuper.Y::findStatic);
        report("GoneSuper findVirtual", GoneSuper.Y::findVirtual);
        report("GoneSuper findVarHandle", GoneSuper.Y::findVarHandle);
        report("GoneSuper findStaticVarHandle", GoneSuper.Y::findStaticVarHandle);
        report("GoneSuper interfaceStatic", GoneSuper.Y::interfaceStatic);
        report("GoneSuper interfaceVirtual", GoneSuper.Y::interfaceVirtual);
        report("GoneSuper ownMembers", GoneSuper.Y::ownMembers);
        report("GoneSuper publicMembers", GoneSuper.Y::publicMembers);
    }

    static void missing() {
        report("Missing findStatic", Missing.Y::findStatic);
        report("Missing findVirtual", Missing.Y::findVirtual);
        report("Missing findVarHandle", Missing.Y::findVarHandle);
        report("Missing findStaticVarHandle", Missing.Y::findStaticVarHandle);
        report("Missing interfaceStatic", Missing.Y::interfaceStatic);
        report("Missing interfaceVirtual", Missing.Y::interfaceVirtual);
        report("Missing ownMembers", Missing.Y::ownMembers);
        report("Missing publicMembers", Missing.Y::publicMembers);
    }
}
