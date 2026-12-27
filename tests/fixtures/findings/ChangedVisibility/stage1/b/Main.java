package b;

import a.*;

public class Main {
    public static void main(String[] args) {
        try {
            CGetStaticPackage.go();
            System.out.println("CGetStaticPackage ok");
        } catch (Throwable t) {
            System.out.println("CGetStaticPackage " + t.getClass().getSimpleName());
        }
        try {
            CPutStaticPackage.go();
            System.out.println("CPutStaticPackage ok");
        } catch (Throwable t) {
            System.out.println("CPutStaticPackage " + t.getClass().getSimpleName());
        }
        try {
            CGetFieldPackage.go();
            System.out.println("CGetFieldPackage ok");
        } catch (Throwable t) {
            System.out.println("CGetFieldPackage " + t.getClass().getSimpleName());
        }
        try {
            CPutFieldPackage.go();
            System.out.println("CPutFieldPackage ok");
        } catch (Throwable t) {
            System.out.println("CPutFieldPackage " + t.getClass().getSimpleName());
        }
        try {
            CInvokeStaticPackage.go();
            System.out.println("CInvokeStaticPackage ok");
        } catch (Throwable t) {
            System.out.println("CInvokeStaticPackage " + t.getClass().getSimpleName());
        }
        try {
            CInvokeVirtualPackage.go();
            System.out.println("CInvokeVirtualPackage ok");
        } catch (Throwable t) {
            System.out.println("CInvokeVirtualPackage " + t.getClass().getSimpleName());
        }
        try {
            CConstructPackage.go();
            System.out.println("CConstructPackage ok");
        } catch (Throwable t) {
            System.out.println("CConstructPackage " + t.getClass().getSimpleName());
        }
        try {
            CStaticRefPackage.go();
            System.out.println("CStaticRefPackage ok");
        } catch (Throwable t) {
            System.out.println("CStaticRefPackage " + t.getClass().getSimpleName());
        }
        try {
            CBoundRefPackage.go();
            System.out.println("CBoundRefPackage ok");
        } catch (Throwable t) {
            System.out.println("CBoundRefPackage " + t.getClass().getSimpleName());
        }
        try {
            CGetStaticProtected.go();
            System.out.println("CGetStaticProtected ok");
        } catch (Throwable t) {
            System.out.println("CGetStaticProtected " + t.getClass().getSimpleName());
        }
        try {
            CPutStaticProtected.go();
            System.out.println("CPutStaticProtected ok");
        } catch (Throwable t) {
            System.out.println("CPutStaticProtected " + t.getClass().getSimpleName());
        }
        try {
            CGetFieldProtected.go();
            System.out.println("CGetFieldProtected ok");
        } catch (Throwable t) {
            System.out.println("CGetFieldProtected " + t.getClass().getSimpleName());
        }
        try {
            CPutFieldProtected.go();
            System.out.println("CPutFieldProtected ok");
        } catch (Throwable t) {
            System.out.println("CPutFieldProtected " + t.getClass().getSimpleName());
        }
        try {
            CInvokeStaticProtected.go();
            System.out.println("CInvokeStaticProtected ok");
        } catch (Throwable t) {
            System.out.println("CInvokeStaticProtected " + t.getClass().getSimpleName());
        }
        try {
            CInvokeVirtualProtected.go();
            System.out.println("CInvokeVirtualProtected ok");
        } catch (Throwable t) {
            System.out.println("CInvokeVirtualProtected " + t.getClass().getSimpleName());
        }
        try {
            CConstructProtected.go();
            System.out.println("CConstructProtected ok");
        } catch (Throwable t) {
            System.out.println("CConstructProtected " + t.getClass().getSimpleName());
        }
        try {
            CStaticRefProtected.go();
            System.out.println("CStaticRefProtected ok");
        } catch (Throwable t) {
            System.out.println("CStaticRefProtected " + t.getClass().getSimpleName());
        }
        try {
            CBoundRefProtected.go();
            System.out.println("CBoundRefProtected ok");
        } catch (Throwable t) {
            System.out.println("CBoundRefProtected " + t.getClass().getSimpleName());
        }
        try {
            CGetStaticPrivate.go();
            System.out.println("CGetStaticPrivate ok");
        } catch (Throwable t) {
            System.out.println("CGetStaticPrivate " + t.getClass().getSimpleName());
        }
        try {
            CPutStaticPrivate.go();
            System.out.println("CPutStaticPrivate ok");
        } catch (Throwable t) {
            System.out.println("CPutStaticPrivate " + t.getClass().getSimpleName());
        }
        try {
            CGetFieldPrivate.go();
            System.out.println("CGetFieldPrivate ok");
        } catch (Throwable t) {
            System.out.println("CGetFieldPrivate " + t.getClass().getSimpleName());
        }
        try {
            CPutFieldPrivate.go();
            System.out.println("CPutFieldPrivate ok");
        } catch (Throwable t) {
            System.out.println("CPutFieldPrivate " + t.getClass().getSimpleName());
        }
        try {
            CInvokeStaticPrivate.go();
            System.out.println("CInvokeStaticPrivate ok");
        } catch (Throwable t) {
            System.out.println("CInvokeStaticPrivate " + t.getClass().getSimpleName());
        }
        try {
            CInvokeVirtualPrivate.go();
            System.out.println("CInvokeVirtualPrivate ok");
        } catch (Throwable t) {
            System.out.println("CInvokeVirtualPrivate " + t.getClass().getSimpleName());
        }
        try {
            CConstructPrivate.go();
            System.out.println("CConstructPrivate ok");
        } catch (Throwable t) {
            System.out.println("CConstructPrivate " + t.getClass().getSimpleName());
        }
        try {
            CStaticRefPrivate.go();
            System.out.println("CStaticRefPrivate ok");
        } catch (Throwable t) {
            System.out.println("CStaticRefPrivate " + t.getClass().getSimpleName());
        }
        try {
            CBoundRefPrivate.go();
            System.out.println("CBoundRefPrivate ok");
        } catch (Throwable t) {
            System.out.println("CBoundRefPrivate " + t.getClass().getSimpleName());
        }
        try {
            CClassGetStatic.go();
            System.out.println("CClassGetStatic ok");
        } catch (Throwable t) {
            System.out.println("CClassGetStatic " + t.getClass().getSimpleName());
        }
        try {
            CClassInvokeStatic.go();
            System.out.println("CClassInvokeStatic ok");
        } catch (Throwable t) {
            System.out.println("CClassInvokeStatic " + t.getClass().getSimpleName());
        }
        try {
            CClassNew.go();
            System.out.println("CClassNew ok");
        } catch (Throwable t) {
            System.out.println("CClassNew " + t.getClass().getSimpleName());
        }
        try {
            CClassLiteral.go();
            System.out.println("CClassLiteral ok");
        } catch (Throwable t) {
            System.out.println("CClassLiteral " + t.getClass().getSimpleName());
        }
        try {
            CClassCheckcast.go();
            System.out.println("CClassCheckcast ok");
        } catch (Throwable t) {
            System.out.println("CClassCheckcast " + t.getClass().getSimpleName());
        }
        try {
            CClassInstanceof.go();
            System.out.println("CClassInstanceof ok");
        } catch (Throwable t) {
            System.out.println("CClassInstanceof " + t.getClass().getSimpleName());
        }
        try {
            CClassNewArray.go();
            System.out.println("CClassNewArray ok");
        } catch (Throwable t) {
            System.out.println("CClassNewArray " + t.getClass().getSimpleName());
        }
        try {
            CClassMultiArray.go();
            System.out.println("CClassMultiArray ok");
        } catch (Throwable t) {
            System.out.println("CClassMultiArray " + t.getClass().getSimpleName());
        }
        try {
            CClassArrayLiteral.go();
            System.out.println("CClassArrayLiteral ok");
        } catch (Throwable t) {
            System.out.println("CClassArrayLiteral " + t.getClass().getSimpleName());
        }
        try {
            CClassArrayClone.go();
            System.out.println("CClassArrayClone ok");
        } catch (Throwable t) {
            System.out.println("CClassArrayClone " + t.getClass().getSimpleName());
        }
        try {
            CClassReturnedArrayClone.go();
            System.out.println("CClassReturnedArrayClone ok");
        } catch (Throwable t) {
            System.out.println("CClassReturnedArrayClone " + t.getClass().getSimpleName());
        }
        try {
            CClassCatch.go();
            System.out.println("CClassCatch ok");
        } catch (Throwable t) {
            System.out.println("CClassCatch " + t.getClass().getSimpleName());
        }
        try {
            CClassStaticRef.go();
            System.out.println("CClassStaticRef ok");
        } catch (Throwable t) {
            System.out.println("CClassStaticRef " + t.getClass().getSimpleName());
        }
        try {
            CClassLambdaParameter.go();
            System.out.println("CClassLambdaParameter ok");
        } catch (Throwable t) {
            System.out.println("CClassLambdaParameter " + t.getClass().getSimpleName());
        }
        try {
            CClassCapture.go();
            System.out.println("CClassCapture ok");
        } catch (Throwable t) {
            System.out.println("CClassCapture " + t.getClass().getSimpleName());
        }
        try {
            CClassGenericCast.go();
            System.out.println("CClassGenericCast ok");
        } catch (Throwable t) {
            System.out.println("CClassGenericCast " + t.getClass().getSimpleName());
        }
        try {
            CClassSwitchPattern.go();
            System.out.println("CClassSwitchPattern ok");
        } catch (Throwable t) {
            System.out.println("CClassSwitchPattern " + t.getClass().getSimpleName());
        }
        try {
            CClassEnumSwitch.go();
            System.out.println("CClassEnumSwitch ok");
        } catch (Throwable t) {
            System.out.println("CClassEnumSwitch " + t.getClass().getSimpleName());
        }
        try {
            CClassInvokeInterface.go();
            System.out.println("CClassInvokeInterface ok");
        } catch (Throwable t) {
            System.out.println("CClassInvokeInterface " + t.getClass().getSimpleName());
        }
        try {
            CClassLambdaInterface.go();
            System.out.println("CClassLambdaInterface ok");
        } catch (Throwable t) {
            System.out.println("CClassLambdaInterface " + t.getClass().getSimpleName());
        }
        try {
            CClassLambdaMarker.go();
            System.out.println("CClassLambdaMarker ok");
        } catch (Throwable t) {
            System.out.println("CClassLambdaMarker " + t.getClass().getSimpleName());
        }
        try {
            CClassVarHandle.go();
            System.out.println("CClassVarHandle ok");
        } catch (Throwable t) {
            System.out.println("CClassVarHandle " + t.getClass().getSimpleName());
        }
        try {
            CClassSuperclass.go();
            System.out.println("CClassSuperclass ok");
        } catch (Throwable t) {
            System.out.println("CClassSuperclass " + t.getClass().getSimpleName());
        }
        try {
            CClassSuperinterface.go();
            System.out.println("CClassSuperinterface ok");
        } catch (Throwable t) {
            System.out.println("CClassSuperinterface " + t.getClass().getSimpleName());
        }
        try {
            CClassAnonymous.go();
            System.out.println("CClassAnonymous ok");
        } catch (Throwable t) {
            System.out.println("CClassAnonymous " + t.getClass().getSimpleName());
        }
        try {
            CInterfaceInstancePrivate.go();
            System.out.println("CInterfaceInstancePrivate ok");
        } catch (Throwable t) {
            System.out.println("CInterfaceInstancePrivate " + t.getClass().getSimpleName());
        }
        try {
            CInterfaceStaticPrivate.go();
            System.out.println("CInterfaceStaticPrivate ok");
        } catch (Throwable t) {
            System.out.println("CInterfaceStaticPrivate " + t.getClass().getSimpleName());
        }
        try {
            CNullCheckcast.go();
            System.out.println("CNullCheckcast ok");
        } catch (Throwable t) {
            System.out.println("CNullCheckcast " + t.getClass().getSimpleName());
        }
        try {
            CNullInstanceof.go();
            System.out.println("CNullInstanceof ok");
        } catch (Throwable t) {
            System.out.println("CNullInstanceof " + t.getClass().getSimpleName());
        }
        try {
            CUnthrownCatch.go();
            System.out.println("CUnthrownCatch ok");
        } catch (Throwable t) {
            System.out.println("CUnthrownCatch " + t.getClass().getSimpleName());
        }
        try {
            CBaseThisField.go();
            System.out.println("CBaseThisField ok");
        } catch (Throwable t) {
            System.out.println("CBaseThisField " + t.getClass().getSimpleName());
        }
        try {
            CBaseSuperField.go();
            System.out.println("CBaseSuperField ok");
        } catch (Throwable t) {
            System.out.println("CBaseSuperField " + t.getClass().getSimpleName());
        }
        try {
            CBaseThisInvoke.go();
            System.out.println("CBaseThisInvoke ok");
        } catch (Throwable t) {
            System.out.println("CBaseThisInvoke " + t.getClass().getSimpleName());
        }
        try {
            CBaseOwnStatic.go();
            System.out.println("CBaseOwnStatic ok");
        } catch (Throwable t) {
            System.out.println("CBaseOwnStatic " + t.getClass().getSimpleName());
        }
        try {
            CBaseNamedStatic.go();
            System.out.println("CBaseNamedStatic ok");
        } catch (Throwable t) {
            System.out.println("CBaseNamedStatic " + t.getClass().getSimpleName());
        }
        try {
            CBaseThisRef.go();
            System.out.println("CBaseThisRef ok");
        } catch (Throwable t) {
            System.out.println("CBaseThisRef " + t.getClass().getSimpleName());
        }
        try {
            CBaseSuperRef.go();
            System.out.println("CBaseSuperRef ok");
        } catch (Throwable t) {
            System.out.println("CBaseSuperRef " + t.getClass().getSimpleName());
        }
        try {
            CBaseStaticRef.go();
            System.out.println("CBaseStaticRef ok");
        } catch (Throwable t) {
            System.out.println("CBaseStaticRef " + t.getClass().getSimpleName());
        }
        try {
            CBaseOwnUnboundRef.go();
            System.out.println("CBaseOwnUnboundRef ok");
        } catch (Throwable t) {
            System.out.println("CBaseOwnUnboundRef " + t.getClass().getSimpleName());
        }
        try {
            CBaseUnboundRef.go();
            System.out.println("CBaseUnboundRef ok");
        } catch (Throwable t) {
            System.out.println("CBaseUnboundRef " + t.getClass().getSimpleName());
        }
        try {
            CBaseBoundRef.go();
            System.out.println("CBaseBoundRef ok");
        } catch (Throwable t) {
            System.out.println("CBaseBoundRef " + t.getClass().getSimpleName());
        }
        try {
            CBaseConstructorRef.go();
            System.out.println("CBaseConstructorRef ok");
        } catch (Throwable t) {
            System.out.println("CBaseConstructorRef " + t.getClass().getSimpleName());
        }
        try {
            CBaseNewObject.go();
            System.out.println("CBaseNewObject ok");
        } catch (Throwable t) {
            System.out.println("CBaseNewObject " + t.getClass().getSimpleName());
        }
        try {
            CBaseAnonymous.go();
            System.out.println("CBaseAnonymous ok");
        } catch (Throwable t) {
            System.out.println("CBaseAnonymous " + t.getClass().getSimpleName());
        }
        try {
            CBaseOtherReceiverField.go();
            System.out.println("CBaseOtherReceiverField ok");
        } catch (Throwable t) {
            System.out.println("CBaseOtherReceiverField " + t.getClass().getSimpleName());
        }
        try {
            CBaseOtherReceiverInvoke.go();
            System.out.println("CBaseOtherReceiverInvoke ok");
        } catch (Throwable t) {
            System.out.println("CBaseOtherReceiverInvoke " + t.getClass().getSimpleName());
        }
        try {
            CBaseOtherReceiverPut.go();
            System.out.println("CBaseOtherReceiverPut ok");
        } catch (Throwable t) {
            System.out.println("CBaseOtherReceiverPut " + t.getClass().getSimpleName());
        }
        try {
            CBaseMergedReceiver.go();
            System.out.println("CBaseMergedReceiver ok");
        } catch (Throwable t) {
            System.out.println("CBaseMergedReceiver " + t.getClass().getSimpleName());
        }
        try {
            CBaseSiblingReceiver.go();
            System.out.println("CBaseSiblingReceiver ok");
        } catch (Throwable t) {
            System.out.println("CBaseSiblingReceiver " + t.getClass().getSimpleName());
        }
        try {
            CBaseNestedClass.go();
            System.out.println("CBaseNestedClass ok");
        } catch (Throwable t) {
            System.out.println("CBaseNestedClass " + t.getClass().getSimpleName());
        }
        try {
            CClosedThisField.go();
            System.out.println("CClosedThisField ok");
        } catch (Throwable t) {
            System.out.println("CClosedThisField " + t.getClass().getSimpleName());
        }
        try {
            CClosedSuperField.go();
            System.out.println("CClosedSuperField ok");
        } catch (Throwable t) {
            System.out.println("CClosedSuperField " + t.getClass().getSimpleName());
        }
        try {
            CClosedThisInvoke.go();
            System.out.println("CClosedThisInvoke ok");
        } catch (Throwable t) {
            System.out.println("CClosedThisInvoke " + t.getClass().getSimpleName());
        }
        try {
            CClosedOwnStatic.go();
            System.out.println("CClosedOwnStatic ok");
        } catch (Throwable t) {
            System.out.println("CClosedOwnStatic " + t.getClass().getSimpleName());
        }
        try {
            CClosedNamedStatic.go();
            System.out.println("CClosedNamedStatic ok");
        } catch (Throwable t) {
            System.out.println("CClosedNamedStatic " + t.getClass().getSimpleName());
        }
        try {
            CClosedThisRef.go();
            System.out.println("CClosedThisRef ok");
        } catch (Throwable t) {
            System.out.println("CClosedThisRef " + t.getClass().getSimpleName());
        }
        try {
            CClosedSuperRef.go();
            System.out.println("CClosedSuperRef ok");
        } catch (Throwable t) {
            System.out.println("CClosedSuperRef " + t.getClass().getSimpleName());
        }
        try {
            CClosedStaticRef.go();
            System.out.println("CClosedStaticRef ok");
        } catch (Throwable t) {
            System.out.println("CClosedStaticRef " + t.getClass().getSimpleName());
        }
        try {
            CClosedOwnUnboundRef.go();
            System.out.println("CClosedOwnUnboundRef ok");
        } catch (Throwable t) {
            System.out.println("CClosedOwnUnboundRef " + t.getClass().getSimpleName());
        }
        try {
            CClosedUnboundRef.go();
            System.out.println("CClosedUnboundRef ok");
        } catch (Throwable t) {
            System.out.println("CClosedUnboundRef " + t.getClass().getSimpleName());
        }
        try {
            CClosedBoundRef.go();
            System.out.println("CClosedBoundRef ok");
        } catch (Throwable t) {
            System.out.println("CClosedBoundRef " + t.getClass().getSimpleName());
        }
        try {
            CClosedConstructorRef.go();
            System.out.println("CClosedConstructorRef ok");
        } catch (Throwable t) {
            System.out.println("CClosedConstructorRef " + t.getClass().getSimpleName());
        }
        try {
            CClosedNewObject.go();
            System.out.println("CClosedNewObject ok");
        } catch (Throwable t) {
            System.out.println("CClosedNewObject " + t.getClass().getSimpleName());
        }
        try {
            CClosedAnonymous.go();
            System.out.println("CClosedAnonymous ok");
        } catch (Throwable t) {
            System.out.println("CClosedAnonymous " + t.getClass().getSimpleName());
        }
        try {
            CClosedOtherReceiverField.go();
            System.out.println("CClosedOtherReceiverField ok");
        } catch (Throwable t) {
            System.out.println("CClosedOtherReceiverField " + t.getClass().getSimpleName());
        }
        try {
            CClosedOtherReceiverInvoke.go();
            System.out.println("CClosedOtherReceiverInvoke ok");
        } catch (Throwable t) {
            System.out.println("CClosedOtherReceiverInvoke " + t.getClass().getSimpleName());
        }
        try {
            CClosedOtherReceiverPut.go();
            System.out.println("CClosedOtherReceiverPut ok");
        } catch (Throwable t) {
            System.out.println("CClosedOtherReceiverPut " + t.getClass().getSimpleName());
        }
        try {
            CClosedMergedReceiver.go();
            System.out.println("CClosedMergedReceiver ok");
        } catch (Throwable t) {
            System.out.println("CClosedMergedReceiver " + t.getClass().getSimpleName());
        }
        try {
            CClosedSiblingReceiver.go();
            System.out.println("CClosedSiblingReceiver ok");
        } catch (Throwable t) {
            System.out.println("CClosedSiblingReceiver " + t.getClass().getSimpleName());
        }
        try {
            CClosedNestedClass.go();
            System.out.println("CClosedNestedClass ok");
        } catch (Throwable t) {
            System.out.println("CClosedNestedClass " + t.getClass().getSimpleName());
        }
        try {
            CSubInBaseLocal.go();
            System.out.println("CSubInBaseLocal ok");
        } catch (Throwable t) {
            System.out.println("CSubInBaseLocal " + t.getClass().getSimpleName());
        }
        try {
            CMidReceiver.go();
            System.out.println("CMidReceiver ok");
        } catch (Throwable t) {
            System.out.println("CMidReceiver " + t.getClass().getSimpleName());
        }
        try {
            CMidStatic.go();
            System.out.println("CMidStatic ok");
        } catch (Throwable t) {
            System.out.println("CMidStatic " + t.getClass().getSimpleName());
        }
    }
}

