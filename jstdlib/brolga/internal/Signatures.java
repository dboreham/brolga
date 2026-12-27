package brolga.internal;

import java.io.Serializable;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.GenericSignatureFormatError;
import java.lang.reflect.MalformedParameterizedTypeException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Objects;

/**
 * {@code Class.getGenericSuperclass}, {@code getGenericInterfaces} and {@code getTypeParameters},
 * read from the table the compiler builds (its {@code signatures.rs}, which these constants
 * repeat). A program carries the table only when it compiles one of the three.
 *
 * <p>Each answer is kept, so asking again gives the same objects in a new array (fixture
 * {@code GenericTypes}). A part that throws is read again each time.
 */
public final class Signatures {
    private static final int REFUSED = 0;
    private static final int TOO_DEEP_TO_READ = 2;

    private static final int TYPES = 0;
    private static final int TYPE_NOT_PRESENT = 1;
    private static final int NO_CLASS_DEFINITION = 2;
    private static final int MALFORMED_PARAMETERIZED = 3;
    private static final int FORMAT_ERROR = 4;
    private static final int TOO_DEEP = 5;
    private static final int TOO_MANY_DIMENSIONS = 6;
    private static final int NO_ENCLOSING_METHOD = 7;
    private static final int MALFORMED_ENCLOSING_METHOD = 8;
    private static final int ENDLESS_SCOPES = 9;

    private static final int CLASS = 0;
    private static final int PARAMETERIZED = 1;
    private static final int ARRAY = 2;
    private static final int VARIABLE = 3;
    private static final int UNBOUNDED = 4;
    private static final int EXTENDS = 5;
    private static final int SUPER = 6;

    /** The compiler's bound, {@code MAX_NESTING} of its parser. */
    private static final String NESTED_TOO_DEEP =
            "brolgac reads type arguments nested at most 100 deep";

    private static final HashMap<Class<?>, Declared> DECLARED = new HashMap<>();

    /** What has been read of one class. */
    private static final class Declared {
        Type superclass;
        Type[] interfaces;
        TypeVariable<?>[] parameters;
    }

    private static native int record(Class<?> cls);

    private static native int byteAt(int at);

    private static native Class<?> classAt(int index);

    /** Primitive types, arrays, {@code Object} and {@code Record} need no record. */
    private static boolean fixed(Class<?> cls) {
        return cls.isPrimitive() || cls.isArray() || cls == Object.class || cls == Record.class;
    }

    private static Declared declared(Class<?> cls) {
        Declared found = DECLARED.get(cls);
        if (found == null) {
            found = new Declared();
            DECLARED.put(cls, found);
        }
        return found;
    }

    public static Type getGenericSuperclass(Class<?> cls) {
        // The documented null, which the JVM does not give for a faulty interface signature.
        if (cls.isInterface()) {
            return null;
        }
        if (fixed(cls)) {
            return cls.isArray() ? Object.class : cls.getSuperclass();
        }
        Declared declared = DECLARED.get(cls);
        if (declared != null && declared.superclass != null) {
            return declared.superclass;
        }
        int at = record(cls);
        if (at < 0) {
            // Nothing to keep.
            return cls.getSuperclass();
        }
        declared = declared(cls);
        Reader in = new Reader(at);
        in.checkFormat();
        in.skipParameters();
        Type[] types = in.part();
        declared.superclass = types.length == 0 ? cls.getSuperclass() : types[0];
        return declared.superclass;
    }

    public static Type[] getGenericInterfaces(Class<?> cls) {
        if (cls.isArray()) {
            return new Type[] {Cloneable.class, Serializable.class};
        }
        if (fixed(cls)) {
            return new Type[0];
        }
        Declared declared = declared(cls);
        if (declared.interfaces == null) {
            int at = record(cls);
            if (at < 0) {
                declared.interfaces = new Type[0];
            } else {
                Reader in = new Reader(at);
                in.checkFormat();
                in.skipParameters();
                in.skipPart();
                declared.interfaces = in.part();
            }
        }
        return declared.interfaces.clone();
    }

    public static TypeVariable<?>[] getTypeParameters(Class<?> cls) {
        if (fixed(cls)) {
            return new TypeVariable<?>[0];
        }
        Declared declared = declared(cls);
        if (declared.parameters == null) {
            int at = record(cls);
            if (at < 0) {
                declared.parameters = new TypeVariable<?>[0];
            } else {
                Reader in = new Reader(at);
                in.checkFormat();
                TypeVariable<?>[] parameters = new TypeVariable<?>[in.number()];
                for (int i = 0; i < parameters.length; i++) {
                    parameters[i] = new Variable(at, in.string(), in.at);
                    in.skipPart();
                }
                declared.parameters = parameters;
            }
        }
        return declared.parameters.clone();
    }

