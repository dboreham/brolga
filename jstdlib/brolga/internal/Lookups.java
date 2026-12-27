package brolga.internal;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Objects;

/**
 * What the generated lookups of method handles leave to Java: the checks of the arguments and
 * what each refusal throws. The exceptions and their messages are those a probe prints on a JVM
 * for the same lookup.
 */
public final class Lookups {
    private Lookups() {
    }

    /**
     * Checks the arguments of a lookup, and returns the name and descriptor that the generated
     * code compares.
     */
    public static String key(MethodHandles.Lookup lookup, Class<?> refc, String name, MethodType type) {
        Objects.requireNonNull(lookup);
        Objects.requireNonNull(refc);
        Objects.requireNonNull(type);
        if (name == null) {
            throw new NullPointerException("Cannot invoke \"String.startsWith(String)\" because \"name\" is null");
        }
        if (name.equals("<init>") || name.equals("<clinit>")) {
            throw Lookups.<RuntimeException>unchecked(illegal(name));
        }
        return name + "." + type.descriptorString();
    }

    /** A name that no lookup of a method takes. */
    public static Throwable illegal(String name) {
        return new NoSuchMethodException("illegal method name: " + name);
    }

    /** The type of the handle of an instance method of {@code type}: it takes its receiver first. */
    public static MethodType taking(MethodType type, Class<?> receiver) {
        return MethodType.methodType(type.returnType(), receiver, type.parameterArray());
    }

    /** Throws a checked exception from a method that does not declare it. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException unchecked(Throwable thrown) throws T {
        throw (T) thrown;
    }

    private static String described(Class<?> refc, String name, MethodType type, String reference) {
        return "no such method: " + refc.getName() + "." + name + type + "/" + reference;
    }

    /** No method of this name and type. */
    public static Throwable absent(Class<?> refc, String name, MethodType type, String reference) {
        return new NoSuchMethodException(described(refc, name, type, reference));
    }

    /** A method that the lookup may not have, or one of the other kind. */
    public static Throwable refused(Class<?> refc, String name, MethodType type, String reference) {
        return new IllegalAccessException(described(refc, name, type, reference));
    }

    /**
     * A public method of the JDK that this library has no handle of: it lacks the method, or a
     * handle could not run it for its caller. The answer is an {@code Error}, so that a program
     * that takes a missing method as an answer does not take this one so.
     */
    public static Throwable lacking(Class<?> refc, String name, MethodType type, String declarer) {
        return new Error("this standard library has no handle of " + declarer + "." + name + type
                + ", which the JDK has, so the lookup on " + refc.getName() + " cannot answer");
    }

    /** A class that the lookup's class may not name. */
    public static Throwable hidden(Class<?> refc, MethodHandles.Lookup lookup) {
        return new IllegalAccessException("symbolic reference class is not accessible: class " + refc.getName()
                + ", from class " + lookup.lookupClass().getName());
    }

    /** A class that reaches a lookup in a helper without any call of the helper naming it. */
    public static Throwable unnamed(Class<?> refc) {
        Objects.requireNonNull(refc);
        return new Error("no call of the method that looks up on " + refc.getName() + " names that class");
    }

    /** The receiver of an instance method, which a handle checks as the JVM does. */
    public static Object receiver(Object receiver) {
        if (receiver == null) {
            throw new NullPointerException();
        }
        return receiver;
    }

    /**
     * Ends a lookup whose class holds only the members of {@code name}, and of {@code descriptor}
     * if that is not null, when it is asked for anything else: the compiler planned it wrongly.
     */
    public static void planned(String asked, MethodType type, String name, String descriptor) {
        if (!name.equals(asked)
                || descriptor != null && (type == null || !descriptor.equals(type.descriptorString()))) {
            throw new Error("the compiler planned this lookup for " + name
                    + (descriptor == null ? "" : descriptor) + ", and it asks for " + asked + type);
        }
    }
}