class CGetStaticPackage {
    static void go() {
        System.out.println(Members.sfPackage);
    }
}

class CPutStaticPackage {
    static void go() {
        Members.sfPackage = 5;
    }
}

class CGetFieldPackage {
    static void go() {
        System.out.println(new Members().fPackage);
    }
}

class CPutFieldPackage {
    static void go() {
        new Members().fPackage = 5;
    }
}

class CInvokeStaticPackage {
    static void go() {
        System.out.println(Members.smPackage());
    }
}

class CInvokeVirtualPackage {
    static void go() {
        System.out.println(new Members().imPackage());
    }
}

class CConstructPackage {
    static void go() {
        System.out.println(new Members(0) != null);
    }
}

class CStaticRefPackage {
    static void go() {
        java.util.function.IntSupplier s = Members::smPackage; System.out.println(s.getAsInt());
    }
}

class CBoundRefPackage {
    static void go() {
        java.util.function.IntSupplier s = new Members()::imPackage; System.out.println(s.getAsInt());
    }
}

class CGetStaticProtected {
    static void go() {
        System.out.println(Members.sfProtected);
    }
}

class CPutStaticProtected {
    static void go() {
        Members.sfProtected = 5;
    }
}

class CGetFieldProtected {
    static void go() {
        System.out.println(new Members().fProtected);
    }
}