    /** Reads the records from a position. */
    private static final class Reader {
        int at;

        Reader(int at) {
            this.at = at;
        }

        private int next() {
            return byteAt(at++);
        }

        int number() {
            int value = 0;
            int shift = 0;
            int read;
            do {
                read = next();
                value |= (read & 0x7f) << shift;
                shift += 7;
            } while (read >= 0x80);
            return value;
        }

        String string() {
            char[] units = new char[number()];
            for (int i = 0; i < units.length; i++) {
                units[i] = (char) number();
            }
            return new String(units);
        }

        void checkFormat() {
            int kind = next();
            if (kind == REFUSED) {
                throw new GenericSignatureFormatError();
            }
            if (kind == TOO_DEEP_TO_READ) {
                throw new GenericSignatureFormatError(NESTED_TOO_DEEP);
            }
        }

        void skipPart() {
            int length = number();
            at += length;
        }

        void skipParameters() {
            for (int left = number(); left > 0; left--) {
                string();
                skipPart();
            }
        }

        /** The types of the part here, or the exception that the JVM throws for it. */
        Type[] part() {
            number();
            int outcome = next();
            if (outcome == TYPES) {
                return types(number());
            }
            if (outcome == TYPE_NOT_PRESENT) {
                String name = string();
                Throwable cause = next() == 0 ? null : new ClassNotFoundException(name);
                throw new TypeNotPresentException(name, cause);
            }
            if (outcome == NO_CLASS_DEFINITION) {
                String name = string();
                NoClassDefFoundError error = new NoClassDefFoundError(name);
                if (next() != 0) {
                    error.initCause(new ClassNotFoundException(name.replace('/', '.')));
                }
                throw error;
            }
            if (outcome == MALFORMED_PARAMETERIZED) {
                String raw = string();
                int formal = number();
                int actual = number();
                // The JVM's message (fixture GenericFaults).
                throw new MalformedParameterizedTypeException(
                        "Mismatch of count of formal and actual type arguments in constructor of "
                                + raw + ": " + formal + " formal argument(s) " + actual
                                + " actual argument(s)");
            }
            if (outcome == FORMAT_ERROR) {
                throw new GenericSignatureFormatError();
            }
            if (outcome == TOO_DEEP) {
                throw new GenericSignatureFormatError(NESTED_TOO_DEEP);
            }
            if (outcome == TOO_MANY_DIMENSIONS) {
                // What the JVM throws where the type would be a class.
                throw new UnsupportedOperationException(new IllegalArgumentException());
            }
            if (outcome == NO_ENCLOSING_METHOD) {
                throw new InternalError(
                        next() == 0
                                ? "Enclosing method not found"
                                : "Enclosing constructor not found");
            }
            if (outcome == MALFORMED_ENCLOSING_METHOD) {
                throw new InternalError("Malformed enclosing method information");
            }
            if (outcome == ENDLESS_SCOPES) {
                throw new StackOverflowError();
            }
            throw new AssertionError(outcome);
        }

        private Type[] types(int count) {
            Type[] types = new Type[count];
            for (int i = 0; i < count; i++) {
                types[i] = type();
            }
            return types;
        }

        private Type type() {
            int kind = next();
            if (kind == CLASS) {
                return classAt(number());
            }
            if (kind == PARAMETERIZED) {
                Type owner = next() == 0 ? null : type();
                Class<?> raw = classAt(number());
                return new Parameterized(owner, raw, types(number()));
            }
            if (kind == ARRAY) {
                int dimensions = number();
                Type array = type();
                for (int i = 0; i < dimensions; i++) {
                    array = new ArrayOf(array);
                }
                return array;
            }
            if (kind == VARIABLE) {
                int scope = next() | next() << 8 | next() << 16 | next() << 24;
                int position = number();
                // Past the record's kind and its parameter count.
                Reader in = new Reader(scope + 1);
                in.number();
                for (int i = 0; i < position; i++) {
                    in.string();
                    in.skipPart();
                }
                return new Variable(scope, in.string(), in.at);
            }
            if (kind == UNBOUNDED) {
                return new Wildcard(-1, -1);
            }
            if (kind != EXTENDS && kind != SUPER) {
                throw new AssertionError(kind);
            }
            int bound = at;
            skipPart();
            return kind == EXTENDS ? new Wildcard(bound, -1) : new Wildcard(-1, bound);
        }
    }

