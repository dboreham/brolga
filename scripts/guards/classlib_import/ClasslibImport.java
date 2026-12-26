import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Renames TeaVM class library sources to the JDK classes they stand for.
 *
 * <p>javac attributes each input file against the TeaVM checkout. Only trees whose resolved
 * element is a TeaVM substitute class are renamed, so string literals, comments and longer
 * identifiers never change. TeaVM annotations that reshape a class are applied, annotations that
 * bind natives or inform TeaVM's optimizer are dropped, and any other TeaVM annotation refuses
 * the file.
 *
 * <p>Usage: {@code java ClasslibImport.java --root CHECKOUT --sourcepath PATH --classpath JARS --out
 * DIR --report FILE [--accept-transformed CLASS=TRANSFORMERS]... UPSTREAM_FILE...}
 *
 * <p>A class that a TeaVM class transformer rewrites is refused unless {@code --accept-transformed}
 * names it together with exactly the transformers listed for it in {@code TRANSFORMED}. Such a file
 * is not what TeaVM runs, so it must be edited by hand to do what the transformer did.
 */
public final class ClasslibImport {
    private static final String PREFIX = "org.teavm.classlib.";

    /** TeaVM substitutes this package, ThreeTen-Backport, for java.time without renaming its classes. */
    private static final String THREETEN = "org.threeten.bp";

    /** Annotations that bind a native to a TeaVM backend or only inform TeaVM's optimizer. */
    private static final Set<String> DROPPED = Set.of(
            "org.teavm.interop.Import",
            "org.teavm.backend.javascript.spi.GeneratedBy",
            "org.teavm.backend.javascript.spi.InjectedBy",
            "org.teavm.jso.JSBody",
            "org.teavm.interop.NoSideEffects",
            "org.teavm.interop.Intrinsified",
            "org.teavm.interop.Unmanaged",
            "org.teavm.interop.NoGcRoot",
            "org.teavm.dependency.PluggableDependency");

    private static final String RENAME = "org.teavm.interop.Rename";
    private static final String SUPERCLASS = "org.teavm.interop.Superclass";
    private static final String REMOVE = "org.teavm.interop.Remove";
    private static final Set<String> APPLIED = Set.of(RENAME, SUPERCLASS, REMOVE);

    /** JDK classes that a TeaVM class transformer rewrites after renaming, with the transformer. */
    private static final Map<String, String> TRANSFORMED = Map.ofEntries(
            Map.entry("java.lang.Object", "ObfuscationHacks, ReflectionTransformer, BaseClassesTransformation"),
            Map.entry("java.lang.Class", "ObfuscationHacks, ClassPatch"),
            Map.entry("java.lang.String", "DefaultStringTransformer, JSStringTransformer"),
            Map.entry("java.lang.Integer", "NumericClassTransformer, BaseClassesTransformation"),
            Map.entry("java.lang.Long", "NumericClassTransformer, BaseClassesTransformation"),
            Map.entry("java.lang.System", "SystemClassTransformer, BaseClassesTransformation"),
            Map.entry("java.lang.ClassLoader", "ClassLoaderResourceTransformation"),
            Map.entry("java.lang.ref.WeakReference", "WeakReferenceTransformation"),
            Map.entry("java.lang.ref.ReferenceQueue", "ReferenceQueueTransformation"),
            Map.entry("java.util.TimeZone", "DateTimeZoneProviderPatch"),
            Map.entry("java.util.regex.Pattern", "PatternCompileTransformer"),
            Map.entry("java.util.jar.Attributes", "ScalaHacks"));

    private static final Pattern APACHE = Pattern.compile(
            "Licensed under the Apache License, Version 2\\.0"
                    + "|Licensed to the Apache Software Foundation \\(ASF\\)[\\s\\S]*Apache License, Version 2\\.0");

    private record Edit(int start, int end, String text) {
        Edit {
            if (start < 0 || end < start) {
                throw new IllegalStateException("edit without a source range: " + start + ".." + end + " " + text);
            }
        }
    }

    private final Trees trees;
    private final Elements elements;
    private final Types types;
    private final Path root;
    private final List<String> report = new ArrayList<>();
    private final Map<String, String> acceptedTransformed;