class CPutFieldProtected {
    static void go() {
        new Members().fProtected = 5;
    }
}

class CInvokeStaticProtected {
    static void go() {
        System.out.println(Members.smProtected());
    }
}

class CInvokeVirtualProtected {
    static void go() {
        System.out.println(new Members().imProtected());
    }
}

class CConstructProtected {
    static void go() {
        System.out.println(new Members(0L) != null);
    }
}

class CStaticRefProtected {
    static void go() {
        java.util.function.IntSupplier s = Members::smProtected; System.out.println(s.getAsInt());
    }
}

class CBoundRefProtected {
    static void go() {
        java.util.function.IntSupplier s = new Members()::imProtected; System.out.println(s.getAsInt());
    }
}

class CGetStaticPrivate {
    static void go() {
        System.out.println(Members.sfPrivate);
    }
}

class CPutStaticPrivate {
    static void go() {
        Members.sfPrivate = 5;
    }
}

class CGetFieldPrivate {
    static void go() {
        System.out.println(new Members().fPrivate);
    }
}

class CPutFieldPrivate {
    static void go() {
        new Members().fPrivate = 5;
    }
}

class CInvokeStaticPrivate {
    static void go() {
        System.out.println(Members.smPrivate());
    }
}

class CInvokeVirtualPrivate {
    static void go() {
        System.out.println(new Members().imPrivate());
    }
}