    // The hash codes below are what a probe of the JVM's values gives: the parts' hash codes
    // combined by exclusive or. A program's own implementation that equals one of these types
    // shares its hash code only so (fixture GenericTypes).

    private static final class Parameterized implements ParameterizedType {
        private final Type owner;
        private final Class<?> raw;
        private final Type[] arguments;

        Parameterized(Type owner, Class<?> raw, Type[] arguments) {
            this.owner = owner;
            this.raw = raw;
            this.arguments = arguments;
        }

        @Override
        public Type[] getActualTypeArguments() {
            return arguments.clone();
        }

        @Override
        public Type getRawType() {
            return raw;
        }

        @Override
        public Type getOwnerType() {
            return owner;
        }

        /** Any implementation with equal parts, asked for them in this order until one differs. */
        @Override
        public boolean equals(Object other) {
            return other instanceof ParameterizedType type
                    && Objects.equals(owner, type.getOwnerType())
                    && raw.equals(type.getRawType())
                    && Arrays.equals(arguments, type.getActualTypeArguments());
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(arguments) ^ Objects.hashCode(owner) ^ raw.hashCode();
        }

        @Override
        public String toString() {
            StringBuilder out = new StringBuilder();
            if (owner instanceof ParameterizedType outer) {
                Class<?> outerClass = (Class<?>) outer.getRawType();
                out.append(outer.getTypeName())
                        .append(raw.getName().substring(outerClass.getName().length()));
            } else {
                out.append(raw.getName());
            }
            if (arguments.length > 0) {
                String separator = "<";
                for (Type argument : arguments) {
                    out.append(separator).append(argument.getTypeName());
                    separator = ", ";
                }
                out.append('>');
            }
            return out.toString();
        }
    }

    private static final class ArrayOf implements GenericArrayType {
        private final Type component;

        ArrayOf(Type component) {
            this.component = component;
        }

        @Override
        public Type getGenericComponentType() {
            return component;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof GenericArrayType type
                    && component.equals(type.getGenericComponentType());
        }

        @Override
        public int hashCode() {
            return component.hashCode();
        }

        @Override
        public String toString() {
            return component.getTypeName() + "[]";
        }
    }

    /**
     * Each bound is read when first asked, so only that call throws for one that cannot be had
     * (fixture {@code GenericFaults}).
     */
    private static final class Wildcard implements WildcardType {
        /** Where each written bound's part starts, or -1. */
        private final int upperAt;

        private final int lowerAt;
        private Type[] upper;
        private Type[] lower;

        Wildcard(int upperAt, int lowerAt) {
            this.upperAt = upperAt;
            this.lowerAt = lowerAt;
        }

        @Override
        public Type[] getUpperBounds() {
            if (upper == null) {
                upper = upperAt < 0 ? new Type[] {Object.class} : new Reader(upperAt).part();
            }
            return upper.clone();
        }

        @Override
        public Type[] getLowerBounds() {
            if (lower == null) {
                lower = lowerAt < 0 ? new Type[0] : new Reader(lowerAt).part();
            }
            return lower.clone();
        }

        /**
         * The lower bounds first, so different ones answer without reading an upper bound
         * (fixture {@code GenericEquality}). A bound that cannot be had throws, also against
         * this same object.
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof WildcardType type
                    && Arrays.equals(getLowerBounds(), type.getLowerBounds())
                    && Arrays.equals(getUpperBounds(), type.getUpperBounds());
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(getUpperBounds()) ^ Arrays.hashCode(getLowerBounds());
        }

        @Override
        public String toString() {
            Type[] below = getLowerBounds();
            if (below.length > 0) {
                return "? super " + below[0].getTypeName();
            }
            Type above = getUpperBounds()[0];
            return above == Object.class ? "?" : "? extends " + above.getTypeName();
        }
    }

    /**
     * One variable of the class or method whose record is at {@code scope}. The JVM equates only
     * its own variables (fixture {@code GenericTypes}).
     */
    private static final class Variable implements TypeVariable<GenericDeclaration> {
        private final int scope;
        private final String name;
        private final int boundsAt;
        private Type[] bounds;

        Variable(int scope, String name, int boundsAt) {
            this.scope = scope;
            this.name = name;
            this.boundsAt = boundsAt;
        }

        @Override
        public String getName() {
            return name;
        }

        /** Read when first asked, as the documentation requires. */
        @Override
        public Type[] getBounds() {
            if (bounds == null) {
                bounds = new Reader(boundsAt).part();
            }
            return bounds.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Variable variable
                    && scope == variable.scope
                    && name.equals(variable.name);
        }

        @Override
        public int hashCode() {
            return 31 * scope + name.hashCode();
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
