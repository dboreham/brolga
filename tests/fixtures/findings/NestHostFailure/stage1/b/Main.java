package b;

public class Main {
    interface Use {
        void run();
    }

    static void report(String name, Use use) {
        try {
            use.run();
            System.out.println(name + " ok");
        } catch (Throwable t) {
            System.out.println(name + " " + t.getClass().getSimpleName());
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
        inherited();
        damagedSuper();
        missing();
        damaged();
        moved();
        unlistedUser();
        unlistedOwner();
        unlistedBoth();
    }

    static void good() {
        report("Good getStatic", Good.Y::getStatic);
        report("Good putStatic", Good.Y::putStatic);
        report("Good getField", Good.Y::getField);
        report("Good putField", Good.Y::putField);
        report("Good staticMethod", Good.Y::staticMethod);
        report("Good instanceMethod", Good.Y::instanceMethod);
        report("Good construct", Good.Y::construct);
        report("Good staticRef", Good.Y::staticRef);
        report("Good boundRef", Good.Y::boundRef);
        report("Good unboundRef", Good.Y::unboundRef);
        report("Good constructorRef", Good.Y::constructorRef);
        report("Good interfaceStatic", Good.Y::interfaceStatic);
        report("Good interfaceInstance", Good.Y::interfaceInstance);
        report("Good interfaceStaticRef", Good.Y::interfaceStaticRef);
        report("Good interfaceUnboundRef", Good.Y::interfaceUnboundRef);
        report("Good ownMembers", Good.Y::ownMembers);
        report("Good publicUses", Good.Y::publicUses);
    }

    static void hidden() {
        report("Hidden getStatic", Hidden.Y::getStatic);
        report("Hidden putStatic", Hidden.Y::putStatic);
        report("Hidden getField", Hidden.Y::getField);
        report("Hidden putField", Hidden.Y::putField);
        report("Hidden staticMethod", Hidden.Y::staticMethod);
        report("Hidden instanceMethod", Hidden.Y::instanceMethod);
        report("Hidden construct", Hidden.Y::construct);
        report("Hidden staticRef", Hidden.Y::staticRef);
        report("Hidden boundRef", Hidden.Y::boundRef);
        report("Hidden unboundRef", Hidden.Y::unboundRef);
        report("Hidden constructorRef", Hidden.Y::constructorRef);
        report("Hidden interfaceStatic", Hidden.Y::interfaceStatic);
        report("Hidden interfaceInstance", Hidden.Y::interfaceInstance);
        report("Hidden interfaceStaticRef", Hidden.Y::interfaceStaticRef);
        report("Hidden interfaceUnboundRef", Hidden.Y::interfaceUnboundRef);
        report("Hidden ownMembers", Hidden.Y::ownMembers);
        report("Hidden publicUses", Hidden.Y::publicUses);
    }

    static void hiddenItf() {
        report("HiddenItf getStatic", HiddenItf.Y::getStatic);
        report("HiddenItf putStatic", HiddenItf.Y::putStatic);
        report("HiddenItf getField", HiddenItf.Y::getField);
        report("HiddenItf putField", HiddenItf.Y::putField);
        report("HiddenItf staticMethod", HiddenItf.Y::staticMethod);
        report("HiddenItf instanceMethod", HiddenItf.Y::instanceMethod);
        report("HiddenItf construct", HiddenItf.Y::construct);
        report("HiddenItf staticRef", HiddenItf.Y::staticRef);
        report("HiddenItf boundRef", HiddenItf.Y::boundRef);
        report("HiddenItf unboundRef", HiddenItf.Y::unboundRef);
        report("HiddenItf constructorRef", HiddenItf.Y::constructorRef);
        report("HiddenItf interfaceStatic", HiddenItf.Y::interfaceStatic);
        report("HiddenItf interfaceInstance", HiddenItf.Y::interfaceInstance);
        report("HiddenItf interfaceStaticRef", HiddenItf.Y::interfaceStaticRef);
        report("HiddenItf interfaceUnboundRef", HiddenItf.Y::interfaceUnboundRef);
        report("HiddenItf ownMembers", HiddenItf.Y::ownMembers);
        report("HiddenItf publicUses", HiddenItf.Y::publicUses);
    }

    static void itfNowClass() {
        report("ItfNowClass getStatic", ItfNowClass.Y::getStatic);
        report("ItfNowClass putStatic", ItfNowClass.Y::putStatic);
        report("ItfNowClass getField", ItfNowClass.Y::getField);
        report("ItfNowClass putField", ItfNowClass.Y::putField);
        report("ItfNowClass staticMethod", ItfNowClass.Y::staticMethod);
        report("ItfNowClass instanceMethod", ItfNowClass.Y::instanceMethod);
        report("ItfNowClass construct", ItfNowClass.Y::construct);
        report("ItfNowClass staticRef", ItfNowClass.Y::staticRef);
        report("ItfNowClass boundRef", ItfNowClass.Y::boundRef);
        report("ItfNowClass unboundRef", ItfNowClass.Y::unboundRef);
        report("ItfNowClass constructorRef", ItfNowClass.Y::constructorRef);
        report("ItfNowClass interfaceStatic", ItfNowClass.Y::interfaceStatic);
        report("ItfNowClass interfaceInstance", ItfNowClass.Y::interfaceInstance);
        report("ItfNowClass interfaceStaticRef", ItfNowClass.Y::interfaceStaticRef);
        report("ItfNowClass interfaceUnboundRef", ItfNowClass.Y::interfaceUnboundRef);
        report("ItfNowClass ownMembers", ItfNowClass.Y::ownMembers);
        report("ItfNowClass publicUses", ItfNowClass.Y::publicUses);
    }

    static void classNowItf() {
        report("ClassNowItf getStatic", ClassNowItf.Y::getStatic);
        report("ClassNowItf putStatic", ClassNowItf.Y::putStatic);
        report("ClassNowItf getField", ClassNowItf.Y::getField);
        report("ClassNowItf putField", ClassNowItf.Y::putField);
        report("ClassNowItf staticMethod", ClassNowItf.Y::staticMethod);
        report("ClassNowItf instanceMethod", ClassNowItf.Y::instanceMethod);
        report("ClassNowItf construct", ClassNowItf.Y::construct);
        report("ClassNowItf staticRef", ClassNowItf.Y::staticRef);
        report("ClassNowItf boundRef", ClassNowItf.Y::boundRef);
        report("ClassNowItf unboundRef", ClassNowItf.Y::unboundRef);
        report("ClassNowItf constructorRef", ClassNowItf.Y::constructorRef);
        report("ClassNowItf interfaceStatic", ClassNowItf.Y::interfaceStatic);
        report("ClassNowItf interfaceInstance", ClassNowItf.Y::interfaceInstance);
        report("ClassNowItf interfaceStaticRef", ClassNowItf.Y::interfaceStaticRef);
        report("ClassNowItf interfaceUnboundRef", ClassNowItf.Y::interfaceUnboundRef);
        report("ClassNowItf ownMembers", ClassNowItf.Y::ownMembers);
        report("ClassNowItf publicUses", ClassNowItf.Y::publicUses);
    }

    static void finalSuper() {
        report("FinalSuper getStatic", FinalSuper.Y::getStatic);
        report("FinalSuper putStatic", FinalSuper.Y::putStatic);
        report("FinalSuper getField", FinalSuper.Y::getField);
        report("FinalSuper putField", FinalSuper.Y::putField);
        report("FinalSuper staticMethod", FinalSuper.Y::staticMethod);
        report("FinalSuper instanceMethod", FinalSuper.Y::instanceMethod);
        report("FinalSuper construct", FinalSuper.Y::construct);
        report("FinalSuper staticRef", FinalSuper.Y::staticRef);
        report("FinalSuper boundRef", FinalSuper.Y::boundRef);
        report("FinalSuper unboundRef", FinalSuper.Y::unboundRef);
        report("FinalSuper constructorRef", FinalSuper.Y::constructorRef);
        report("FinalSuper interfaceStatic", FinalSuper.Y::interfaceStatic);
        report("FinalSuper interfaceInstance", FinalSuper.Y::interfaceInstance);
        report("FinalSuper interfaceStaticRef", FinalSuper.Y::interfaceStaticRef);
        report("FinalSuper interfaceUnboundRef", FinalSuper.Y::interfaceUnboundRef);
        report("FinalSuper ownMembers", FinalSuper.Y::ownMembers);
        report("FinalSuper publicUses", FinalSuper.Y::publicUses);
    }

    static void goneSuper() {
        report("GoneSuper getStatic", GoneSuper.Y::getStatic);
        report("GoneSuper putStatic", GoneSuper.Y::putStatic);
        report("GoneSuper getField", GoneSuper.Y::getField);
        report("GoneSuper putField", GoneSuper.Y::putField);
        report("GoneSuper staticMethod", GoneSuper.Y::staticMethod);
        report("GoneSuper instanceMethod", GoneSuper.Y::instanceMethod);
        report("GoneSuper construct", GoneSuper.Y::construct);
        report("GoneSuper staticRef", GoneSuper.Y::staticRef);
        report("GoneSuper boundRef", GoneSuper.Y::boundRef);
        report("GoneSuper unboundRef", GoneSuper.Y::unboundRef);
        report("GoneSuper constructorRef", GoneSuper.Y::constructorRef);
        report("GoneSuper interfaceStatic", GoneSuper.Y::interfaceStatic);
        report("GoneSuper interfaceInstance", GoneSuper.Y::interfaceInstance);
        report("GoneSuper interfaceStaticRef", GoneSuper.Y::interfaceStaticRef);
        report("GoneSuper interfaceUnboundRef", GoneSuper.Y::interfaceUnboundRef);
        report("GoneSuper ownMembers", GoneSuper.Y::ownMembers);
        report("GoneSuper publicUses", GoneSuper.Y::publicUses);
    }

    static void inherited() {
        report("Inherited getStatic", Inherited.Y::getStatic);
        report("Inherited putStatic", Inherited.Y::putStatic);
        report("Inherited getField", Inherited.Y::getField);
        report("Inherited putField", Inherited.Y::putField);
        report("Inherited staticMethod", Inherited.Y::staticMethod);
        report("Inherited instanceMethod", Inherited.Y::instanceMethod);
        report("Inherited construct", Inherited.Y::construct);
        report("Inherited staticRef", Inherited.Y::staticRef);
        report("Inherited boundRef", Inherited.Y::boundRef);
        report("Inherited unboundRef", Inherited.Y::unboundRef);
        report("Inherited constructorRef", Inherited.Y::constructorRef);
        report("Inherited interfaceStatic", Inherited.Y::interfaceStatic);
        report("Inherited interfaceInstance", Inherited.Y::interfaceInstance);
        report("Inherited interfaceStaticRef", Inherited.Y::interfaceStaticRef);
        report("Inherited interfaceUnboundRef", Inherited.Y::interfaceUnboundRef);
        report("Inherited ownMembers", Inherited.Y::ownMembers);
        report("Inherited publicUses", Inherited.Y::publicUses);
    }

    static void damagedSuper() {
        report("DamagedSuper getStatic", DamagedSuper.Y::getStatic);
        report("DamagedSuper putStatic", DamagedSuper.Y::putStatic);
        report("DamagedSuper getField", DamagedSuper.Y::getField);
        report("DamagedSuper putField", DamagedSuper.Y::putField);
        report("DamagedSuper staticMethod", DamagedSuper.Y::staticMethod);
        report("DamagedSuper instanceMethod", DamagedSuper.Y::instanceMethod);
        report("DamagedSuper construct", DamagedSuper.Y::construct);
        report("DamagedSuper staticRef", DamagedSuper.Y::staticRef);
        report("DamagedSuper boundRef", DamagedSuper.Y::boundRef);
        report("DamagedSuper unboundRef", DamagedSuper.Y::unboundRef);
        report("DamagedSuper constructorRef", DamagedSuper.Y::constructorRef);
        report("DamagedSuper interfaceStatic", DamagedSuper.Y::interfaceStatic);
        report("DamagedSuper interfaceInstance", DamagedSuper.Y::interfaceInstance);
        report("DamagedSuper interfaceStaticRef", DamagedSuper.Y::interfaceStaticRef);
        report("DamagedSuper interfaceUnboundRef", DamagedSuper.Y::interfaceUnboundRef);
        report("DamagedSuper ownMembers", DamagedSuper.Y::ownMembers);
        report("DamagedSuper publicUses", DamagedSuper.Y::publicUses);
    }

    static void missing() {
        report("Missing getStatic", Missing.Y::getStatic);
        report("Missing putStatic", Missing.Y::putStatic);
        report("Missing getField", Missing.Y::getField);
        report("Missing putField", Missing.Y::putField);
        report("Missing staticMethod", Missing.Y::staticMethod);
        report("Missing instanceMethod", Missing.Y::instanceMethod);
        report("Missing construct", Missing.Y::construct);
        report("Missing staticRef", Missing.Y::staticRef);
        report("Missing boundRef", Missing.Y::boundRef);
        report("Missing unboundRef", Missing.Y::unboundRef);
        report("Missing constructorRef", Missing.Y::constructorRef);
        report("Missing interfaceStatic", Missing.Y::interfaceStatic);
        report("Missing interfaceInstance", Missing.Y::interfaceInstance);
        report("Missing interfaceStaticRef", Missing.Y::interfaceStaticRef);
        report("Missing interfaceUnboundRef", Missing.Y::interfaceUnboundRef);
        report("Missing ownMembers", Missing.Y::ownMembers);
        report("Missing publicUses", Missing.Y::publicUses);
    }

    static void damaged() {
        report("Damaged getStatic", Damaged.Y::getStatic);
        report("Damaged putStatic", Damaged.Y::putStatic);
        report("Damaged getField", Damaged.Y::getField);
        report("Damaged putField", Damaged.Y::putField);
        report("Damaged staticMethod", Damaged.Y::staticMethod);
        report("Damaged instanceMethod", Damaged.Y::instanceMethod);
        report("Damaged construct", Damaged.Y::construct);
        report("Damaged staticRef", Damaged.Y::staticRef);
        report("Damaged boundRef", Damaged.Y::boundRef);
        report("Damaged unboundRef", Damaged.Y::unboundRef);
        report("Damaged constructorRef", Damaged.Y::constructorRef);
        report("Damaged interfaceStatic", Damaged.Y::interfaceStatic);
        report("Damaged interfaceInstance", Damaged.Y::interfaceInstance);
        report("Damaged interfaceStaticRef", Damaged.Y::interfaceStaticRef);
        report("Damaged interfaceUnboundRef", Damaged.Y::interfaceUnboundRef);
        report("Damaged ownMembers", Damaged.Y::ownMembers);
        report("Damaged publicUses", Damaged.Y::publicUses);
    }

    static void moved() {
        report("Moved getStatic", Moved.Y::getStatic);
        report("Moved putStatic", Moved.Y::putStatic);
        report("Moved getField", Moved.Y::getField);
        report("Moved putField", Moved.Y::putField);
        report("Moved staticMethod", Moved.Y::staticMethod);
        report("Moved instanceMethod", Moved.Y::instanceMethod);
        report("Moved construct", Moved.Y::construct);
        report("Moved staticRef", Moved.Y::staticRef);
        report("Moved boundRef", Moved.Y::boundRef);
        report("Moved unboundRef", Moved.Y::unboundRef);
        report("Moved constructorRef", Moved.Y::constructorRef);
        report("Moved interfaceStatic", Moved.Y::interfaceStatic);
        report("Moved interfaceInstance", Moved.Y::interfaceInstance);
        report("Moved interfaceStaticRef", Moved.Y::interfaceStaticRef);
        report("Moved interfaceUnboundRef", Moved.Y::interfaceUnboundRef);
        report("Moved ownMembers", Moved.Y::ownMembers);
        report("Moved publicUses", Moved.Y::publicUses);
    }

    static void unlistedUser() {
        report("UnlistedUser getStatic", UnlistedUser.Y::getStatic);
        report("UnlistedUser putStatic", UnlistedUser.Y::putStatic);
        report("UnlistedUser getField", UnlistedUser.Y::getField);
        report("UnlistedUser putField", UnlistedUser.Y::putField);
        report("UnlistedUser staticMethod", UnlistedUser.Y::staticMethod);
        report("UnlistedUser instanceMethod", UnlistedUser.Y::instanceMethod);
        report("UnlistedUser construct", UnlistedUser.Y::construct);
        report("UnlistedUser staticRef", UnlistedUser.Y::staticRef);
        report("UnlistedUser boundRef", UnlistedUser.Y::boundRef);
        report("UnlistedUser unboundRef", UnlistedUser.Y::unboundRef);
        report("UnlistedUser constructorRef", UnlistedUser.Y::constructorRef);
        report("UnlistedUser interfaceStatic", UnlistedUser.Y::interfaceStatic);
        report("UnlistedUser interfaceInstance", UnlistedUser.Y::interfaceInstance);
        report("UnlistedUser interfaceStaticRef", UnlistedUser.Y::interfaceStaticRef);
        report("UnlistedUser interfaceUnboundRef", UnlistedUser.Y::interfaceUnboundRef);
        report("UnlistedUser ownMembers", UnlistedUser.Y::ownMembers);
        report("UnlistedUser publicUses", UnlistedUser.Y::publicUses);
    }

    static void unlistedOwner() {
        report("UnlistedOwner getStatic", UnlistedOwner.Y::getStatic);
        report("UnlistedOwner putStatic", UnlistedOwner.Y::putStatic);
        report("UnlistedOwner getField", UnlistedOwner.Y::getField);
        report("UnlistedOwner putField", UnlistedOwner.Y::putField);
        report("UnlistedOwner staticMethod", UnlistedOwner.Y::staticMethod);
        report("UnlistedOwner instanceMethod", UnlistedOwner.Y::instanceMethod);
        report("UnlistedOwner construct", UnlistedOwner.Y::construct);
        report("UnlistedOwner staticRef", UnlistedOwner.Y::staticRef);
        report("UnlistedOwner boundRef", UnlistedOwner.Y::boundRef);
        report("UnlistedOwner unboundRef", UnlistedOwner.Y::unboundRef);
        report("UnlistedOwner constructorRef", UnlistedOwner.Y::constructorRef);
        report("UnlistedOwner interfaceStatic", UnlistedOwner.Y::interfaceStatic);
        report("UnlistedOwner interfaceInstance", UnlistedOwner.Y::interfaceInstance);
        report("UnlistedOwner interfaceStaticRef", UnlistedOwner.Y::interfaceStaticRef);
        report("UnlistedOwner interfaceUnboundRef", UnlistedOwner.Y::interfaceUnboundRef);
        report("UnlistedOwner ownMembers", UnlistedOwner.Y::ownMembers);
        report("UnlistedOwner publicUses", UnlistedOwner.Y::publicUses);
    }

    static void unlistedBoth() {
        report("UnlistedBoth getStatic", UnlistedBoth.Y::getStatic);
        report("UnlistedBoth putStatic", UnlistedBoth.Y::putStatic);
        report("UnlistedBoth getField", UnlistedBoth.Y::getField);
        report("UnlistedBoth putField", UnlistedBoth.Y::putField);
        report("UnlistedBoth staticMethod", UnlistedBoth.Y::staticMethod);
        report("UnlistedBoth instanceMethod", UnlistedBoth.Y::instanceMethod);
        report("UnlistedBoth construct", UnlistedBoth.Y::construct);
        report("UnlistedBoth staticRef", UnlistedBoth.Y::staticRef);
        report("UnlistedBoth boundRef", UnlistedBoth.Y::boundRef);
        report("UnlistedBoth unboundRef", UnlistedBoth.Y::unboundRef);
        report("UnlistedBoth constructorRef", UnlistedBoth.Y::constructorRef);
        report("UnlistedBoth interfaceStatic", UnlistedBoth.Y::interfaceStatic);
        report("UnlistedBoth interfaceInstance", UnlistedBoth.Y::interfaceInstance);
        report("UnlistedBoth interfaceStaticRef", UnlistedBoth.Y::interfaceStaticRef);
        report("UnlistedBoth interfaceUnboundRef", UnlistedBoth.Y::interfaceUnboundRef);
        report("UnlistedBoth ownMembers", UnlistedBoth.Y::ownMembers);
        report("UnlistedBoth publicUses", UnlistedBoth.Y::publicUses);
    }
}