class CConstructPrivate {
    static void go() {
        System.out.println(new Members('c') != null);
    }
}

class CStaticRefPrivate {
    static void go() {
        java.util.function.IntSupplier s = Members::smPrivate; System.out.println(s.getAsInt());
    }
}

class CBoundRefPrivate {
    static void go() {
        java.util.function.IntSupplier s = new Members()::imPrivate; System.out.println(s.getAsInt());
    }
}

class CClassGetStatic {
    static void go() {
        System.out.println(Hidden.sf);
    }
}

class CClassInvokeStatic {
    static void go() {
        System.out.println(Hidden.sm());
    }
}

class CClassNew {
    static void go() {
        System.out.println(new Hidden() != null);
    }
}

class CClassLiteral {
    static void go() {
        System.out.println(Hidden.class.getSimpleName());
    }
}

class CClassCheckcast {
    static void go() {
        Object o = Source.hidden(); System.out.println((Hidden) o != null);
    }
}

class CClassInstanceof {
    static void go() {
        Object o = Source.hidden(); System.out.println(o instanceof Hidden);
    }
}

class CClassNewArray {
    static void go() {
        System.out.println(new Hidden[1].length);
    }
}

class CClassMultiArray {
    static void go() {
        System.out.println(new Hidden[1][1].length);
    }
}

