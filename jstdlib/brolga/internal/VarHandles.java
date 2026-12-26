package brolga.internal;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.invoke.WrongMethodTypeException;
import java.util.Objects;

/**
 * What the generated lookups and accesses of {@code VarHandle}s leave to Java: the checks, the
 * conversions of a site's types and what each refusal throws, with the messages a probe prints on
 * a JVM.
 */
public final class VarHandles {
    private VarHandles() {
    }

    /** Checks the arguments of a lookup. */
    public static void arguments(MethodHandles.Lookup lookup, Class<?> refc, String name, Class<?> type) {
        Objects.requireNonNull(lookup);
        Objects.requireNonNull(refc);
        Objects.requireNonNull(name);
        Objects.requireNonNull(type);
    }

    private static String member(Class<?> owner, String name, Class<?> type, boolean isStatic) {
        return owner.getName() + "." + name + "/" + type.getName() + (isStatic ? "/getStatic" : "/getField");
    }

    private static String from(MethodHandles.Lookup lookup) {
        return ", from class " + lookup.lookupClass().getName();
    }

    public static Throwable absent(Class<?> refc, String name, Class<?> type, boolean isStatic) {
        return new NoSuchFieldException("no such field: " + member(refc, name, type, isStatic));
    }

    /** A static field asked for as an instance field, or the other way round. */
    public static Throwable otherKind(Class<?> declarer, String name, Class<?> type, boolean isStatic,
            MethodHandles.Lookup lookup) {
        return new IllegalAccessException("expected a " + (isStatic ? "non-static" : "static") + " field: "
                + member(declarer, name, type, isStatic) + from(lookup));
    }

    /** A field the lookup may not have; {@code why} is {@code private}, {@code protected} and so on. */
    public static Throwable refused(String why, Class<?> declarer, String name, Class<?> type, boolean isStatic,
            MethodHandles.Lookup lookup) {
        return new IllegalAccessException("member is " + why + ": " + member(declarer, name, type, isStatic)
                + from(lookup));
    }

    /**
     * A field of the JDK that this library lacks. The answer is an {@code Error}, so that a
     * program that takes a missing field as an answer does not take this one so.
     */
    public static Throwable lacking(Class<?> refc, String name, String declarer) {
        return new Error("this standard library has no field " + declarer + "." + name
                + ", which the JDK has, so the lookup on " + refc.getName() + " cannot answer");
    }

    /**
     * Ends a lookup, by a class only known at run time, on a class of the JDK. The lookup has no
     * list of that class's fields, so it cannot say that the field does not exist.
     */
    public static void unlisted(Class<?> refc, String name) {
        String owner = refc.getName();
        if (owner.startsWith("java.") || owner.startsWith("javax.")) {
            throw new Error("this standard library cannot look up " + owner + "." + name
                    + " on a class of the JDK that is only known at run time");
        }
    }

    /** The type of an access of {@code type}, written with the handle as its first parameter. */
    private static String withHandle(MethodType type) {
        String text = type.toString();
        return text.startsWith("()") ? "(VarHandle" + text.substring(1) : "(VarHandle," + text.substring(1);
    }

    public static Throwable wrongType(MethodType handle, MethodType site) {
        return new WrongMethodTypeException(
                "cannot convert MethodHandle" + withHandle(handle) + " to " + withHandle(site));
    }

    public static Throwable wrongExactType(MethodType handle, MethodType site) {
        return new WrongMethodTypeException("handle's method type " + handle + " but found " + site);
    }

    /**
     * What an access of {@code mode} with a site of type {@code site} throws on a handle whose
     * class has no code for it: the types alone say which refusal it is.
     */
    public static Throwable refusedAccess(VarHandle handle, String mode, MethodType site) {
        VarHandle.AccessMode access = VarHandle.AccessMode.valueFromMethodName(mode);
        MethodType type = handle.accessModeType(access);
        if (handle.hasInvokeExactBehavior() && type != site) {
            return wrongExactType(type, site);
        }
        if (!handle.isAccessModeSupported(access)) {
            return new UnsupportedOperationException(mode);
        }
        return wrongType(type, site);
    }

    /** A receiver or value of a reference type, checked as {@code Class.cast} words it. */
    public static Object cast(Object value, Class<?> to) {
        if (value != null && !to.isInstance(value)) {
            throw new ClassCastException("Cannot cast " + value.getClass().getName() + " to " + to.getName());
        }
        return value;
    }

    /** What a value that no conversion to a primitive takes throws; {@code box} is the target's box. */
    private static ClassCastException unboxable(Object value, String box) {
        Objects.requireNonNull(value);
        if (!(value instanceof Boolean || value instanceof Character)) {
            // Anything that is no number fails here, with the message of the cast.
            Number number = (Number) value;
            Objects.requireNonNull(number);
        }
        return new ClassCastException("Cannot cast " + value.getClass().getName() + " to " + box);
    }

    public static boolean toBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b.booleanValue();
        }
        throw unboxable(value, "java.lang.Boolean");
    }

    public static byte toByte(Object value) {
        if (value instanceof Byte b) {
            return b.byteValue();
        }
        throw unboxable(value, "java.lang.Byte");
    }

    public static char toChar(Object value) {
        if (value instanceof Character c) {
            return c.charValue();
        }
        throw unboxable(value, "java.lang.Character");
    }

    public static short toShort(Object value) {
        if (value instanceof Short || value instanceof Byte) {
            return ((Number) value).shortValue();
        }
        throw unboxable(value, "java.lang.Short");
    }

    public static int toInt(Object value) {
        if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).intValue();
        }
        if (value instanceof Character c) {
            return c.charValue();
        }
        throw unboxable(value, "java.lang.Integer");
    }

    public static long toLong(Object value) {
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).longValue();
        }
        if (value instanceof Character c) {
            return c.charValue();
        }
        throw unboxable(value, "java.lang.Long");
    }

    public static float toFloat(Object value) {
        if (value instanceof Float || value instanceof Long || value instanceof Integer || value instanceof Short
                || value instanceof Byte) {
            return ((Number) value).floatValue();
        }
        if (value instanceof Character c) {
            return c.charValue();
        }
        throw unboxable(value, "java.lang.Float");
    }

    public static double toDouble(Object value) {
        if (value instanceof Double || value instanceof Float || value instanceof Long || value instanceof Integer
                || value instanceof Short || value instanceof Byte) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof Character c) {
            return c.charValue();
        }
        throw unboxable(value, "java.lang.Double");
    }
}
