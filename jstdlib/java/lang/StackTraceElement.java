package java.lang;

import java.util.Objects;
import brolga.internal.Throwables;

/**
 * One frame of a stack trace. Written from the API documentation of
 * {@code java.lang.StackTraceElement}.
 */
public final class StackTraceElement implements java.io.Serializable {
    private static final long serialVersionUID = 6992337162326171013L;

    private final String classLoaderName;
    private final String moduleName;
    private final String moduleVersion;
    private final String declaringClass;
    private final String methodName;
    private final String fileName;
    private final int lineNumber;

    /** The runtime made this element, so its class loader is a built-in one and not shown. */
    private final transient boolean fromRuntime;

    public StackTraceElement(String declaringClass, String methodName, String fileName,
            int lineNumber) {
        this(null, null, null, declaringClass, methodName, fileName, lineNumber);
    }

    public StackTraceElement(String classLoaderName, String moduleName, String moduleVersion,
            String declaringClass, String methodName, String fileName, int lineNumber) {
        this(classLoaderName, moduleName, moduleVersion, declaringClass, methodName, fileName,
                lineNumber, false);
    }

    private StackTraceElement(String classLoaderName, String moduleName, String moduleVersion,
            String declaringClass, String methodName, String fileName, int lineNumber,
            boolean fromRuntime) {
        this.classLoaderName = classLoaderName;
        this.moduleName = moduleName;
        this.moduleVersion = moduleVersion;
        this.declaringClass = Objects.requireNonNull(declaringClass, "Declaring class is null");
        this.methodName = Objects.requireNonNull(methodName, "Method name is null");
        this.fileName = fileName;
        this.lineNumber = lineNumber;
        this.fromRuntime = fromRuntime;
    }

    /**
     * A frame of a trace the runtime captured. A standard library class is in the
     * {@code java.base} module; a program class is in the unnamed module of the application
     * class loader.
     */
    public static StackTraceElement __jrtFrame(String declaringClass, String methodName,
            String fileName, int lineNumber, boolean library) {
        return new StackTraceElement(library ? null : "app", library ? "java.base" : null, null,
                declaringClass, methodName, fileName, lineNumber, true);
    }

    public String getFileName() {
        return fileName;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    public String getModuleName() {
        return moduleName;
    }

    public String getModuleVersion() {
        return moduleVersion;
    }

    public String getClassLoaderName() {
        return classLoaderName;
    }

    public String getClassName() {
        return declaringClass;
    }

    public String getMethodName() {
        return methodName;
    }

    public boolean isNativeMethod() {
        return lineNumber == -2;
    }

    /**
     * {@code loader/module@version/class.method(file:line)}, without the parts an element lacks.
     * The loader of a frame the runtime made is a built-in one, which is not shown.
     */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder();
        boolean loader = !fromRuntime && present(classLoaderName);
        boolean module = present(moduleName);
        if (loader) {
            text.append(classLoaderName).append('/');
        }
        if (module) {
            text.append(moduleName);
            if (present(moduleVersion)) {
                text.append('@').append(moduleVersion);
            }
        }
        // With a loader and no module, the module's place stays empty: "loader//".
        if (loader || module) {
            text.append('/');
        }
        text.append(declaringClass).append('.').append(methodName).append('(');
        if (isNativeMethod()) {
            text.append("Native Method");
        } else if (fileName == null) {
            text.append("Unknown Source");
        } else {
            text.append(fileName);
            if (lineNumber >= 0) {
                text.append(':').append(Throwables.decimal(lineNumber));
            }
        }
        return text.append(')').toString();
    }

    private static boolean present(String part) {
        return part != null && !part.isEmpty();
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj instanceof Throwables.Frame f) {
            return Throwables.sameAsFrame(this, f);
        }
        return obj instanceof StackTraceElement e
                && lineNumber == e.lineNumber
                && declaringClass.equals(e.declaringClass)
                && methodName.equals(e.methodName)
                && Objects.equals(fileName, e.fileName)
                && Objects.equals(classLoaderName, e.classLoaderName)
                && Objects.equals(moduleName, e.moduleName)
                && Objects.equals(moduleVersion, e.moduleVersion);
    }

    @Override
    public int hashCode() {
        return Objects.hash(classLoaderName, moduleName, moduleVersion, declaringClass,
                methodName, fileName, lineNumber);
    }
}