class CClassArrayLiteral {
    static void go() {
        System.out.println(Hidden[].class.getSimpleName());
    }
}

class CClassArrayClone {
    static void go() {
        Hidden[] all = new Hidden[1]; System.out.println(all.clone().length);
    }
}

class CClassReturnedArrayClone {
    static void go() {
        System.out.println(Source.array().clone().length);
    }
}

class CClassCatch {
    static void go() {
        try { throw new RuntimeException(); } catch (HiddenEx e) { System.out.println(); }
    }
}

class CClassStaticRef {
    static void go() {
        java.util.function.IntSupplier s = Hidden::sm; System.out.println(s.getAsInt());
    }
}

class CClassLambdaParameter {
    static void go() {
        java.util.function.Consumer<Hidden> s = (Hidden h) -> {}; s.accept(null);
    }
}

class CClassCapture {
    static void go() {
        Hidden h = Source.typed(); Runnable r = () -> Source.take(h); r.run();
    }
}

class CClassGenericCast {
    static void go() {
        java.util.List<Hidden> l = new java.util.ArrayList<>(); l.add(Source.typed()); Hidden h = l.get(0); System.out.println(h != null);
    }
}

class CClassSwitchPattern {
    static void go() {
        Object o = Source.hidden(); System.out.println(switch (o) { case Hidden h -> 1; default -> 2; });
    }
}