    private ClasslibImport(JavacTask task, Path root, Map<String, String> acceptedTransformed) {
        this.acceptedTransformed = acceptedTransformed;
        this.trees = Trees.instance(task);
        this.elements = task.getElements();
        this.types = task.getTypes();
        this.root = root;
    }

    public static void main(String[] args) throws IOException {
        Path root = null;
        String sourcepath = null;
        String classpath = "";
        Path out = null;
        Path reportFile = null;
        List<Path> inputs = new ArrayList<>();
        Map<String, String> acceptedTransformed = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--root" -> root = Path.of(args[++i]);
                case "--sourcepath" -> sourcepath = args[++i];
                case "--classpath" -> classpath = args[++i];
                case "--out" -> out = Path.of(args[++i]);
                case "--report" -> reportFile = Path.of(args[++i]);
                case "--accept-transformed" -> {
                    String[] pair = args[++i].split("=", 2);
                    acceptedTransformed.put(pair[0], pair[1]);
                }
                default -> inputs.add(Path.of(args[i]));
            }
        }
        if (root == null || sourcepath == null || out == null || reportFile == null || inputs.isEmpty()) {
            System.err.println("usage: ClasslibImport --root DIR --sourcepath PATH --out DIR --report FILE FILE...");
            System.exit(2);
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8);
        List<String> options = List.of(
                "-proc:none", "-implicit:none", "-Xlint:none", "-encoding", "UTF-8", "-sourcepath", sourcepath,
                "-classpath", classpath);
        JavacTask task = (JavacTask) compiler.getTask(
                null, fm, diagnostics, options, null, fm.getJavaFileObjectsFromPaths(inputs));
        Iterable<? extends CompilationUnitTree> units = task.parse();
        task.analyze();
        boolean failed = false;
        for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
            if (d.getKind() == Diagnostic.Kind.ERROR) {
                System.err.println(d);
                failed = true;
            }
        }
        if (failed) {
            System.err.println("javac could not attribute the inputs against the TeaVM checkout");
            System.exit(2);
        }

        ClasslibImport importer =
                new ClasslibImport(task, root.toAbsolutePath().normalize(), acceptedTransformed);
        for (CompilationUnitTree unit : units) {
            importer.process(unit, out);
        }
        Files.write(reportFile, importer.report, StandardCharsets.UTF_8);
    }

    private static final class Refused extends RuntimeException {
        Refused(String reason) {
            super(reason);
        }
    }

    private void process(CompilationUnitTree unit, Path out) throws IOException {
        Path upstream = root.relativize(Path.of(unit.getSourceFile().toUri()).toAbsolutePath().normalize());
        try {
            Unit u = new Unit(unit);
            String text = u.rewrite();
            Path target = out.resolve(u.outputPath);
            Files.createDirectories(target.getParent());
            Files.writeString(target, text, StandardCharsets.UTF_8);
            report.add(String.join("\t", "file", u.outputPath, upstream.toString(), u.newTopName));
            report.addAll(u.notes);
        } catch (Refused e) {
            report.add(String.join("\t", "refused", upstream.toString(), e.getMessage()));
        }
    }

    // --- Name mapping ---

    private static PackageElement packageOf(Element e) {
        while (!(e instanceof PackageElement p)) {
            e = e.getEnclosingElement();
        }
        return p;
    }

    private static TypeElement topLevel(TypeElement t) {
        while (t.getEnclosingElement() instanceof TypeElement outer) {
            t = outer;
        }
        return t;
    }

    /**
     * Whether TeaVM substitutes this package for a JDK package. Classes in {@code org.teavm.classlib.java}
     * drop a {@code T} prefix; classes in {@code org.threeten.bp} keep their names.
     */
    private static boolean isSubstitutePackage(String pkg) {
        return pkg.equals(PREFIX + "java") || pkg.startsWith(PREFIX + "java.")
                || pkg.equals(THREETEN) || pkg.startsWith(THREETEN + ".");
    }

    private static boolean isThreeTen(String pkg) {
        return pkg.equals(THREETEN) || pkg.startsWith(THREETEN + ".");
    }

    /** Whether TeaVM's substitution rule maps this top-level class to a JDK class. */
    private static boolean isSubstitute(TypeElement top) {
        String pkg = packageOf(top).getQualifiedName().toString();
        String simple = top.getSimpleName().toString();
        if (!isSubstitutePackage(pkg)) {
            return false;
        }
        return isThreeTen(pkg)
                || simple.length() > 1 && simple.charAt(0) == 'T' && Character.isUpperCase(simple.charAt(1));
    }

    /** The JDK simple name of a mapped top-level class. */
    private static String mappedSimple(TypeElement top) {
        String simple = top.getSimpleName().toString();
        return isThreeTen(packageOf(top).getQualifiedName().toString()) ? simple : simple.substring(1);
    }

    private static boolean isMapped(TypeElement t) {
        return isSubstitute(topLevel(t));
    }

    private static String mappedPackage(String pkg) {
        return isThreeTen(pkg) ? "java.time" + pkg.substring(THREETEN.length()) : pkg.substring(PREFIX.length());
    }

    /** The JDK qualified name of a mapped type, nested types joined with dots. */
    private static String mappedQualified(TypeElement t) {
        TypeElement top = topLevel(t);
        String name = mappedPackage(packageOf(top).getQualifiedName().toString()) + "." + mappedSimple(top);
        String full = t.getQualifiedName().toString();
        return name + full.substring(top.getQualifiedName().length());
    }

    private String binaryInternal(TypeElement t) {
        String binary = elements.getBinaryName(t).toString();
        if (isMapped(t)) {
            TypeElement top = topLevel(t);
            String topBinary = elements.getBinaryName(top).toString();
            String mapped = mappedPackage(packageOf(top).getQualifiedName().toString()) + "." + mappedSimple(top);
            binary = mapped + binary.substring(topBinary.length());
        }
        return binary.replace('.', '/');
    }

    private String descriptor(TypeMirror type) {
        TypeMirror t = types.erasure(type);
        return switch (t.getKind()) {
            case BOOLEAN -> "Z";
            case BYTE -> "B";
            case CHAR -> "C";
            case SHORT -> "S";
            case INT -> "I";
            case LONG -> "J";
            case FLOAT -> "F";
            case DOUBLE -> "D";
            case VOID -> "V";
            case ARRAY -> "[" + descriptor(((ArrayType) t).getComponentType());
            case DECLARED -> "L" + binaryInternal((TypeElement) ((DeclaredType) t).asElement()) + ";";
            default -> throw new IllegalStateException("no descriptor for " + t);
        };
    }

    private static AnnotationMirror annotation(Element e, String name) {
        for (AnnotationMirror m : e.getAnnotationMirrors()) {
            if (((TypeElement) m.getAnnotationType().asElement()).getQualifiedName().contentEquals(name)) {
                return m;
            }
        }
        return null;
    }

    private static String stringValue(AnnotationMirror m) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> e : m.getElementValues().entrySet()) {
            if (e.getKey().getSimpleName().contentEquals("value")) {
                return (String) e.getValue().getValue();
            }
        }
        throw new Refused("annotation " + m + " has no value");
    }

    /**
     * The {@code @Rename} value of a method, or null. TeaVM renames only the declaration, and
     * call sites keep the name they were compiled with, so references are left alone.
     */
    private static String renamedTo(ExecutableElement method) {
        AnnotationMirror rename = annotation(method, RENAME);
        if (rename == null) {
            return null;
        }
        String value = stringValue(rename);
        if (!javax.lang.model.SourceVersion.isIdentifier(value) || method.getSimpleName().contentEquals("<init>")) {
            throw new Refused("@Rename(\"" + value + "\") on " + method + " has no plain Java form");
        }
        return value;
    }

    // --- One compilation unit ---

    private final class Unit {
        final CompilationUnitTree cu;
        final SourcePositions positions;
        final String src;
        final List<Edit> edits = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final String oldPackage;
        final String newPackage;
        String outputPath;
        String newTopName;
        TypeElement topType;

        Unit(CompilationUnitTree cu) {
            this.cu = cu;
            this.positions = trees.getSourcePositions();
            try {
                this.src = cu.getSourceFile().getCharContent(true).toString();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            if (cu.getPackage() == null) {
                throw new Refused("no package declaration");
            }
            this.oldPackage = cu.getPackageName().toString();
            if (!isSubstitutePackage(oldPackage)) {
                throw new Refused("package " + oldPackage + " is not a substitute for a JDK package");
            }
            this.newPackage = mappedPackage(oldPackage);
        }

        int start(Tree t) {
            return (int) positions.getStartPosition(cu, t);
        }

        int end(Tree t) {
            return (int) positions.getEndPosition(cu, t);
        }

        Element element(Tree t) {
            return trees.getElement(TreePath.getPath(cu, t));
        }

        String rewrite() {
            int header = checkLicence();
            List<? extends Tree> decls = cu.getTypeDecls();
            if (decls.size() != 1 || !(decls.get(0) instanceof ClassTree top)) {
                throw new Refused("expected exactly one top-level type");
            }
            TypeElement topElement = (TypeElement) element(top);
            topType = topElement;
            if (!isSubstitute(topElement)) {
                throw new Refused(topElement + " is not a TeaVM substitute class");
            }
            newTopName = mappedQualified(topElement);
            outputPath = newTopName.replace('.', '/') + ".java";
            String transformer = TRANSFORMED.get(newTopName);
            if (transformer != null) {
                if (!transformer.equals(acceptedTransformed.get(newTopName))) {
                    throw new Refused(newTopName + " is rewritten by TeaVM's " + transformer);
                }
                notes.add(String.join("\t", "transformed", outputPath, transformer));
            }

            edits.add(new Edit(start(cu.getPackageName()), end(cu.getPackageName()), newPackage));
            demoteDocComments(header, start(cu.getPackage()));
            for (ImportTree imp : cu.getImports()) {
                rewriteImport(imp);
            }
            new Scanner().scan(new TreePath(new TreePath(cu), top), null);

            StringBuilder out = new StringBuilder(src);
            edits.sort(Comparator.comparingInt(Edit::start));
            for (int i = 1; i < edits.size(); i++) {
                if (edits.get(i).start() < edits.get(i - 1).end()) {
                    throw new IllegalStateException("overlapping edits " + edits.get(i - 1) + " and " + edits.get(i));
                }
            }
            for (int i = edits.size() - 1; i >= 0; i--) {
                Edit e = edits.get(i);
                out.replace(e.start(), e.end(), e.text());
            }
            String original = isThreeTen(oldPackage)
                    ? topElement.getQualifiedName().toString() : topElement.getSimpleName().toString();
            out.insert(header, "\n/*\n"
                    + " *  Changed by the brolgac project: renamed from TeaVM's " + original + " to " + newTopName
                    + ",\n"
                    + " *  and possibly edited since. classlib/imported.toml records the upstream file and commit.\n"
                    + " */");
            return out.toString();
        }

        /**
         * Turns each doc comment between the licence header and the package declaration into a
         * block comment. javac reports a doc comment there as dangling, and the build treats
         * warnings as errors.
         */
        void demoteDocComments(int from, int to) {
            for (int at = src.indexOf("/**", from); at >= 0 && at < to; at = src.indexOf("/**", at + 3)) {
                if (!src.startsWith("/**/", at)) {
                    edits.add(new Edit(at, at + 3, "/*"));
                }
                at = src.indexOf("*/", at + 3);
            }
        }

        /** Checks the leading comment is an Apache-2.0 header and returns the offset just after it. */
        int checkLicence() {
            String trimmed = src.stripLeading();
            if (!trimmed.startsWith("/*")) {
                throw new Refused("no licence header");
            }
            int end = src.indexOf("*/") + 2;
            if (!APACHE.matcher(src.substring(0, end)).find()) {
                throw new Refused("licence header is not Apache-2.0");
            }
            return end;
        }

        void rewriteImport(ImportTree imp) {
            MemberSelectTree q = (MemberSelectTree) imp.getQualifiedIdentifier();
            if (imp.isStatic()) {
                Element owner = element(q.getExpression());
                if (owner instanceof TypeElement t && isMapped(t)) {
                    edits.add(new Edit(start(q.getExpression()), end(q.getExpression()), mappedQualified(t)));
                }
                return;
            }
            if (q.getIdentifier().contentEquals("*")) {
                Element e = element(q.getExpression());
                if (e instanceof PackageElement p) {
                    String pkg = p.getQualifiedName().toString();
                    if (isSubstitutePackage(pkg)) {
                        replaceOrDelete(imp, q.getExpression(), mappedPackage(pkg), mappedPackage(pkg));
                    }
                } else if (e instanceof TypeElement t && isMapped(t)) {
                    edits.add(new Edit(start(q.getExpression()), end(q.getExpression()), mappedQualified(t)));
                }
                return;
            }
            TypeElement t = (TypeElement) element(q);
            String name = t.getQualifiedName().toString();
            if (DROPPED.contains(name) || APPLIED.contains(name)) {
                deleteLine(start(imp), end(imp));
            } else if (isMapped(t)) {
                String mapped = mappedQualified(t);
                String pkg = mapped.substring(0, mapped.lastIndexOf('.'));
                replaceOrDelete(imp, q, mapped, t.getEnclosingElement() instanceof PackageElement ? pkg : null);
            }
        }

        /** Rewrites an import, or deletes it when it names a class in java.lang or this package. */
        void replaceOrDelete(ImportTree imp, Tree qualifier, String replacement, String importedPackage) {
            if (importedPackage != null && (importedPackage.equals("java.lang") || importedPackage.equals(newPackage))) {
                deleteLine(start(imp), end(imp));
            } else {
                edits.add(new Edit(start(qualifier), end(qualifier), replacement));
            }
        }

        /** Deletes a span, and its whole line when nothing else is on it. */
        void deleteLine(int s, int e) {
            int lineStart = src.lastIndexOf('\n', s - 1) + 1;
            int lineEnd = src.indexOf('\n', e);
            if (lineEnd < 0) {
                lineEnd = src.length();
            }
            if (src.substring(lineStart, s).isBlank() && src.substring(e, lineEnd).isBlank()) {
                edits.add(new Edit(lineStart, Math.min(lineEnd + 1, src.length()), ""));
            } else {
                int after = e < src.length() && src.charAt(e) == ' ' ? e + 1 : e;
                edits.add(new Edit(s, after, ""));
            }
        }

        /** Finds {@code name} as a whole word at or after {@code from}, followed by {@code next}. */
        int findName(int from, String name, String next) {
            Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\b\\s*" + next).matcher(src);
            if (!m.find(from)) {
                throw new IllegalStateException("cannot find " + name + " after offset " + from);
            }
            return m.start();
        }

        int afterModifiers(Tree owner, Tree modifiers) {
            int e = end(modifiers);
            return e > 0 ? e : start(owner);
        }

        final class Scanner extends TreePathScanner<Void, Void> {
            Element current() {
                return trees.getElement(getCurrentPath());
            }

            Element child(Tree t) {
                return trees.getElement(new TreePath(getCurrentPath(), t));
            }

            @Override
            public Void visitClass(ClassTree tree, Void unused) {
                TypeElement type = (TypeElement) current();
                if (type.getEnclosingElement() instanceof PackageElement) {
                    String simple = type.getSimpleName().toString();
                    Matcher m = Pattern.compile("\\b(class|interface|enum|record)\\s+(" + Pattern.quote(simple) + ")\\b")
                            .matcher(src);
                    if (!m.find(afterModifiers(tree, tree.getModifiers()))) {
                        throw new IllegalStateException("cannot find declaration of " + simple);
                    }
                    edits.add(new Edit(m.start(2), m.end(2), mappedSimple(type)));
                }

                // javac's Attr gives an anonymous class the `new` expression's type as its extends or
                // implements clause, as the same tree or as a copy without an end position. The
                // `new` expression is scanned already, so these clauses are skipped.
                if (tree.getSimpleName().isEmpty()) {
                    scan(tree.getModifiers(), null);
                    scan(tree.getMembers(), null);
                    return null;
                }
                AnnotationMirror superclass = annotation(type, SUPERCLASS);
                scan(tree.getModifiers(), null);
                scan(tree.getTypeParameters(), null);
                if (superclass != null) {
                    applySuperclass(tree, stringValue(superclass));
                } else {
                    scan(tree.getExtendsClause(), null);
                }
                scan(tree.getImplementsClause(), null);
                scan(tree.getPermitsClause(), null);
                scan(tree.getMembers(), null);
                return null;
            }

            void applySuperclass(ClassTree tree, String value) {
                Tree ext = tree.getExtendsClause();
                if (ext == null || value.isEmpty()) {
                    throw new Refused("@Superclass(\"" + value + "\") on a class without an extends clause");
                }
                String pkg = value.substring(0, value.lastIndexOf('.'));
                String text = pkg.equals("java.lang") || pkg.equals(newPackage)
                        ? value.substring(pkg.length() + 1) : value;
                edits.add(new Edit(start(ext), end(ext), text));
                notes.add(String.join("\t", "applied", outputPath, "Superclass", value));
            }

            @Override
            public Void visitMethod(MethodTree tree, Void unused) {
                ExecutableElement method = (ExecutableElement) current();
                if (annotation(method, REMOVE) != null) {
                    removeMember(tree);
                    notes.add(String.join("\t", "applied", outputPath, "Remove", method.toString()));
                    return null;
                }
                TypeElement owner = (TypeElement) method.getEnclosingElement();
                ExecutableElement replacement = renamedOnto(owner, method);
                if (replacement != null) {
                    removeMember(tree);
                    notes.add(String.join("\t", "applied", outputPath, "Rename", method + " replaced by " + replacement));
                    return null;
                }
                int from = tree.getReturnType() != null ? end(tree.getReturnType())
                        : tree.getTypeParameters().isEmpty() ? afterModifiers(tree, tree.getModifiers())
                        : end(tree.getTypeParameters().get(tree.getTypeParameters().size() - 1));
                if (tree.getName().contentEquals("<init>")) {
                    String simple = owner.getSimpleName().toString();
                    if (owner.getEnclosingElement() instanceof PackageElement && isMapped(owner)
                            && end(tree) > 0) {
                        int at = findName(from, simple, "\\(");
                        edits.add(new Edit(at, at + simple.length(), mappedSimple(owner)));
                    }
                } else {
                    String renamed = renamedTo(method);
                    if (renamed != null) {
                        int at = findName(from, tree.getName().toString(), "\\(");
                        edits.add(new Edit(at, at + tree.getName().length(), renamed));
                        notes.add(String.join("\t", "applied", outputPath, "Rename", method + " -> " + renamed));
                    }
                }
                if (method.getModifiers().contains(Modifier.NATIVE)) {
                    StringBuilder desc = new StringBuilder("(");
                    for (VariableElement p : method.getParameters()) {
                        desc.append(descriptor(p.asType()));
                    }
                    desc.append(')').append(descriptor(method.getReturnType()));
                    String name = renamedTo(method) != null ? renamedTo(method) : method.getSimpleName().toString();
                    notes.add(String.join("\t", "native", binaryInternal(owner), name, desc.toString()));
                }
                return super.visitMethod(tree, unused);
            }

            /**
             * The method of the same class whose {@code @Rename} gives it this method's name and
             * parameter types after renaming, or null. TeaVM keeps such a pair, a Java-level method
             * and the renamed one it binds at run time, and only one can survive renaming.
             */
            ExecutableElement renamedOnto(TypeElement owner, ExecutableElement method) {
                if (renamedTo(method) != null) {
                    return null;
                }
                String params = parameterDescriptors(method);
                for (Element e : owner.getEnclosedElements()) {
                    if (e instanceof ExecutableElement other && other != method
                            && method.getSimpleName().contentEquals(String.valueOf(renamedTo(other)))
                            && parameterDescriptors(other).equals(params)) {
                        return other;
                    }
                }
                return null;
            }

            String parameterDescriptors(ExecutableElement method) {
                StringBuilder desc = new StringBuilder();
                for (VariableElement p : method.getParameters()) {
                    desc.append(descriptor(p.asType()));
                }
                return desc.toString();
            }

            /** Deletes a member with its doc comment and the blank line before it. */
            void removeMember(Tree tree) {
                int s = start(tree);
                String before = src.substring(0, s).stripTrailing();
                if (before.endsWith("*/")) {
                    int doc = before.lastIndexOf("/**");
                    if (doc >= 0 && before.substring(doc).indexOf("*/") == before.length() - doc - 2) {
                        s = doc;
                    }
                }
                int lineStart = src.lastIndexOf('\n', s - 1) + 1;
                int previous = src.lastIndexOf('\n', lineStart - 2) + 1;
                if (lineStart > 0 && src.substring(previous, lineStart).isBlank()) {
                    edits.add(new Edit(previous, lineStart, ""));
                }
                deleteLine(s, end(tree));
            }

            /** Whether a type nested in this file has this simple name, so it would hide a renamed class. */
            boolean shadowed(String simple) {
                return nestedTypeNames(topType).contains(simple);
            }

            Set<String> nestedTypeNames(TypeElement type) {
                Set<String> names = new java.util.HashSet<>();
                for (Element e : type.getEnclosedElements()) {
                    if (e instanceof TypeElement nested) {
                        names.add(nested.getSimpleName().toString());
                        names.addAll(nestedTypeNames(nested));
                    }
                }
                return names;
            }

            /**
             * A {@code var} declaration, or an implicitly typed lambda parameter, carries a type tree
             * that javac synthesized from the inferred type. It has no source text, so it is skipped.
             */
            @Override
            public Void visitVariable(VariableTree tree, Void unused) {
                // An enum constant's initializer is a synthesized `new E(...)` whose class name has
                // no source text; only its arguments and body are in the file.
                if (current().getKind() == ElementKind.ENUM_CONSTANT
                        && tree.getInitializer() instanceof NewClassTree init) {
                    scan(tree.getModifiers(), null);
                    scan(init.getArguments(), null);
                    scan(init.getClassBody(), null);
                    return null;
                }
                if (tree.getType() != null && end(tree.getType()) < 0) {
                    scan(tree.getModifiers(), null);
                    scan(tree.getInitializer(), null);
                    return null;
                }
                return super.visitVariable(tree, unused);
            }

            @Override
            public Void visitAnnotation(AnnotationTree tree, Void unused) {
                TypeElement type = (TypeElement) child(tree.getAnnotationType());
                String name = type.getQualifiedName().toString();
                if (DROPPED.contains(name)) {
                    deleteLine(start(tree), end(tree));
                    notes.add(String.join("\t", "dropped", outputPath, type.getSimpleName().toString()));
                    return null;
                }
                if (APPLIED.contains(name)) {
                    deleteLine(start(tree), end(tree));
                    return null;
                }
                if (name.startsWith("org.teavm.")) {
                    throw new Refused("TeaVM annotation @" + name + " is not handled by the import tool");
                }
                return super.visitAnnotation(tree, unused);
            }

            @Override
            public Void visitIdentifier(IdentifierTree tree, Void unused) {
                Element e = current();
                if (e instanceof TypeElement t) {
                    if (isMapped(t) && t.getEnclosingElement() instanceof PackageElement) {
                        String simple = mappedSimple(t);
                        edits.add(new Edit(start(tree), end(tree), shadowed(simple) ? mappedQualified(t) : simple));
                    } else if (!isMapped(t)) {
                        noteKeptReference(t, true);
                    }
                }
                return null;
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
                Element e = current();
                if (e instanceof TypeElement t && child(tree.getExpression()) instanceof PackageElement) {
                    if (isMapped(t)) {
                        edits.add(new Edit(start(tree), end(tree), mappedQualified(t)));
                    } else {
                        noteKeptReference(t, false);
                    }
                    return null;
                }
                return super.visitMemberSelect(tree, unused);
            }

            /**
             * Records a reference to a TeaVM class that has no JDK name. A simple-name reference
             * whose name already exists in the new package would silently resolve to that class,
             * so it refuses the file.
             */
            void noteKeptReference(TypeElement t, boolean simpleName) {
                String qualified = t.getQualifiedName().toString();
                if (!qualified.startsWith("org.teavm.")) {
                    return;
                }
                if (simpleName && t.getEnclosingElement() instanceof PackageElement
                        && elements.getTypeElement(newPackage + "." + t.getSimpleName()) != null) {
                    throw new Refused(t.getSimpleName() + " would resolve to " + newPackage + "." + t.getSimpleName());
                }
                notes.add(String.join("\t", "teavm-ref", outputPath, qualified));
            }
        }
    }
}