class CClassEnumSwitch {
    static void go() {
        switch (HiddenEnum.get()) { case A -> System.out.println(1); default -> System.out.println(2); }
    }
}

class CClassInvokeInterface {
    static void go() {
        System.out.println(Source.itf().m());
    }
}

class CClassLambdaInterface {
    static void go() {
        HiddenFi f = () -> {}; f.run();
    }
}

class CClassLambdaMarker {
    static void go() {
        Object f = (Runnable & HiddenMarker) () -> {}; System.out.println(f != null);
    }
}

class CClassVarHandle {
    static void go() throws Throwable {
        Object[] all = new Object[1];
        // The call's own type names `Hidden`, and nothing else here does.
        java.lang.invoke.MethodHandles.arrayElementVarHandle(Object[].class)
                .set(all, 0, Source.typed());
    }
}

class CClassSuperclass {
    static void go() {
        System.out.println(new ExtendsHidden() != null);
    }
}

class CClassSuperinterface {
    static void go() {
        System.out.println(new ImplementsHidden().d());
    }
}

class CClassAnonymous {
    static void go() {
        System.out.println(new HiddenSuperItf() {}.d());
    }
}

class CInterfaceInstancePrivate {
    static void go() {
        System.out.println(Itf.of().m());
    }
}

class CInterfaceStaticPrivate {
    static void go() {
        System.out.println(Itf.sm());
    }
}

class CNullCheckcast {
    static void go() {
        Object o = null; System.out.println((Hidden) o);
    }
}

class CNullInstanceof {
    static void go() {
        Object o = null; System.out.println(o instanceof Hidden);
    }
}

class CUnthrownCatch {
    static void go() {
        try { System.out.println(); } catch (HiddenEx e) { System.out.println(); }
    }
}

class CBaseThisField extends Base {
    static void go() {
        new CBaseThisField().run();
    }

    void run() {
        System.out.println(this.f);
    }
}

class CBaseSuperField extends Base {
    static void go() {
        new CBaseSuperField().run();
    }

    void run() {
        super.f = 7; System.out.println(super.f);
    }
}

class CBaseThisInvoke extends Base {
    static void go() {
        new CBaseThisInvoke().run();
    }

    void run() {
        System.out.println(im() + super.im());
    }
}

class CBaseOwnStatic extends Base {
    static void go() {
        new CBaseOwnStatic().run();
    }

    void run() {
        System.out.println(sf + sm());
    }
}

class CBaseNamedStatic extends Base {
    static void go() {
        new CBaseNamedStatic().run();
    }

    void run() {
        System.out.println(Base.sf + Base.sm());
    }
}

class CBaseThisRef extends Base {
    static void go() {
        new CBaseThisRef().run();
    }

    void run() {
        java.util.function.IntSupplier s = this::im; System.out.println(s.getAsInt());
    }
}

class CBaseSuperRef extends Base {
    static void go() {
        new CBaseSuperRef().run();
    }

    void run() {
        java.util.function.IntSupplier s = super::im; System.out.println(s.getAsInt());
    }
}

class CBaseStaticRef extends Base {
    static void go() {
        new CBaseStaticRef().run();
    }

    void run() {
        java.util.function.IntSupplier s = Base::sm; System.out.println(s.getAsInt());
    }
}

class CBaseOwnUnboundRef extends Base {
    static void go() {
        new CBaseOwnUnboundRef().run();
    }

    void run() {
        java.util.function.ToIntFunction<CBaseOwnUnboundRef> s = CBaseOwnUnboundRef::im; System.out.println(s.applyAsInt(this));
    }
}

class CBaseUnboundRef extends Base {
    static void go() {
        new CBaseUnboundRef().run();
    }

    void run() {
        java.util.function.ToIntFunction<Base> s = Base::im; System.out.println(s.applyAsInt(this));
    }
}

class CBaseBoundRef extends Base {
    static void go() {
        new CBaseBoundRef().run();
    }

    void run() {
        Base o = Base.make(); java.util.function.IntSupplier s = o::im; System.out.println(s.getAsInt());
    }
}

class CBaseConstructorRef extends Base {
    static void go() {
        new CBaseConstructorRef().run();
    }

    void run() {
        java.util.function.IntFunction<Base> s = Base::new; System.out.println(s.apply(1) != null);
    }
}

class CBaseNewObject extends Base {
    static void go() {
        new CBaseNewObject().run();
    }

    void run() {
        System.out.println(new Base(1) != null);
    }
}

class CBaseAnonymous extends Base {
    static void go() {
        new CBaseAnonymous().run();
    }

    void run() {
        System.out.println(new Base(1) {} != null);
    }
}

class CBaseOtherReceiverField extends Base {
    static void go() {
        new CBaseOtherReceiverField().run();
    }

    void run() {
        Base o = Base.make(); System.out.println(o.f);
    }
}

class CBaseOtherReceiverInvoke extends Base {
    static void go() {
        new CBaseOtherReceiverInvoke().run();
    }

    void run() {
        Base o = Base.make(); System.out.println(o.im());
    }
}

class CBaseOtherReceiverPut extends Base {
    static void go() {
        new CBaseOtherReceiverPut().run();
    }

    void run() {
        Base.make().f = 3;
    }
}

class CBaseMergedReceiver extends Base {
    static void go() {
        new CBaseMergedReceiver().run();
    }

    void run() {
        Base o = sm() > 0 ? Base.make() : this; System.out.println(o.f);
    }
}

class CBaseSiblingReceiver extends Base {
    static void go() {
        new CBaseSiblingReceiver().run();
    }

    void run() {
        System.out.println(new BaseSibling().f);
    }
}

class CBaseNestedClass extends Base {
    static void go() {
        new CBaseNestedClass().run();
    }

    void run() {
        new Object() { void g() { System.out.println(sm()); } }.g();
    }
}

class CClosedThisField extends Closed {
    static void go() {
        new CClosedThisField().run();
    }

    void run() {
        System.out.println(this.f);
    }
}

class CClosedSuperField extends Closed {
    static void go() {
        new CClosedSuperField().run();
    }

    void run() {
        super.f = 7; System.out.println(super.f);
    }
}

class CClosedThisInvoke extends Closed {
    static void go() {
        new CClosedThisInvoke().run();
    }

    void run() {
        System.out.println(im() + super.im());
    }
}

class CClosedOwnStatic extends Closed {
    static void go() {
        new CClosedOwnStatic().run();
    }

    void run() {
        System.out.println(sf + sm());
    }
}

class CClosedNamedStatic extends Closed {
    static void go() {
        new CClosedNamedStatic().run();
    }

    void run() {
        System.out.println(Closed.sf + Closed.sm());
    }
}

class CClosedThisRef extends Closed {
    static void go() {
        new CClosedThisRef().run();
    }

    void run() {
        java.util.function.IntSupplier s = this::im; System.out.println(s.getAsInt());
    }
}

class CClosedSuperRef extends Closed {
    static void go() {
        new CClosedSuperRef().run();
    }

    void run() {
        java.util.function.IntSupplier s = super::im; System.out.println(s.getAsInt());
    }
}

class CClosedStaticRef extends Closed {
    static void go() {
        new CClosedStaticRef().run();
    }

    void run() {
        java.util.function.IntSupplier s = Closed::sm; System.out.println(s.getAsInt());
    }
}

class CClosedOwnUnboundRef extends Closed {
    static void go() {
        new CClosedOwnUnboundRef().run();
    }

    void run() {
        java.util.function.ToIntFunction<CClosedOwnUnboundRef> s = CClosedOwnUnboundRef::im; System.out.println(s.applyAsInt(this));
    }
}

class CClosedUnboundRef extends Closed {
    static void go() {
        new CClosedUnboundRef().run();
    }

    void run() {
        java.util.function.ToIntFunction<Closed> s = Closed::im; System.out.println(s.applyAsInt(this));
    }
}

class CClosedBoundRef extends Closed {
    static void go() {
        new CClosedBoundRef().run();
    }

    void run() {
        Closed o = Closed.make(); java.util.function.IntSupplier s = o::im; System.out.println(s.getAsInt());
    }
}

class CClosedConstructorRef extends Closed {
    static void go() {
        new CClosedConstructorRef().run();
    }

    void run() {
        java.util.function.IntFunction<Closed> s = Closed::new; System.out.println(s.apply(1) != null);
    }
}

class CClosedNewObject extends Closed {
    static void go() {
        new CClosedNewObject().run();
    }

    void run() {
        System.out.println(new Closed(1) != null);
    }
}

class CClosedAnonymous extends Closed {
    static void go() {
        new CClosedAnonymous().run();
    }

    void run() {
        System.out.println(new Closed(1) {} != null);
    }
}

class CClosedOtherReceiverField extends Closed {
    static void go() {
        new CClosedOtherReceiverField().run();
    }

    void run() {
        Closed o = Closed.make(); System.out.println(o.f);
    }
}

class CClosedOtherReceiverInvoke extends Closed {
    static void go() {
        new CClosedOtherReceiverInvoke().run();
    }

    void run() {
        Closed o = Closed.make(); System.out.println(o.im());
    }
}

class CClosedOtherReceiverPut extends Closed {
    static void go() {
        new CClosedOtherReceiverPut().run();
    }

    void run() {
        Closed.make().f = 3;
    }
}

class CClosedMergedReceiver extends Closed {
    static void go() {
        new CClosedMergedReceiver().run();
    }

    void run() {
        Closed o = sm() > 0 ? Closed.make() : this; System.out.println(o.f);
    }
}

class CClosedSiblingReceiver extends Closed {
    static void go() {
        new CClosedSiblingReceiver().run();
    }

    void run() {
        System.out.println(new ClosedSibling().f);
    }
}

class CClosedNestedClass extends Closed {
    static void go() {
        new CClosedNestedClass().run();
    }

    void run() {
        new Object() { void g() { System.out.println(sm()); } }.g();
    }
}

class CSubInBaseLocal extends Base {
    static void go() {
        new CSubInBaseLocal().run();
    }

    void run() {
        Base o = new CSubInBaseLocal(); System.out.println(o.im());
    }
}

class CMidReceiver extends Base {
    static void go() {
        new CMidReceiver().run();
    }

    void run() {
        System.out.println(new Mid().im());
    }
}

class CMidStatic extends Base {
    static void go() {
        new CMidStatic().run();
    }

    void run() {
        System.out.println(Mid.sf + Mid.sm());
    }
}

class BaseSibling extends Base {}

class ClosedSibling extends Closed {}

class ExtendsHidden extends HiddenSuper {}

class ImplementsHidden implements HiddenSuperItf {}
