//! Class path search, jars, resources, bundles and service providers.

use std::{fs, path::Path, process::Command};

use tempfile::TempDir;

use super::common::{
    Invocation, IrText, assert_class_dir_success_in, assert_fixture_parity_all_modes,
    compile_and_run_classpath, compile_classpath, compile_java_stages, fixtures_dir,
    java_classpath, locale_environment, locales_take_effect, run_tool, runtime_staticlib,
    stdlib_dir,
};
use crate::{oracle, test_program::TestProgram};

/// Two threads load class bundles at once while the bundles' constructors yield; each finds its
/// own chain, because the classes a `getBundle` call may create are kept per thread. It builds
/// through the command line, which is what finds bundle classes.
#[test]
fn bundles_loaded_by_two_threads_at_once_find_their_own_classes() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let source = fixtures_dir().join("BundleThreads.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    let jvm = java_classpath(work, "classes", "BundleThreads");
    let native = compile_and_run_classpath(work, "classes", Some("BundleThreads"));
    assert_eq!(native, jvm);
}

#[test]
fn resource_bundles_follow_scripts_and_the_default_locale() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let root = fixtures_dir().join("resourcebundle");
    let source = root.join("src/app/ScriptBundles.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    let classpath = format!("classes:{}", root.join("res").display());
    let exe = compile_classpath(work, &classpath, Some("app.ScriptBundles"));
    for settings in [
        "",
        "LANG=sr_RS.UTF-8@latin",
        "LANG=sr_RS.UTF-8",
        "LANG=de_DE.UTF-8",
        "LANG=zh_TW.UTF-8",
    ] {
        if !locales_take_effect(settings) {
            continue;
        }
        let env = locale_environment(settings);
        let jvm = oracle::java()
            .current_dir(work)
            .args(["-cp", &classpath, "app.ScriptBundles"])
            .envs(env.iter().map(|(n, v)| (n, v)))
            .output()
            .expect("failed to run java");
        let built = Command::new(&exe)
            .envs(env.iter().map(|(n, v)| (n, v)))
            .test_output("app.ScriptBundles");
        assert_eq!(
            String::from_utf8_lossy(&built.stdout),
            String::from_utf8_lossy(&jvm.stdout),
            "[{settings}]"
        );
    }
}

/// The class path is searched in order and the first definition wins, in directories and jars
/// alike; a multi-release jar's newest entry for release 25 or below replaces the base one; a
/// single jar's Main-Class is the default entry point. Each case runs on `java -cp` too.
#[test]
fn classpath_search_matches_java_cp() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let write = |path: &str, text: &str| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(path, text).unwrap();
    };
    write(
        "src-a/lib/Shadow.java",
        "package lib; public class Shadow { public static String say() { return \"Shadow from a\"; } }",
    );
    write(
        "src-b/lib/Shadow.java",
        "package lib; public class Shadow { public static String say() { return \"Shadow from b\"; } }",
    );
    write(
        "src-b/lib/Only.java",
        "package lib; public class Only { public static String say() { return \"Only in b\"; } }",
    );
    write(
        "src-main/app/Main.java",
        "package app; public class Main { public static void main(String[] args) { System.out.println(lib.Shadow.say()); System.out.println(lib.Only.say()); } }",
    );
    run_tool(work, "javac", &["-d", "a", "src-a/lib/Shadow.java"]);
    run_tool(
        work,
        "javac",
        &["-d", "b", "src-b/lib/Shadow.java", "src-b/lib/Only.java"],
    );
    run_tool(
        work,
        "javac",
        &["-cp", "b", "-d", "main", "src-main/app/Main.java"],
    );
    run_tool(
        work,
        "jar",
        &["--create", "--file", "b.jar", "-C", "b", "."],
    );

    for classpath in ["main:a:b.jar", "main:b.jar:a", "b.jar:main:a"] {
        let expected = java_classpath(work, classpath, "app.Main");
        assert_eq!(
            compile_and_run_classpath(work, classpath, Some("app.Main")),
            expected,
            "-cp {classpath}"
        );
    }

    write(
        "mr-base/mr/Release.java",
        "package mr; public class Release { public static void main(String[] args) { System.out.println(Release.class.getName() + \" base\"); } }",
    );
    write(
        "mr-17/mr/Release.java",
        "package mr; public class Release { public static void main(String[] args) { System.out.println(Release.class.getName() + \" for 17\"); } }",
    );
    run_tool(
        work,
        "javac",
        &[
            "--release",
            "11",
            "-d",
            "mr-base-classes",
            "mr-base/mr/Release.java",
        ],
    );
    run_tool(
        work,
        "javac",
        &[
            "--release",
            "17",
            "-d",
            "mr-17-classes",
            "mr-17/mr/Release.java",
        ],
    );
    run_tool(
        work,
        "jar",
        &[
            "--create",
            "--file",
            "mr.jar",
            "--main-class",
            "mr.Release",
            "-C",
            "mr-base-classes",
            ".",
            "--release",
            "17",
            "-C",
            "mr-17-classes",
            ".",
        ],
    );
    let expected = java_classpath(work, "mr.jar", "mr.Release");
    assert_eq!(expected, "mr.Release for 17\n");
    assert_eq!(compile_and_run_classpath(work, "mr.jar", None), expected);
}

/// A jar's collections stream through the `spliterator()` they declare or inherit, both ones the
/// program extends and ones it only uses.
#[test]
fn a_jars_spliterator_override_matches_openjdk() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let write = |path: &str, source: &str| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().expect("a parent")).expect("source folder");
        fs::write(path, source).expect("source file");
    };
    write(
        "src-lib/lib/Marked.java",
        "package lib; import java.util.*; public class Marked extends ArrayList<String> { \
         @Override public Spliterator<String> spliterator() { \
         return List.of(\"from the jar\").spliterator(); } }",
    );
    write(
        "src-main/app/Main.java",
        "package app; public class Main { static class Mine extends lib.Marked {} \
         public static void main(String[] args) { \
         System.out.println(new lib.Marked().stream().toList()); \
         System.out.println(new Mine().parallelStream().toList()); \
         System.out.println(new Mine().stream().count()); } }",
    );
    run_tool(work, "javac", &["-d", "lib", "src-lib/lib/Marked.java"]);
    run_tool(
        work,
        "jar",
        &["--create", "--file", "lib.jar", "-C", "lib", "."],
    );
    run_tool(
        work,
        "javac",
        &["-cp", "lib.jar", "-d", "main", "src-main/app/Main.java"],
    );
    let expected = java_classpath(work, "main:lib.jar", "app.Main");
    assert_eq!(
        compile_and_run_classpath(work, "main:lib.jar", Some("app.Main")),
        expected
    );
}

/// Resources come from class path directories and jars. One named by a reachable constant is
/// embedded; one whose name is built at run time is not, and the lookup returns null, which the
/// fixture prints as "not embedded" on brolgac and as "embedded" on the JVM. `--resources=all`
/// embeds it too, matching the JVM line for line.
#[test]
fn resources_match_java_cp() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let root = fixtures_dir().join("resources");
    let source = root.join("src/app/ResourceLookup.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    let jar_dir = root.join("jarres");
    run_tool(
        work,
        "jar",
        &[
            "--create",
            "--file",
            "res.jar",
            "-C",
            jar_dir.to_str().expect("UTF-8 path"),
            ".",
        ],
    );
    let classpath = format!("classes:{}:res.jar", root.join("res").display());
    let jvm = java_classpath(work, &classpath, "app.ResourceLookup");
    assert!(jvm.contains("built name embedded"), "{jvm}");

    let referenced = compile_and_run_classpath(work, &classpath, Some("app.ResourceLookup"));
    assert_eq!(
        referenced,
        jvm.replace("built name embedded", "built name not embedded")
    );

    let exe = work.join("all");
    let compiled = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args([
            "-cp",
            &classpath,
            "--main",
            "app.ResourceLookup",
            "--resources=all",
            "-o",
        ])
        .arg(&exe)
        .arg("--stdlib")
        .arg(stdlib_dir())
        .arg("--runtime")
        .arg(runtime_staticlib())
        .output()
        .expect("failed to run brolgac");
    assert!(
        compiled.status.success(),
        "{}",
        String::from_utf8_lossy(&compiled.stderr)
    );
    let all = Command::new(&exe)
        .env("JRT_GC_STRESS", "1")
        .test_output("app.ResourceLookup");
    assert_eq!(String::from_utf8_lossy(&all.stdout), jvm);

    // Unoptimized ahead of time, and the JIT, with the default selection.
    let expected = jvm.replace("built name embedded", "built name not embedded");
    for extra in [&["--opt-java=off", "-o", "unopt"][..], &["--run"][..]] {
        let mut command = Command::new(env!("CARGO_BIN_EXE_brolgac"));
        command
            .current_dir(work)
            .args(["-cp", &classpath, "--main", "app.ResourceLookup"])
            .args(extra)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib());
        let out = if extra[0] == "--run" {
            command.test_output("app.ResourceLookup")
        } else {
            command.output().expect("run compiler")
        };
        assert!(
            out.status.success(),
            "{extra:?}: {}",
            String::from_utf8_lossy(&out.stderr)
        );
        let stdout = if extra[0] == "--run" {
            out.stdout
        } else {
            Command::new(work.join("unopt"))
                .test_output("app.ResourceLookup")
                .stdout
        };
        assert_eq!(String::from_utf8_lossy(&stdout), expected, "{extra:?}");
    }
}

/// A null key goes to a bundle of the program's own, also to a parent, and the library's bundles
/// throw.
#[test]
fn a_null_key_reaches_a_bundle_of_the_programs_own() {
    assert_fixture_parity_all_modes("BundleNullKey", &[]);
}

/// A `Control` of the program's own is called as on the JVM: each call, its arguments and its
/// place among the others, through the cache, expiry, reloading and whatever a method throws.
#[test]
fn get_bundle_calls_a_control_as_the_jvm_does() {
    assert_fixture_parity_all_modes("BundleControlCalls", &[]);
}

/// Bundle classes are initialized parents first, and one that fails to load is the cause of the
/// `MissingResourceException`. Only the compiler's command line finds bundle classes.
#[test]
fn bundle_classes_load_parents_first_and_keep_their_failure() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let source = fixtures_dir().join("BundleClassCalls.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    assert_eq!(
        compile_and_run_classpath(work, "classes", Some("BundleClassCalls")),
        java_classpath(work, "classes", "BundleClassCalls")
    );
}

/// The default `newBundle` tries the legacy code of a language, for bundle classes and properties
/// files, and wraps what a bundle's constructor throws. The JVM's wrapper is an
/// `InvocationTargetException`, which `newBundle` does not declare; ours is the documented
/// `InstantiationException`.
#[test]
fn default_new_bundle_tries_legacy_codes_and_wraps_constructor_failures() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let source = fixtures_dir().join("BundleLegacyCalls.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    for name in [
        "file",
        "file_iw",
        "file_iw_IL",
        "file_in",
        "file_ji",
        "both",
        "both_he",
        "both_iw",
        "shape",
        "shape_iw",
        "shape_iw_x",
        "shape_iwx",
        "other_iw",
        "iw_shape",
        "shape_iw_he",
    ] {
        let path = work.join("classes").join(format!("{name}.properties"));
        fs::write(path, format!("{name}=\n")).expect("write a bundle");
    }
    let jvm = java_classpath(work, "classes", "BundleLegacyCalls").replace(
        "java.lang.reflect.InvocationTargetException",
        "java.lang.InstantiationException",
    );
    assert_eq!(
        compile_and_run_classpath(work, "classes", Some("BundleLegacyCalls")),
        jvm
    );
}

/// A program's own `newBundle` calls find every class it has and refuse what the JVM refuses,
/// with names built at run time, in each build. What a constructor throws is wrapped as in
/// `default_new_bundle_tries_legacy_codes_and_wraps_constructor_failures`.
#[test]
fn direct_new_bundle_calls_match_the_jvm() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let source = fixtures_dir().join("BundleDirect.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    for (name, text) in [
        ("direct", "k=root"),
        ("direct_fr", "fr=x"),
        ("direct_in", "in=x"),
        ("passed", "passed=x"),
        ("broken", "k=\\uZZ"),
    ] {
        let path = work.join("classes").join(format!("{name}.properties"));
        fs::write(path, format!("{text}\n")).expect("write a bundle");
    }
    let jvm = java_classpath(work, "classes", "BundleDirect").replace(
        "java.lang.reflect.InvocationTargetException",
        "java.lang.InstantiationException",
    );
    for extra in [
        &[][..],
        &["--trap-proofs"],
        &["--opt-java=off"],
        &["--no-strip"],
        &["--run"],
    ] {
        let exe = work.join("direct-bundles");
        let mut command = Command::new(env!("CARGO_BIN_EXE_brolgac"));
        command
            .current_dir(work)
            .args(["-cp", "classes", "--main", "BundleDirect"])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .args(extra);
        let compiles = extra != ["--run"];
        if compiles {
            command.arg("-o").arg(&exe);
        }
        let mut out = command.output().expect("run the compiler");
        let stderr = String::from_utf8_lossy(&out.stderr).into_owned();
        assert!(out.status.success(), "{extra:?}: {stderr}");
        // Passing a name on warns about nothing, and neither does the library's own call.
        for quiet in ["Passing.newBundle calls", "ResourceBundle$Search"] {
            assert!(!stderr.contains(quiet), "{stderr}");
        }
        assert!(!stderr.contains("never as bundle classes"), "{stderr}");
        if compiles {
            out = Command::new(&exe).test_output("BundleDirect");
            assert!(
                out.status.success(),
                "{extra:?}: {}",
                String::from_utf8_lossy(&out.stderr)
            );
        }
        assert_eq!(String::from_utf8_lossy(&out.stdout), jvm, "{extra:?}");
    }
}

/// `ResourceBundle` over class path bundles: properties files in a directory and a jar, and
/// bundle classes. A base name counts as constant when the call's argument is a string constant,
/// which includes a constant variable and a concatenation that javac folds. A blank `static
/// final` field is read at run time, so its properties bundle is found only among resources
/// embedded for another reason: not by default, and under `--resources=all`. Its class bundle is
/// found, because the program calls `newBundle` itself. The two history programs each run in a
/// fresh process, because the JVM's cache makes a lookup's result depend on the lookups before it.
#[test]
fn resource_bundles_match_java_cp() {
    const BLANK: &str = "blank: PropertyResourceBundle [] base=app.msg.Blank k=blank";
    const BLANK_CLASS: &str =
        "blank class: app.msg.BlankClass [] base=app.msg.BlankClass k=blank-class";
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let root = fixtures_dir().join("resourcebundle");
    let mut sources = Vec::new();
    for dir in ["src/app", "src/app/msg"] {
        for entry in fs::read_dir(root.join(dir)).expect("source dir") {
            let path = entry.expect("dir entry").path();
            if path.extension().is_some_and(|e| e == "java") {
                sources.push(path.to_str().expect("UTF-8 path").to_owned());
            }
        }
    }
    sources.sort();
    let mut javac_args = vec!["-d", "classes"];
    javac_args.extend(sources.iter().map(String::as_str));
    run_tool(work, "javac", &javac_args);
    let jar_dir = root.join("jarres");
    run_tool(
        work,
        "jar",
        &[
            "--create",
            "--file",
            "res.jar",
            "-C",
            jar_dir.to_str().expect("UTF-8 path"),
            ".",
        ],
    );
    let classpath = format!("classes:{}:res.jar", root.join("res").display());

    for main in ["app.HistoryFresh", "app.HistoryAfterNb"] {
        let jvm = java_classpath(work, &classpath, main);
        assert_eq!(
            compile_and_run_classpath(work, &classpath, Some(main)),
            jvm,
            "{main}"
        );
    }

    let jvm = java_classpath(work, &classpath, "app.Bundles");
    assert!(jvm.contains(BLANK) && jvm.contains(BLANK_CLASS), "{jvm}");
    let compile = |selection: &str, exe: &str| {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args([
                "-cp",
                &classpath,
                "--main",
                "app.Bundles",
                selection,
                "-o",
                exe,
            ])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac");
        let stderr = String::from_utf8_lossy(&out.stderr).into_owned();
        assert!(out.status.success(), "{stderr}");
        let run = Command::new(work.join(exe)).test_output("app.Bundles");
        assert!(
            run.status.success(),
            "{}",
            String::from_utf8_lossy(&run.stderr)
        );
        (stderr, String::from_utf8(run.stdout).expect("UTF-8 output"))
    };

    let (stderr, referenced) = compile("--resources=referenced", "referenced");
    assert_eq!(referenced, jvm.replace(BLANK, "blank: missing"));
    let warning =
        "app/Bundles.main calls ResourceBundle.getBundle with a base name built at run time";
    assert_eq!(stderr.matches(warning).count(), 1, "{stderr}");
    assert!(stderr.contains("--resources=all"), "{stderr}");
    for embedded in [
        "app/msg/B_fr.properties",
        "app/msg/Joined.properties",
        "lib/words_de_AT.properties",
    ] {
        assert!(
            stderr.contains(&format!("embedded resource {embedded} ")),
            "{stderr}"
        );
    }
    assert!(!stderr.contains("app/msg/Blank.properties"), "{stderr}");
    assert!(
        stderr.contains("looks up resource bundle \"app.msg.Nope\""),
        "{stderr}"
    );

    let (_, all) = compile("--resources=all", "all");
    assert_eq!(all, jvm);
}

/// Without a `newBundle` call, a base name built at run time finds no bundle class, where the JVM
/// finds it.
#[test]
fn a_built_base_name_finds_no_bundle_class() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let source = fixtures_dir().join("BundleBuiltName.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    assert_eq!(
        java_classpath(work, "classes", "BundleBuiltName"),
        "found\n"
    );
    assert_eq!(
        compile_and_run_classpath(work, "classes", Some("BundleBuiltName")),
        "missing\n"
    );
}

/// The binary grows with the resources the program names, not with the class path. A jar holding
/// 2 MiB of resources nothing names leaves every section the same size, except the build
/// settings, which list the class path, and `--resources=all` carries all of it. The file's own
/// size is not compared, because the settings' few bytes can move a later section to the next
/// page.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: section sizes are read from an ELF executable"
)]
fn unreferenced_resources_do_not_grow_the_binary() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let root = fixtures_dir().join("resources");
    let source = root.join("src/app/ResourceLookup.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );

    // Incompressible bytes, so the jar and an embedded copy are both about 2 MiB.
    let unused = work.join("unused/lib");
    fs::create_dir_all(&unused).expect("resource dir");
    let mut state = 0x2545_f491_4f6c_dd1du64;
    let noise: Vec<u8> = (0..2 << 20)
        .map(|_| {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            state as u8
        })
        .collect();
    fs::write(unused.join("unused.bin"), &noise).expect("write resource");
    run_tool(
        work,
        "jar",
        &["--create", "--file", "unused.jar", "-C", "unused", "."],
    );

    let res = root.join("res");
    // The file's size, and the total size of its sections other than the build settings.
    let size_of = |name: &str, classpath: &str, extra: &[&str]| -> (u64, u64) {
        let exe = work.join(name);
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(["-cp", classpath, "--main", "app.ResourceLookup", "-o"])
            .arg(&exe)
            .args(extra)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac");
        assert!(
            out.status.success(),
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        use object::{Object, ObjectSection};
        let bytes = fs::read(&exe).expect("read the binary");
        let file = object::File::parse(&*bytes).expect("the binary is an object file");
        let sections = file
            .sections()
            .filter(|s| s.name() != Ok(".brolga.settings"))
            .map(|s| s.size())
            .sum();
        (fs::metadata(&exe).expect("binary").len(), sections)
    };
    let without = size_of("without", &format!("classes:{}", res.display()), &[]);
    let with = size_of(
        "with",
        &format!("classes:{}:unused.jar", res.display()),
        &[],
    );
    assert_eq!(
        with.1, without.1,
        "an unreferenced resource changed the binary's sections"
    );
    let all = size_of(
        "all",
        &format!("classes:{}:unused.jar", res.display()),
        &["--resources=all"],
    );
    assert!(
        all.0 >= without.0 + (2 << 20),
        "--resources=all: {} bytes, without the jar {}",
        all.0,
        without.0
    );
}

/// Only a constant passed straight to a resource lookup embeds a file. A constant that merely
/// equals a file name, such as a path the program opens on disk at run time, embeds nothing, and
/// hidden files stay out under `--resources=all` unless a lookup names them. Every embedded
/// resource is listed on stderr, and `--check` lists the same.
#[test]
fn only_lookup_arguments_embed_resources() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(
        work.join("App.java"),
        r#"
public class App {
    public static void main(String[] args) throws Exception {
        String disk = ".env";
        System.out.println(disk + " " + "notes.txt".length());
        System.out.println(App.class.getResourceAsStream("/data.txt") != null);
        String built = args.length > 5 ? "x" : "dyn";
        System.out.println(App.class.getResourceAsStream(built) != null);
    }
}
"#,
    )
    .expect("write source");
    run_tool(work, "javac", &["-d", "classes", "App.java"]);
    let res = work.join("res");
    fs::create_dir_all(res.join(".git")).expect("res dir");
    fs::write(res.join(".env"), "SECRET_KEY_DO_NOT_SHIP").expect("env file");
    fs::write(res.join(".git/config"), "GIT_CONFIG_DO_NOT_SHIP").expect("git file");
    fs::write(res.join("notes.txt"), "NOTES_DO_NOT_SHIP").expect("notes file");
    fs::write(res.join("data.txt"), "data").expect("data file");
    fs::write(res.join("other.txt"), "OTHER_ONLY_UNDER_ALL").expect("other file");

    let compile = |selection: &str, output: &str| {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args([
                "-cp",
                "classes:res",
                "--main",
                "App",
                selection,
                "-o",
                output,
            ])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac");
        let stderr = String::from_utf8_lossy(&out.stderr).into_owned();
        assert!(out.status.success(), "{stderr}");
        (stderr, fs::read(work.join(output)).expect("binary"))
    };
    let contains = |haystack: &[u8], needle: &str| {
        haystack
            .windows(needle.len())
            .any(|w| w == needle.as_bytes())
    };

    let (stderr, binary) = compile("--resources=referenced", "referenced");
    let embedded: Vec<_> = stderr
        .lines()
        .filter(|l| l.contains("embedded resource"))
        .collect();
    assert_eq!(embedded.len(), 1, "{stderr}");
    assert!(embedded[0].contains("data.txt (4 bytes) from "), "{stderr}");
    assert!(
        stderr.contains("App.main looks up a resource by a name built at run time"),
        "{stderr}"
    );
    assert!(stderr.contains("--resources=all"), "{stderr}");
    for secret in [
        "SECRET_KEY_DO_NOT_SHIP",
        "NOTES_DO_NOT_SHIP",
        "OTHER_ONLY_UNDER_ALL",
    ] {
        assert!(!contains(&binary, secret), "{secret} was embedded");
    }

    let check = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args(["-cp", "classes:res", "--main", "App", "--check"])
        .arg("--stdlib")
        .arg(stdlib_dir())
        .output()
        .expect("failed to run brolgac --check");
    let report = String::from_utf8_lossy(&check.stdout);
    assert!(report.contains("Class path resources:"), "{report}");
    assert!(
        report.contains(embedded[0].trim_start_matches("brolgac: ")),
        "{report}"
    );
    assert!(report.contains("App.main looks up a resource"), "{report}");

    let (stderr, binary) = compile("--resources=all", "all");
    assert!(contains(&binary, "OTHER_ONLY_UNDER_ALL"), "{stderr}");
    assert!(contains(&binary, "NOTES_DO_NOT_SHIP"), "{stderr}");
    assert!(!contains(&binary, "SECRET_KEY_DO_NOT_SHIP"), "{stderr}");
    assert!(!contains(&binary, "GIT_CONFIG_DO_NOT_SHIP"), "{stderr}");
    assert_eq!(stderr.matches("embedded resource").count(), 3, "{stderr}");
}

/// A jar whose `X.class` is not a class file fails the compile with a message naming the entry,
/// never with a panic, whether the bytes are noise or a truncated header.
#[test]
fn a_garbage_class_in_a_jar_is_a_structured_problem() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    for (name, bytes) in [
        ("X.class", &b"not a class file at all"[..]),
        (
            "X.class",
            &[0xca, 0xfe, 0xba, 0xbe, 0, 0, 0, 0x41, 0, 5][..],
        ),
    ] {
        fs::write(work.join(name), bytes).expect("write class");
        let _ = fs::remove_file(work.join("g.jar"));
        run_tool(work, "jar", &["--create", "--file", "g.jar", name]);
        for extra in [&["-o", "out"][..], &["--run"][..], &["--check"][..]] {
            let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
                .current_dir(work)
                .args(["-cp", "g.jar", "--main", "X"])
                .args(extra)
                .arg("--stdlib")
                .arg(stdlib_dir())
                .output()
                .expect("run compiler");
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert_eq!(out.status.code(), Some(1), "{extra:?}: {stderr}");
            assert!(!stderr.contains("panicked"), "{extra:?}: {stderr}");
            assert!(
                stderr.contains("g.jar!X.class is not a readable class file"),
                "{extra:?}: {stderr}"
            );
        }
    }
}

/// Writes `major` into the version of the class file at `path`.
fn set_major_version(path: &Path, major: u16) {
    let mut bytes = fs::read(path).expect("class bytes");
    bytes[6..8].copy_from_slice(&major.to_be_bytes());
    fs::write(path, bytes).expect("write class");
}

/// A class file of a later release is refused as the JVM refuses it, in a finding that names the
/// class, when the program needs it. That holds for a version the parser reads (70) and one it
/// does not (99). Class files given as arguments are all needed.
#[test]
fn a_class_file_newer_than_java_25_is_refused() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(
        work.join("Main.java"),
        "public class Main { public static void main(String[] a) { System.out.println(\"ran\"); } }",
    )
    .expect("write source");
    fs::write(work.join("Unused.java"), "public class Unused {}").expect("write source");
    run_tool(
        work,
        "javac",
        &["-d", "classes", "Main.java", "Unused.java"],
    );
    set_major_version(&work.join("classes/Main.class"), 70);
    set_major_version(&work.join("classes/Unused.class"), 99);
    run_tool(
        work,
        "jar",
        &["--create", "--file", "g.jar", "-C", "classes", "."],
    );

    let jvm = oracle::java()
        .current_dir(work)
        .args(["-cp", "g.jar", "Main"])
        .output()
        .expect("failed to run java");
    let jvm_stderr = String::from_utf8_lossy(&jvm.stderr);
    assert!(!jvm.status.success(), "{jvm_stderr}");
    let jvm_words = "Main has been compiled by a more recent version of the Java Runtime \
                     (class file version 70.0), this version of ";
    assert!(jvm_stderr.contains(jvm_words), "{jvm_stderr}");

    let unused = "Unused has been compiled by a more recent version of the Java Runtime \
                  (class file version 99.0)";
    let advice = "only recognizes class file versions up to 69.0; the newest release supported \
                  is Java 25, so compile it with `javac --release 25`";
    for inputs in [
        &["-cp", "g.jar"][..],
        &["-cp", "classes"][..],
        &["classes"][..],
        &["classes/Main.class", "classes/Unused.class"][..],
    ] {
        for mode in [&["-o", "out"][..], &["--run"][..], &["--check"][..]] {
            let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
                .current_dir(work)
                .arg("--no-project")
                .args(inputs)
                .args(["--main", "Main"])
                .args(mode)
                .arg("--stdlib")
                .arg(stdlib_dir())
                .output()
                .expect("run compiler");
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert_eq!(out.status.code(), Some(1), "{inputs:?} {mode:?}: {stderr}");
            for expected in [jvm_words, advice] {
                assert!(stderr.contains(expected), "{inputs:?} {mode:?}: {stderr}");
            }
            // A class file named by itself is part of the program; one of a folder or jar counts
            // only when the program needs it.
            assert_eq!(
                stderr.contains(unused),
                inputs.len() == 2 && inputs[0] != "-cp",
                "{inputs:?} {mode:?}: {stderr}"
            );
            assert!(
                !stderr.contains("panicked"),
                "{inputs:?} {mode:?}: {stderr}"
            );
        }
    }
    assert!(
        !work.join("out").exists(),
        "a refused build writes no binary"
    );
}

/// Newer class files that JVM 25 never loads do not stop a build: a multi-release jar's entry
/// for release 26, and a `module-info.class` on the class path.
#[test]
fn newer_class_files_the_jvm_never_loads_are_ignored() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    for copy in ["base", "25", "26"] {
        let source = work.join(format!("src-{copy}/mr/Release.java"));
        fs::create_dir_all(source.parent().expect("source folder")).expect("source folder");
        fs::write(
            &source,
            format!(
                "package mr; public class Release {{ public static void main(String[] a) {{ \
                 System.out.println(\"{copy}\"); }} }}"
            ),
        )
        .expect("write source");
    }
    run_tool(work, "javac", &["-d", "base", "src-base/mr/Release.java"]);
    for release in ["25", "26"] {
        let source = format!("src-{release}/mr/Release.java");
        let classes = format!("v{release}/META-INF/versions/{release}");
        run_tool(work, "javac", &["-d", &classes, &source]);
    }
    set_major_version(&work.join("v26/META-INF/versions/26/mr/Release.class"), 70);
    fs::write(work.join("module-info.java"), "module unread {}").expect("write source");
    run_tool(work, "javac", &["-d", "module", "module-info.java"]);
    set_major_version(&work.join("module/module-info.class"), 99);
    fs::write(work.join("manifest"), "Multi-Release: true\n").expect("write manifest");
    run_tool(
        work,
        "jar",
        &[
            "--create",
            "--file",
            "mr.jar",
            "--manifest",
            "manifest",
            "-C",
            "base",
            ".",
            "-C",
            "v25",
            ".",
            "-C",
            "v26",
            ".",
        ],
    );

    let expected = java_classpath(work, "module:mr.jar", "mr.Release");
    assert_eq!(expected, "25\n");
    assert_eq!(
        compile_and_run_classpath(work, "module:mr.jar", Some("mr.Release")),
        expected
    );
}

/// A `module-info.class` defines no class, so one the compiler cannot read stops no build,
/// whether it is found in a folder or named as a file.
#[test]
fn a_module_descriptor_is_ignored_in_every_input_form() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(work.join("module-info.java"), "module unread {}").expect("write source");
    fs::write(
        work.join("Hello.java"),
        "public class Hello { public static void main(String[] a) { \
         System.out.println(\"base\"); } }",
    )
    .expect("write source");
    run_tool(
        work,
        "javac",
        &["-d", "mod", "module-info.java", "Hello.java"],
    );
    set_major_version(&work.join("mod/module-info.class"), 99);

    let expected = java_classpath(work, "mod", "Hello");
    let inputs: [&[&str]; 3] = [
        &["-cp", "mod"],
        &["mod"],
        &["mod/module-info.class", "mod/Hello.class"],
    ];
    for (at, input) in inputs.into_iter().enumerate() {
        let exe = work.join(format!("hello-{at}"));
        let built = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(input)
            .args(["--main", "Hello", "-o"])
            .arg(&exe)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac");
        assert!(
            built.status.success(),
            "{input:?}: {}",
            String::from_utf8_lossy(&built.stderr)
        );
        let run = Command::new(&exe).test_output("Hello");
        assert_eq!(String::from_utf8_lossy(&run.stdout), expected, "{input:?}");
    }
}

/// A class file of an older release builds and runs as it does on the JVM.
#[test]
fn a_java_8_class_file_builds() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(
        work.join("Old.java"),
        "public class Old { public static void main(String[] a) { \
         Runnable r = () -> System.out.println(\"ran \" + a.length); r.run(); } }",
    )
    .expect("write source");
    run_tool(
        work,
        "javac",
        &["--release", "8", "-d", "classes", "Old.java"],
    );
    let bytes = fs::read(work.join("classes/Old.class")).expect("class bytes");
    assert_eq!(bytes[6..8], 52u16.to_be_bytes());
    assert_eq!(
        compile_and_run_classpath(work, "classes", Some("Old")),
        java_classpath(work, "classes", "Old")
    );
}

/// A `ConstantValue` whose constant kind does not fit the field's type, such as a `String` on an
/// `int` field, is refused with an error naming the field. Accepting it would store a pointer
/// into a four-byte global. So is a field with a second `ConstantValue` behind a valid one.
#[test]
fn a_constant_value_of_the_wrong_kind_is_refused() {
    use ristretto_classfile::{ClassFile, attributes::Attribute};
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(
        work.join("K.java"),
        "public class K { static final int I = 5; static final long J = 6L; \
         static final String S = \"s\"; \
         public static void main(String[] a) { System.out.println(\"ran\"); } }",
    )
    .expect("write source");
    run_tool(work, "javac", &["-d", "classes", "K.java"]);
    let original = fs::read(work.join("classes/K.class")).expect("class bytes");
    // Each case points one field's ConstantValue at a constant of another kind, or with
    // "duplicate" adds a String ConstantValue after the field's valid one.
    for (field, replacement) in [
        ("I", "string"),
        ("J", "int"),
        ("S", "int"),
        ("I", "long"),
        ("I", "duplicate"),
    ] {
        let mut class = ClassFile::from_bytes(&original).expect("parse");
        let index = match replacement {
            "string" | "duplicate" => class.constant_pool.add_string("not an int").expect("add"),
            "int" => class.constant_pool.add_integer(7).expect("add"),
            _ => class.constant_pool.add_long(8).expect("add"),
        };
        let name_of =
            |class: &ClassFile, i: u16| class.constant_pool.try_get_utf8(i).map(|s| s.to_string());
        let position = (0..class.fields.len())
            .find(|&f| name_of(&class, class.fields[f].name_index).ok().as_deref() == Some(field))
            .expect("field");
        let attributes = &mut class.fields[position].attributes;
        if replacement == "duplicate" {
            let mut second = attributes
                .iter()
                .find(|a| matches!(a, Attribute::ConstantValue { .. }))
                .expect("a ConstantValue")
                .clone();
            if let Attribute::ConstantValue {
                constant_value_index,
                ..
            } = &mut second
            {
                *constant_value_index = index;
            }
            attributes.push(second);
        } else {
            for attribute in attributes.iter_mut() {
                if let Attribute::ConstantValue {
                    constant_value_index,
                    ..
                } = attribute
                {
                    *constant_value_index = index;
                }
            }
        }
        let mut bytes = Vec::new();
        class.to_bytes(&mut bytes).expect("serialize");
        fs::write(work.join("classes/K.class"), bytes).expect("write class");
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(["-cp", "classes", "--main", "K", "-o", "k"])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("run brolgac");
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(
            out.status.code(),
            Some(1),
            "{field} with {replacement}: {stderr}"
        );
        assert!(!stderr.contains("panicked"), "{stderr}");
        assert!(
            stderr.contains(&format!("K.{field}")),
            "{field} with {replacement}: {stderr}"
        );
        if replacement == "duplicate" {
            assert!(stderr.contains("more than one ConstantValue"), "{stderr}");
        }
    }
}

/// A directory entry whose name does not survive decoding, such as one holding the byte `0xFF`
/// under UTF-8, fails `Files.list` and `newDirectoryStream` with an `IOException` naming the
/// directory. Returning the decoded name could address another file: here `byte-\u{FFFD}`.
/// The JVM keeps raw name bytes and lists both; `File.list` decodes lossily on both.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "Linux only: APFS refuses a file name that is not UTF-8"
)]
fn a_name_that_does_not_round_trip_fails_the_listing() {
    use std::os::unix::ffi::OsStrExt;
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(
        work.join("Lister.java"),
        r#"
import java.nio.file.*;
public class Lister {
    public static void main(String[] args) throws Exception {
        try { System.out.println(Files.list(Path.of("raw")).count()); }
        catch (java.io.IOException e) { System.out.println(e.getClass().getName() + ": " + e.getMessage()); }
        try (DirectoryStream<Path> s = Files.newDirectoryStream(Path.of("raw"))) {
            for (Path ignored : s) { }
            System.out.println("opened");
        }
        catch (DirectoryIteratorException e) {
            java.io.IOException cause = e.getCause();
            System.out.println(cause.getClass().getName() + ": " + cause.getMessage());
        }
        System.out.println(new java.io.File("raw").list().length);
    }
}
"#,
    )
    .expect("write source");
    run_tool(work, "javac", &["-d", "classes", "Lister.java"]);
    fs::create_dir(work.join("raw")).expect("raw dir");
    fs::write(
        work.join("raw")
            .join(std::ffi::OsStr::from_bytes(b"byte-\xff")),
        "raw",
    )
    .expect("raw name");
    fs::write(work.join("raw/byte-\u{FFFD}"), "replacement").expect("replacement name");
    let expected = "java.io.IOException: raw: an entry name cannot be represented as a path in the \
                    file system's charset\n"
        .repeat(2) + "2\n";
    let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .env("LC_ALL", "C.UTF-8")
        .args(["-cp", "classes", "--main", "Lister", "--run", "--stdlib"])
        .arg(stdlib_dir())
        .test_output("Lister");
    assert_eq!(
        String::from_utf8_lossy(&out.stdout),
        expected,
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
}

/// A resource is embedded for a call that resolves to the standard library's lookup, with a
/// receiver the compiler can name: a class literal (an array literal resolves through its
/// element class), or `super` in a `ClassLoader` subclass. A program method that only shares
/// the name embeds nothing, and neither does a bootstrap-class or primitive receiver, as on the
/// JVM. A dynamic receiver with a relative name, a call through an interface, and a name with a
/// `.` segment get a warning; those three lines are where the compiled program differs from
/// `java -cp`. Under `--resources=all` a file reached through a link into a hidden folder is
/// still not embedded, and the warnings embedding everything cannot repair remain.
#[test]
fn resource_lookups_resolve_by_target_and_receiver() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::create_dir_all(work.join("src/p")).expect("src dir");
    fs::write(
        work.join("src/p/App.java"),
        r#"
package p;
import java.io.InputStream;
public class App {
    static String read(InputStream in) throws Exception {
        if (in == null) return "null";
        try (in) { return new String(in.readAllBytes()).trim(); }
    }
    static InputStream view(LoaderView loader) {
        return loader.getResourceAsStream("iface.txt");
    }
    public static void main(String[] a) throws Exception {
        System.out.println("rel " + read(App.class.getResourceAsStream("rel.txt")));
        System.out.println("array " + read(App[][].class.getResourceAsStream("arr.txt")));
        System.out.println("string array " + read(String[].class.getResourceAsStream("/top.txt")));
        System.out.println("int array " + read(int[].class.getResourceAsStream("/top.txt")));
        System.out.println("object " + read(Object.class.getResourceAsStream("/top.txt")));
        System.out.println("primitive " + read(int.class.getResourceAsStream("/prim.txt")));
        System.out.println("iface " + read(view(new Inherited())));
        System.out.println("getClass " + read(new App().getClass().getResourceAsStream("dyn.txt")));
        System.out.println("fake " + read(new Fake().getResourceAsStream("fake.txt")));
        System.out.println("special " + read(new Sub().special()));
        System.out.println("dot " + read(ClassLoader.getSystemResourceAsStream("./dot.txt")));
    }
}
interface LoaderView {
    InputStream getResourceAsStream(String name);
}
class Inherited extends ClassLoader implements LoaderView {}
class Fake {
    public InputStream getResourceAsStream(String name) {
        return new java.io.ByteArrayInputStream("fake".getBytes());
    }
}
class Sub extends ClassLoader {
    InputStream special() { return super.getResourceAsStream("special.txt"); }
}
"#,
    )
    .expect("write source");
    run_tool(work, "javac", &["-d", "classes", "src/p/App.java"]);
    let res = work.join("res");
    fs::create_dir_all(res.join("p")).expect("res dir");
    fs::create_dir_all(res.join(".hidden")).expect("hidden dir");
    for (name, text) in [
        ("p/rel.txt", "rel"),
        ("p/arr.txt", "arr"),
        ("top.txt", "TOP_NOT_EMBEDDED"),
        ("p/dyn.txt", "dyn"),
        ("fake.txt", "FAKE_NOT_EMBEDDED"),
        ("p/fake.txt", "FAKE_NOT_EMBEDDED"),
        ("special.txt", "special"),
        ("dot.txt", "dot"),
        ("prim.txt", "PRIM_NOT_EMBEDDED"),
        ("iface.txt", "iface"),
        (".hidden/target.txt", "HIDDEN_LINK_TARGET"),
    ] {
        fs::write(res.join(name), text).expect("resource");
    }
    std::os::unix::fs::symlink(".hidden/target.txt", res.join("link.txt")).expect("link");

    let jvm = oracle::java()
        .current_dir(work)
        .args(["-cp", "classes:res", "p.App"])
        .output()
        .expect("run java");
    let jvm = String::from_utf8_lossy(&jvm.stdout).into_owned();
    let differences = [
        ("getClass dyn", "getClass null"),
        ("iface iface", "iface null"),
        ("dot dot", "dot null"),
    ];
    let mut expected = jvm.clone();
    for (on_jvm, compiled) in differences {
        assert!(jvm.contains(on_jvm), "{jvm}");
        expected = expected.replace(on_jvm, compiled);
    }

    let compile = |selection: &str, output: &str| {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args([
                "-cp",
                "classes:res",
                "--main",
                "p.App",
                selection,
                "-o",
                output,
            ])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac");
        let stderr = String::from_utf8_lossy(&out.stderr).into_owned();
        assert!(out.status.success(), "{stderr}");
        stderr
    };
    let stderr = compile("--resources=referenced", "referenced");
    let mut embedded: Vec<_> = stderr
        .lines()
        .filter_map(|l| l.strip_prefix("brolgac: embedded resource "))
        .map(|l| l.split(' ').next().expect("name"))
        .collect();
    embedded.sort();
    assert_eq!(
        embedded,
        ["p/arr.txt", "p/rel.txt", "special.txt"],
        "{stderr}"
    );
    assert!(
        stderr.contains("\"dyn.txt\" on a Class that is not a class literal"),
        "{stderr}"
    );
    assert!(
        stderr.contains("\"./dot.txt\", which has a `.`, `..` or empty segment"),
        "{stderr}"
    );
    assert!(
        stderr.contains("App.view looks up a resource through the interface p/LoaderView"),
        "{stderr}"
    );
    assert!(
        !stderr.contains("fake.txt") && !stderr.contains("top.txt") && !stderr.contains("prim.txt"),
        "{stderr}"
    );
    let run = Command::new(work.join("referenced"))
        .current_dir(work)
        .test_output("p.App");
    assert_eq!(String::from_utf8_lossy(&run.stdout), expected);

    let stderr = compile("--resources=all", "all");
    assert!(
        !stderr.contains("link.txt") && !stderr.contains("target.txt"),
        "{stderr}"
    );
    // A hidden file was skipped, so the dynamic lookups may still miss.
    for kept in [
        "which has a `.`, `..` or empty segment",
        "through the interface p/LoaderView",
        "on a Class that is not a class literal",
    ] {
        assert!(stderr.contains(kept), "{stderr}");
    }
    let binary = fs::read(work.join("all")).expect("binary");
    assert!(
        !binary.windows(18).any(|w| w == b"HIDDEN_LINK_TARGET"),
        "a link into a hidden folder was embedded"
    );
}

/// Builds the service fixture in `work`: `main` holds the program and the services, `a.jar` and
/// `b.jar` providers with their service files, `dir` a provider and a service file. Returns the
/// class path, ending with `bad`, a folder whose service file the JVM rejects.
fn build_service_fixture(work: &Path) -> String {
    let root = fixtures_dir().join("services");
    let sources = |dirs: &[&str]| -> Vec<String> {
        let mut files = Vec::new();
        for dir in dirs {
            for entry in fs::read_dir(root.join("src").join(dir)).expect("source dir") {
                files.push(entry.expect("entry").path().display().to_string());
            }
        }
        files.sort();
        files
    };
    let javac = |out: &str, dirs: &[&str]| {
        let files = sources(dirs);
        let mut args = vec!["-cp", "main", "-d", out];
        args.extend(files.iter().map(String::as_str));
        run_tool(work, "javac", &args);
    };
    javac("main", &["svc", "u", "app"]);
    javac("acls", &["a"]);
    javac("bcls", &["b"]);
    javac("dir", &["d"]);
    fs::create_dir_all(work.join("dir/META-INF/services")).expect("services dir");
    fs::copy(
        root.join("dir/META-INF/services/svc.Greeter"),
        work.join("dir/META-INF/services/svc.Greeter"),
    )
    .expect("copy service file");
    for (jar, classes, files) in [("a.jar", "acls", "jara"), ("b.jar", "bcls", "jarb")] {
        let files = root.join(files).display().to_string();
        run_tool(
            work,
            "jar",
            &[
                "--create", "--file", jar, "-C", classes, ".", "-C", &files, ".",
            ],
        );
    }
    format!("main:a.jar:b.jar:dir:{}", root.join("bad").display())
}

/// `ServiceLoader` over providers in two jars and a directory gives what `java -cp` gives:
/// class path order, duplicates ignored, every rejected entry failing where the JVM fails it, a
/// malformed file rejected whole, lazy instantiation, iteration twice and after `reload`, and
/// streams with their own cache. The malformed file is reported at compile time, and a provider
/// of a service the program never loads is not compiled.
#[test]
fn service_loader_matches_java_cp() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let classpath = build_service_fixture(work);
    let jvm = java_classpath(work, &classpath, "app.Services");
    assert!(jvm.contains("exhausted after"), "{jvm}");
    assert_eq!(
        compile_and_run_classpath(work, &classpath, Some("app.Services")),
        jvm
    );

    for extra in [&["--opt-java=off", "-o", "unopt"][..], &["--run"][..]] {
        let mut command = Command::new(env!("CARGO_BIN_EXE_brolgac"));
        command
            .current_dir(work)
            .args(["-cp", &classpath, "--main", "app.Services"])
            .args(extra)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib());
        let out = if extra[0] == "--run" {
            command.test_output("app.Services")
        } else {
            command.output().expect("run compiler")
        };
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert!(out.status.success(), "{extra:?}: {stderr}");
        assert!(
            stderr
                .contains("bad/META-INF/services/svc.Greeter:3: illegal configuration-file syntax"),
            "{stderr}"
        );
        let stdout = if extra[0] == "--run" {
            out.stdout
        } else {
            Command::new(work.join("unopt"))
                .env("JRT_GC_STRESS", "1")
                .test_output("app.Services")
                .stdout
        };
        assert_eq!(String::from_utf8_lossy(&stdout), jvm, "{extra:?}");
    }

    let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args([
            "-cp",
            &classpath,
            "--main",
            "app.Services",
            "--dump-ir",
            "-o",
            "ir",
        ])
        .arg("--stdlib")
        .arg(stdlib_dir())
        .arg("--runtime")
        .arg(runtime_staticlib())
        .output()
        .expect("failed to run brolgac");
    assert!(
        out.status.success(),
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
    let ir = String::from_utf8_lossy(&out.stdout);
    let init = |class| brolga_frontend::mangle_method_symbol(class, "<init>", "()V");
    assert!(ir.contains(&init("d/D1")), "a loaded provider is missing");
    assert!(
        !ir.contains(&init("u/UnusedImpl")),
        "a provider of an unloaded service was compiled"
    );
    assert!(
        !ir.contains(&init("d/D2")),
        "a provider from a rejected file was compiled"
    );
}

/// A `provides` in a module descriptor loads nothing on the class path, on the JVM or here. For
/// a service the program can load, each provider no service file lists is a warning from a build
/// and a finding in `--check`, with the remedy that applies to it. A listed provider, a service
/// nothing loads, and a module that provides nothing give none.
#[test]
fn module_provides_on_the_class_path_match_java_cp_and_warn() {
    // Explanation example: a module that provides `app.Greeter` with `app.First` produces this warning on the class path when it has no matching service file.
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let write = |path: &str, text: &str| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(path, text).unwrap();
    };
    write(
        "src/app/Greeter.java",
        "package app; public interface Greeter {}",
    );
    for provider in ["First", "Second"] {
        write(
            &format!("src/app/{provider}.java"),
            &format!(
                "package app; public class {provider} implements Greeter {{ \
                 public String toString() {{ return \"{provider}\"; }} }}"
            ),
        );
    }
    write(
        "src/app/Main.java",
        include_str!("../../../../tests/support/modulepath/Main.java"),
    );
    write(
        "src/app/Factory.java",
        "package app; public class Factory { private Factory() {} \
         public static Greeter provider() { return new First(); } }",
    );
    write(
        "src/app/Unused.java",
        "package app; public interface Unused {}",
    );
    write(
        "src/app/Idle.java",
        "package app; public class Idle implements Unused {}",
    );
    write(
        "src/app/Finder.java",
        "package app; public class Finder extends System.LoggerFinder { \
         public System.Logger getLogger(String name, Module module) { return null; } }",
    );
    let compile = |out: &str, descriptor: &str| {
        write(&format!("{out}.module/module-info.java"), descriptor);
        let info = format!("{out}.module/module-info.java");
        run_tool(
            work,
            "javac",
            &[
                "-proc:none",
                "-d",
                out,
                &info,
                "src/app/Greeter.java",
                "src/app/First.java",
                "src/app/Second.java",
                "src/app/Main.java",
                "src/app/Factory.java",
                "src/app/Unused.java",
                "src/app/Idle.java",
                "src/app/Finder.java",
            ],
        );
        let jar = format!("{out}.jar");
        run_tool(work, "jar", &["--create", "--file", &jar, "-C", out, "."]);
    };
    compile(
        "providing",
        "module app { uses app.Greeter; provides app.Greeter with app.First, app.Second; }",
    );
    compile("silent", "module app { exports app; uses app.Greeter; }");
    compile(
        "factory",
        "module app { uses app.Greeter; provides app.Greeter with app.Factory; }",
    );
    compile(
        "unloaded",
        "module app { provides app.Unused with app.Idle; }",
    );
    compile(
        "finder",
        "module app { provides java.lang.System.LoggerFinder with app.Finder; }",
    );

    // On the module path the descriptor does name both providers.
    let modular = oracle::java()
        .current_dir(work)
        .args(["-p", "providing.jar", "-m", "app/app.Main"])
        .output()
        .expect("failed to run java");
    assert_eq!(
        String::from_utf8_lossy(&modular.stdout),
        "First\nSecond\ndone\n"
    );

    let services = "META-INF/services/app.Greeter";
    write(&format!("one/{services}"), "app.First\n");
    write(
        &format!("both/{services}"),
        "app.Second # listed\napp.First\n",
    );
    // The service, the remedy, and the rest of the warning, for each provider that gets one.
    let expect = |provider: &str| match provider {
        "app.Factory" => (
            "app.Greeter",
            "UnusableOnClassPath",
            " and cannot use this provider at all, because ServiceLoader there needs a public \
             class that implements app.Greeter and has a public no-argument constructor"
                .to_owned(),
        ),
        "app.Finder" => (
            "java.lang.System$LoggerFinder",
            "UnsupportedService",
            ", so the provider is not used; java.lang.System$LoggerFinder providers are not \
             supported"
                .to_owned(),
        ),
        _ => (
            "app.Greeter",
            "ServiceFile",
            format!(
                ", so ServiceLoader will not find it; list {provider} in \
                 META-INF/services/app.Greeter"
            ),
        ),
    };
    let cases: [(&str, &str, &[&str]); 8] = [
        (
            "providing.jar",
            "providing.jar",
            &["app.First", "app.Second"],
        ),
        ("providing", "providing", &["app.First", "app.Second"]),
        ("providing.jar:one", "providing.jar", &["app.Second"]),
        ("providing.jar:both", "providing.jar", &[]),
        ("silent.jar", "silent.jar", &[]),
        ("factory.jar", "factory.jar", &["app.Factory"]),
        ("unloaded.jar", "unloaded.jar", &[]),
        ("finder.jar", "finder.jar", &["app.Finder"]),
    ];
    for (index, (classpath, source, unlisted)) in cases.into_iter().enumerate() {
        let brolgac = |args: &[&str]| {
            let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
                .current_dir(work)
                .args(["--no-project", "-cp", classpath, "--main", "app.Main"])
                .args(args)
                .arg("--stdlib")
                .arg(stdlib_dir())
                .output()
                .expect("failed to run brolgac");
            assert!(
                out.status.success(),
                "{classpath}: {}",
                String::from_utf8_lossy(&out.stderr)
            );
            out
        };
        let exe = format!("run-{index}");
        let runtime = runtime_staticlib().display().to_string();
        let built = brolgac(&["-o", &exe, "--runtime", &runtime]);
        let stderr = String::from_utf8_lossy(&built.stderr);
        let warnings: Vec<&str> = stderr
            .lines()
            .filter(|line| line.contains("warning["))
            .collect();
        let expected: Vec<String> = unlisted
            .iter()
            .map(|provider| {
                let (service, _, rest) = expect(provider);
                format!(
                    "brolgac: warning: {source}: module app provides {service} with \
                     {provider}, but the class path ignores module descriptors{rest}"
                )
            })
            .collect();
        assert_eq!(warnings.len(), expected.len(), "{classpath}: {stderr}");
        for (line, provider) in warnings.iter().zip(unlisted) {
            assert!(line.contains("warning[UnreadModuleProvides]"), "{line}");
            assert!(line.contains(provider), "{line}");
        }

        let json = brolgac(&[
            "-o",
            &format!("{exe}-json"),
            "--runtime",
            &runtime,
            "--format=json",
        ]);
        let report: serde_json::Value = serde_json::from_slice(&json.stdout).expect("valid JSON");
        assert_eq!(report["outcome"], "built", "{classpath}: {report}");
        let from_json: Vec<String> = report["findings"]
            .as_array()
            .expect("a list of findings")
            .iter()
            .map(|f| {
                assert_eq!(f["category"], "Ignored");
                format!(
                    "brolgac: warning: {}",
                    f["message"].as_str().expect("a message")
                )
            })
            .collect();
        assert_eq!(from_json, expected, "{classpath}");
        assert!(
            !String::from_utf8_lossy(&json.stderr).contains("warning["),
            "{classpath}"
        );

        let run = Command::new(work.join(&exe)).test_output(classpath);
        assert_eq!(
            String::from_utf8_lossy(&run.stdout),
            java_classpath(work, classpath, "app.Main"),
            "{classpath}"
        );

        let check = brolgac(&["--check", "--format=json"]);
        let report: serde_json::Value = serde_json::from_slice(&check.stdout).expect("valid JSON");
        let found: Vec<[&str; 4]> = report["class_path_findings"]
            .as_array()
            .into_iter()
            .flatten()
            .map(|f| {
                let field = |name: &str| f["kind"][name].as_str().expect("a string field");
                assert_eq!(f["category"], "Ignored");
                [
                    field("type"),
                    field("service"),
                    field("provider"),
                    field("remedy"),
                ]
            })
            .collect();
        let internal: Vec<[String; 3]> = unlisted
            .iter()
            .map(|provider| {
                let (service, remedy, _) = expect(provider);
                let path = |name: &str| name.replace('.', "/");
                [path(service), path(provider), remedy.to_owned()]
            })
            .collect();
        let expected: Vec<[&str; 4]> = internal
            .iter()
            .map(|[service, provider, remedy]| ["UnreadModuleProvides", service, provider, remedy])
            .collect();
        assert_eq!(found, expected, "{classpath}");

        let text = brolgac(&["--check"]);
        assert_eq!(
            String::from_utf8_lossy(&text.stdout).contains("Class path warnings:"),
            !unlisted.is_empty(),
            "{classpath}"
        );
    }
}

/// A program that names a class of the library's internal package, which a JVM does not have, is
/// refused by a check and by a build alike, with the finding at the class that names it.
#[test]
fn a_program_naming_the_internal_package_is_refused_by_a_check_and_a_build() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let stub = work.join("stub/brolga/internal");
    fs::create_dir_all(&stub).expect("stub folder");
    fs::write(
        stub.join("WaitQueue.java"),
        "package brolga.internal;\npublic class WaitQueue { public int size() { return 0; } }\n",
    )
    .expect("write stub");
    fs::create_dir_all(work.join("src/app")).expect("source folder");
    fs::write(
        work.join("src/app/Main.java"),
        "package app;\npublic class Main {\n    public static void main(String[] a) {\n        \
         System.out.println(new brolga.internal.WaitQueue().size());\n    }\n}\n",
    )
    .expect("write source");
    run_tool(
        work,
        "javac",
        &["-d", "stub-classes", "stub/brolga/internal/WaitQueue.java"],
    );
    run_tool(
        work,
        "javac",
        &["-cp", "stub-classes", "-d", "classes", "src/app/Main.java"],
    );
    for args in [
        &["-cp", "classes", "--main", "app.Main", "--check"][..],
        &["-cp", "classes", "--main", "app.Main", "-o", "out"][..],
    ] {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .arg("--no-project")
            .args(args)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .arg("--format=json")
            .output()
            .expect("run compiler");
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(out.status.code(), Some(3), "{args:?}: {stderr}");
        let report: serde_json::Value =
            serde_json::from_slice(&out.stdout).expect("stdout is one JSON report");
        let findings = report["findings"].as_array().expect("a list of findings");
        let [finding] = &findings[..] else {
            panic!("{args:?}: expected one finding: {report}");
        };
        assert_eq!(
            finding["kind"],
            serde_json::json!({
                "type": "ReservedPackageReference",
                "class": "app/Main",
                "target": "brolga/internal/WaitQueue",
            }),
            "{args:?}: {report}"
        );
        assert_eq!(finding["location"]["class"], "app/Main", "{args:?}");
    }
    assert!(
        !work.join("out").exists(),
        "a refused build writes no binary"
    );
}

/// `--format=json` puts every finding a build or a check prints on stderr into one report on
/// stdout, finding by finding, in the same order, with the same exit status, and the same bytes
/// on a second run.
#[test]
fn build_findings_as_json_match_the_text_finding_by_finding() {
    // Explanation example: naming a standard library folder twice with `--stdlib` causes this finding.
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let sources = [
        (
            "java/foo/A.java",
            "package java.foo;\npublic class A { public static int f() { return 1; } }\n",
        ),
        (
            "brolga/internal/C.java",
            "package brolga.internal;\npublic class C { public static int f() { return 2; } }\n",
        ),
        ("app/Later.java", "package app;\npublic class Later {}\n"),
        (
            "app/Main.java",
            "package app;\npublic class Main {\n    public static void main(String[] a) {\n        \
             System.out.println(new Later());\n    }\n}\n",
        ),
        (
            "dyn/Dyn.java",
            "package dyn;\nimport java.util.ServiceLoader;\npublic class Dyn {\n    \
             public static void main(String[] a) {\n        \
             Class<?> c = a.length > 0 ? Runnable.class : Comparable.class;\n        \
             System.out.println(ServiceLoader.load(c).findFirst());\n    }\n}\n",
        ),
    ];
    for (path, text) in sources {
        let path = work.join("src").join(path);
        fs::create_dir_all(path.parent().expect("a folder")).expect("source folder");
        fs::write(path, text).expect("write source");
    }
    let paths: Vec<String> = sources.iter().map(|(p, _)| format!("src/{p}")).collect();
    let mut javac = vec!["-d", "classes"];
    javac.extend(paths[..4].iter().map(String::as_str));
    run_tool(work, "javac", &javac);
    set_major_version(&work.join("classes/app/Later.class"), 70);
    run_tool(work, "javac", &["-d", "dyn-classes", &paths[4]]);
    // Two library folders that define one class stop a check with a finding.
    let library = stdlib_dir().to_str().expect("UTF-8 path");

    let brolgac = |args: &[&str]| {
        Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .arg("--no-project")
            .args(args)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("run compiler")
    };
    let cases: [(&[&str], i32, &[&str]); 4] = [
        (
            &["-cp", "classes", "--main", "app.Main", "-o", "out"],
            1,
            &["NewerClassFile"],
        ),
        (
            &["-cp", "classes", "--check"],
            1,
            &["NewerClassFile", "ReservedPackage", "ReservedPackage"],
        ),
        (
            &["-cp", "dyn-classes", "--main", "dyn.Dyn", "-o", "dyn"],
            3,
            &["DynamicServiceLoad"],
        ),
        (
            &[
                "--check",
                "--main",
                "dyn.Dyn",
                "dyn-classes/dyn/Dyn.class",
                "--stdlib",
                library,
            ],
            3,
            &["DuplicateClass"],
        ),
    ];
    for (args, status, kinds) in cases {
        let text = brolgac(args);
        let text_stderr = String::from_utf8_lossy(&text.stderr);
        assert_eq!(text.status.code(), Some(status), "{args:?}: {text_stderr}");
        assert!(text.stdout.is_empty(), "{args:?}");

        let json_args = [args, &["--format=json"]].concat();
        let json = brolgac(&json_args);
        let json_stderr = String::from_utf8_lossy(&json.stderr);
        assert_eq!(json.status.code(), Some(status), "{args:?}: {json_stderr}");
        assert_eq!(
            json.stdout,
            brolgac(&json_args).stdout,
            "{args:?}: two runs print other bytes"
        );
        let report: serde_json::Value =
            serde_json::from_slice(&json.stdout).expect("stdout is one JSON report");
        assert_eq!(
            report["schema_version"],
            brolgac::CHECK_JSON_SCHEMA_VERSION,
            "{report}"
        );
        assert_eq!(report["outcome"], "refused", "{report}");
        let findings = report["findings"].as_array().expect("a list of findings");
        let found: Vec<&str> = findings
            .iter()
            .map(|f| f["kind"]["type"].as_str().expect("a kind"))
            .collect();
        assert_eq!(found, kinds, "{args:?}: {report}");

        // The lines the text form prints for findings, in order, and the same from the JSON.
        let text_lines: Vec<&str> = text_stderr
            .lines()
            .filter(|line| line.starts_with("error["))
            .collect();
        assert_eq!(text_lines.len(), findings.len(), "{args:?}: {text_stderr}");
        for (line, finding) in text_lines.iter().zip(findings) {
            assert_eq!(finding["category"], "Unsupported");
            let kind = finding["kind"]["type"].as_str().expect("a kind");
            let name = match finding["cause"].as_str() {
                Some(cause) => format!("{kind}:{cause}"),
                None => kind.to_owned(),
            };
            let location = &finding["location"];
            let mut place = location["class"]
                .as_str()
                .expect("a class")
                .replace('/', ".");
            let method = location["method_name"].as_str().expect("a method name");
            if !method.is_empty() {
                place += &format!(".{method}");
            }
            if let Some(line) = location["line"].as_u64() {
                place += &format!(", line {line}");
            }
            let expected = format!("error[{name}]: {place}: ");
            assert!(
                line.starts_with(&expected),
                "{args:?}: the text says `{line}`, the JSON `{expected}`"
            );
            if finding["kind"]["type"] == "NewerClassFile" {
                assert_eq!(finding["kind"]["source"], "classes", "{finding}");
            }
            assert!(
                !json_stderr.contains(&format!("error[{name}]")),
                "{args:?}: under --format=json a finding is not on stderr: {json_stderr}"
            );
        }
    }

    // Where standard output belongs to something else, the report is refused, check or not.
    for args in [
        &["-cp", "dyn-classes", "--main", "dyn.Dyn", "--run"][..],
        &[
            "-cp",
            "dyn-classes",
            "--main",
            "dyn.Dyn",
            "-o",
            "dyn",
            "--dump-ir",
        ][..],
        &[
            "-cp",
            "dyn-classes",
            "--main",
            "dyn.Dyn",
            "--check",
            "--dump-ir",
        ][..],
    ] {
        let out = brolgac(&[args, &["--format=json"]].concat());
        assert_eq!(out.status.code(), Some(2), "{args:?}");
        assert!(out.stdout.is_empty(), "{args:?}");
    }
}

/// A `ServiceLoader.load` whose service is not a class literal stops the compile with a
/// finding, and `--check` lists it.
#[test]
fn a_service_load_without_a_class_literal_is_a_finding() {
    // Explanation example: `ServiceLoader.load(c)` reports this finding when `c` is chosen while the program runs.
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(
        work.join("Dyn.java"),
        "import java.util.ServiceLoader;\n\
         public class Dyn {\n\
             public static void main(String[] a) {\n\
                 Class<?> c = a.length > 0 ? Runnable.class : Comparable.class;\n\
                 System.out.println(ServiceLoader.load(c).findFirst());\n\
             }\n\
         }\n",
    )
    .expect("write source");
    run_tool(work, "javac", &["-d", "classes", "Dyn.java"]);
    let run = |extra: &[&str]| {
        Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(["-cp", "classes", "--main", "Dyn"])
            .args(extra)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac")
    };
    let out = run(&["-o", "dyn"]);
    let stderr = String::from_utf8_lossy(&out.stderr);
    assert_eq!(out.status.code(), Some(3), "{stderr}");
    assert!(
        stderr.contains("with a service that is not a class literal"),
        "{stderr}"
    );
    assert!(!stderr.contains("panicked"), "{stderr}");
    let out = run(&["--check", "--format=json"]);
    let report = String::from_utf8_lossy(&out.stdout);
    assert!(report.contains("\"DynamicServiceLoad\""), "{report}");
}

/// `--check` prints its whole report, resource listing included, when a reachable method uses
/// an unsupported API and when a resource it lists cannot be read; it reads no resource.
#[test]
fn check_keeps_its_resource_report_through_failures() {
    use std::os::unix::fs::PermissionsExt;
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::write(
        work.join("App.java"),
        r#"
public class App {
    public static void main(String[] args) throws Exception {
        System.out.println(App.class.getResourceAsStream("/data.txt") != null);
        Gone.away();
    }
}
"#,
    )
    .expect("write source");
    fs::write(
        work.join("Gone.java"),
        "class Gone { static void away() {} }",
    )
    .expect("write source");
    run_tool(work, "javac", &["-d", "classes", "App.java", "Gone.java"]);
    fs::remove_file(work.join("classes/Gone.class")).expect("remove the class");
    fs::create_dir(work.join("res")).expect("res dir");
    fs::write(work.join("res/data.txt"), "data").expect("data");
    fs::set_permissions(work.join("res/data.txt"), fs::Permissions::from_mode(0o000))
        .expect("chmod");
    let check = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args(["-cp", "classes:res", "--main", "App", "--check"])
        .arg("--stdlib")
        .arg(stdlib_dir())
        .output()
        .expect("failed to run brolgac --check");
    let report = String::from_utf8_lossy(&check.stdout);
    let stderr = String::from_utf8_lossy(&check.stderr);
    assert!(report.contains("Gone.away"), "{report}\n{stderr}");
    assert!(
        report.contains("Class path resources:"),
        "{report}\n{stderr}"
    );
    assert!(
        report.contains("embedded resource data.txt (4 bytes)"),
        "{report}\n{stderr}"
    );
}

/// `Files.probeContentType` asks the file type detectors the class path lists, in class path
/// order, before the host's table, as `java -cp` does. The detectors are made once, at the first
/// probe. One that returns null passes the file on, one that throws ends the probe, and a listed
/// class that is missing fails every probe.
#[test]
fn file_type_detectors_match_java_cp() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let root = fixtures_dir().join("file-type-detectors");
    let sources = ["Main", "Silent", "Zzz"].map(|class| {
        root.join(format!("src/ftd/{class}.java"))
            .display()
            .to_string()
    });
    let mut args = vec!["-proc:none", "-d", "main"];
    args.extend(sources.iter().map(String::as_str));
    run_tool(work, "javac", &args);
    for (listings, expected) in [
        (&["first", "second"][..], "x.zzz is Application/X-ZZZ; q=1"),
        (&["broken"], "Provider ftd.Missing not found"),
        (&[], "x.zzz is null"),
    ] {
        let mut classpath = "main".to_owned();
        for listing in listings {
            classpath.push_str(&format!(":{}", root.join(listing).display()));
        }
        let jvm = java_classpath(work, &classpath, "ftd.Main");
        assert!(jvm.contains(expected), "{jvm}");
        assert_eq!(
            compile_and_run_classpath(work, &classpath, Some("ftd.Main")),
            jvm,
            "class path {classpath}"
        );
    }
}

/// A program that loads a zone rules provider from the class path gets the same report from
/// `--check` as from a build: the class the compiler generates for the providers stands in for
/// the library's, so the check lists the resources the build embeds and the warning it prints,
/// and says nothing more on stderr.
#[test]
fn check_of_a_zone_provider_program_lists_what_a_build_embeds() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let write = |path: &str, text: &str| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().expect("a folder")).expect("folder");
        fs::write(path, text).expect("write file");
    };
    write(
        "src/app/Zones.java",
        "package app; import java.time.ZoneOffset; import java.time.zone.*; import java.util.Set; \
         public class Zones extends ZoneRulesProvider { \
         protected Set<String> provideZoneIds() { return Set.of(\"Test/Zone\"); } \
         protected ZoneRules provideRules(String id, boolean caching) { \
         return ZoneRules.of(ZoneOffset.ofHours(3)); } \
         protected java.util.NavigableMap<String, ZoneRules> provideVersions(String id) { \
         return new java.util.TreeMap<>(); } }",
    );
    write(
        "src/app/Main.java",
        "package app; import java.time.ZoneId; public class Main { \
         public static void main(String[] args) { \
         System.out.println(ZoneId.of(\"Test/Zone\").getRules()); \
         System.out.println(Main.class.getResourceAsStream(\"/note.txt\") != null); \
         String built = args.length > 5 ? \"x\" : \"dyn\"; \
         System.out.println(Main.class.getResourceAsStream(built) != null); } }",
    );
    write("res/note.txt", "note");
    write(
        "res/META-INF/services/java.time.zone.ZoneRulesProvider",
        "app.Zones\n",
    );
    run_tool(
        work,
        "javac",
        &[
            "-proc:none",
            "-d",
            "classes",
            "src/app/Zones.java",
            "src/app/Main.java",
        ],
    );

    let brolgac = |args: &[&str]| {
        Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(["--no-project", "-cp", "classes:res", "--main", "app.Main"])
            .args(args)
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("run compiler")
    };
    let build = brolgac(&["-o", "out"]);
    let build_stderr = String::from_utf8_lossy(&build.stderr);
    assert!(build.status.success(), "{build_stderr}");
    let run = Command::new(work.join("out")).test_output("zone provider program");
    assert_eq!(
        String::from_utf8_lossy(&run.stdout),
        java_classpath(work, "classes:res", "app.Main")
    );
    let listed: Vec<&str> = build_stderr
        .lines()
        .map(|line| line.strip_prefix("brolgac: ").expect("a compiler line"))
        .collect();
    assert!(
        listed
            .iter()
            .any(|line| line.starts_with("embedded resource note.txt (4 bytes) from ")),
        "{build_stderr}"
    );
    assert!(
        listed
            .iter()
            .any(|line| line.contains("looks up a resource by a name built at run time")),
        "{build_stderr}"
    );

    let check = brolgac(&["--check"]);
    let report = String::from_utf8_lossy(&check.stdout);
    let check_stderr = String::from_utf8_lossy(&check.stderr);
    assert!(check.status.success(), "{report}\n{check_stderr}");
    assert_eq!(check_stderr, "", "{report}");
    let resources = report
        .split_once("Class path resources:")
        .map(|(_, rest)| rest)
        .unwrap_or_else(|| panic!("no resource listing: {report}"));
    for line in &listed {
        assert!(resources.contains(line), "`{line}` is missing: {report}");
    }

    let check_json = brolgac(&["--check", "--format=json"]);
    let check_report: serde_json::Value =
        serde_json::from_slice(&check_json.stdout).expect("stdout is one JSON report");
    assert!(
        check_json.stderr.is_empty(),
        "{}",
        String::from_utf8_lossy(&check_json.stderr)
    );
    let build_json = brolgac(&["-o", "out-json", "--format=json"]);
    let build_report: serde_json::Value =
        serde_json::from_slice(&build_json.stdout).expect("stdout is one JSON report");
    assert_eq!(
        build_report["findings"],
        serde_json::json!([]),
        "{build_report}"
    );
    assert_eq!(
        check_report["summary"]["program_findings"], 0,
        "{check_report}"
    );
    let resources = &check_report["resources"];
    assert_eq!(
        resources["embedded"][0]["name"], "note.txt",
        "{check_report}"
    );
    assert_eq!(
        resources["embedded"].as_array().map(Vec::len),
        Some(1),
        "{check_report}"
    );
    assert_eq!(
        resources["warnings"].as_array().map(Vec::len),
        Some(1),
        "{check_report}"
    );
}

#[test]
fn class_resource_streams_match_openjdk() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let source = fixtures_dir().join("ResourceStreams.java");
    run_tool(
        work,
        "javac",
        &["-d", "classes", source.to_str().expect("UTF-8 path")],
    );
    let streams = work.join("classes/streams");
    fs::create_dir(&streams).expect("resource folder");
    fs::write(streams.join("short.txt"), "abc").expect("resource");
    fs::write(streams.join("long.txt"), "0123456789".repeat(2000)).expect("resource");
    fs::write(streams.join("empty.txt"), "").expect("resource");
    assert_eq!(
        compile_and_run_classpath(work, "classes", Some("ResourceStreams")),
        java_classpath(work, "classes", "ResourceStreams")
    );
}

/// One way a class path holds a file a program may not use.
struct Defect {
    name: &'static str,
    /// The class path entries in order, each with the files it adds.
    entries: Vec<Vec<(&'static str, Vec<u8>)>>,
    /// A program that needs the class the files are about.
    needs: &'static str,
    /// What that program meets in a folder and in a jar.
    folder: Needed,
    jar: Needed,
}

#[derive(Clone, Copy)]
enum Needed {
    /// The class loads, on a JVM and here.
    Loads,
    /// Neither loads it: the finding, and the file it names when it names one.
    Refused(&'static str, &'static str),
    /// A JVM loads it and the build refuses it: the same two.
    OnlyOnJvm(&'static str, &'static str),
}

/// A class file with a name, a superclass and nothing else.
fn bare_class(name: &str, superclass: &str) -> Vec<u8> {
    let mut pool = Vec::new();
    for (index, text) in [(1u16, name), (3, superclass)] {
        pool.push(1);
        pool.extend(
            u16::try_from(text.len())
                .expect("a short name")
                .to_be_bytes(),
        );
        pool.extend(text.as_bytes());
        pool.push(7);
        pool.extend(index.to_be_bytes());
    }
    let mut out = vec![0xca, 0xfe, 0xba, 0xbe, 0, 0, 0, 69, 0, 5];
    out.extend(pool);
    out.extend([0, 0x21, 0, 2, 0, 4, 0, 0, 0, 0, 0, 0, 0, 0]);
    out
}

fn write_tree(root: &Path, files: &[(&str, Vec<u8>)]) {
    fs::create_dir_all(root).expect("class path folder");
    for (name, bytes) in files {
        let path = root.join(name);
        fs::create_dir_all(path.parent().expect("a file below the root")).expect("folder");
        fs::write(path, bytes).expect("write file");
    }
}

fn write_jar(path: &Path, files: &[(&str, Vec<u8>)]) {
    use std::io::Write as _;
    let file = fs::File::create(path).expect("jar file");
    let mut zip = zip::ZipWriter::new(file);
    let stored =
        zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Stored);
    for (name, bytes) in files {
        zip.start_file(*name, stored).expect("entry");
        zip.write_all(bytes).expect("entry bytes");
    }
    zip.finish().expect("jar");
}

fn brolgac_in(work: &Path, args: &[&str]) -> std::process::Output {
    Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .arg("--no-project")
        .args(args)
        .arg("--stdlib")
        .arg(stdlib_dir())
        .arg("--runtime")
        .arg(runtime_staticlib())
        .output()
        .expect("run compiler")
}

/// The programs of the class path defect tests, compiled into `work`, and the class files they
/// are built against.
struct DefectPrograms {
    classes: std::path::PathBuf,
}

impl DefectPrograms {
    fn compile(work: &Path) -> Self {
        let sources: &[(&str, &str)] = &[
            (
                "pkg/A.java",
                "package pkg; public class A { public int f() { return 1; } }",
            ),
            ("pkg/I.java", "package pkg; public interface I {}"),
            ("pkg/P.java", "package pkg; public class P implements I {}"),
            (
                "pkg/Msgs.java",
                "package pkg; public class Msgs extends java.util.ListResourceBundle { \
                 protected Object[][] getContents() { return new Object[][] {{\"k\", \"v\"}}; } }",
            ),
            ("u/V.java", "package u; public class V {}"),
            ("u/U.java", "package u; public class U extends V {}"),
            (
                "brolga/internal/Own.java",
                "package brolga.internal; public class Own {}",
            ),
            (
                "Plain.java",
                "public class Plain { public static void main(String[] a) { \
                 System.out.println(\"ok\"); } }",
            ),
            (
                "UseA.java",
                "public class UseA { public static void main(String[] a) { \
                 System.out.println(new pkg.A().f()); } }",
            ),
            (
                "UseU.java",
                "public class UseU { public static void main(String[] a) { \
                 System.out.println(new u.U() != null); } }",
            ),
            (
                "UseOwn.java",
                "public class UseOwn { public static void main(String[] a) { \
                 System.out.println(new brolga.internal.Own() != null); } }",
            ),
            (
                "UseService.java",
                "public class UseService { public static void main(String[] a) { \
                 for (pkg.I i : java.util.ServiceLoader.load(pkg.I.class)) \
                 System.out.println(i.getClass().getName()); } }",
            ),
            (
                "UseBundle.java",
                "public class UseBundle { public static void main(String[] a) { \
                 System.out.println(java.util.ResourceBundle.getBundle(\"pkg.Msgs\")\
                 .getString(\"k\")); } }",
            ),
        ];
        let mut args = vec!["-d".to_owned(), "classes".to_owned()];
        for (path, text) in sources {
            let path = Path::new("src").join(path);
            write_tree(
                work,
                &[(path.to_str().expect("UTF-8"), text.as_bytes().to_vec())],
            );
            args.push(path.to_str().expect("UTF-8").to_owned());
        }
        let args: Vec<&str> = args.iter().map(String::as_str).collect();
        run_tool(work, "javac", &args);
        // A class of a new `java` package, which `javac` writes only as part of a JDK module.
        let stubs = [
            (
                "stubs/java/util/Added.java",
                b"package java.util; public class Added {}".to_vec(),
            ),
            (
                "stubs/UseJava.java",
                b"public class UseJava { public static void main(String[] a) { \
                  System.out.println(new java.util.Added() != null); } }"
                    .to_vec(),
            ),
        ];
        write_tree(work, &stubs);
        run_tool(
            work,
            "javac",
            &[
                "--patch-module",
                "java.base=stubs",
                "-d",
                "classes",
                "stubs/java/util/Added.java",
            ],
        );
        run_tool(
            work,
            "javac",
            &[
                "--patch-module",
                "java.base=classes",
                "-d",
                "classes",
                "stubs/UseJava.java",
            ],
        );
        Self {
            classes: work.join("classes"),
        }
    }

    fn bytes(&self, name: &str) -> Vec<u8> {
        fs::read(self.classes.join(name)).expect("a compiled class")
    }
}

/// Whether the file system that holds `dir` finds a file by its name in another case, as macOS's
/// usual one does.
fn ignores_case(dir: &Path) -> bool {
    fs::write(dir.join("case"), "").expect("write a file");
    dir.join("CASE").exists()
}

/// The defects, for a class path on a file system that does or does not ignore case.
fn defects(p: &DefectPrograms, ignores_case: bool) -> Vec<Defect> {
    use Needed::{Loads, OnlyOnJvm, Refused};
    let a = p.bytes("pkg/A.class");
    let good = || ("pkg/A.class", a.clone());
    let junk = || b"junk".to_vec();
    let version = |minor: u16, major: u16| {
        let mut bytes = a.clone();
        bytes[4..6].copy_from_slice(&minor.to_be_bytes());
        bytes[6..8].copy_from_slice(&major.to_be_bytes());
        bytes
    };
    let both = |name, files: Vec<(&'static str, Vec<u8>)>, needed| Defect {
        name,
        entries: vec![files],
        needs: "UseA",
        folder: needed,
        jar: needed,
    };
    let unusable = |file| Refused("UnusableClassFile", file);
    // A JVM asks the file system for `pkg/A.class`. The build goes by the names in the folder, so it
    // refuses on every system what would not run on all of them.
    let wrong_case = |name, file| Defect {
        folder: if ignores_case {
            OnlyOnJvm("UnusableClassFile", file)
        } else {
            unusable(file)
        },
        ..both(name, vec![(file, a.clone())], unusable(file))
    };
    vec![
        both(
            "wrong-folder",
            vec![("backup/pkg/A.class", a.clone())],
            unusable("backup/pkg/A.class"),
        ),
        both(
            "copy-beside",
            vec![
                good(),
                ("backup/pkg/A.class", a.clone()),
                ("pkg/A copy.class", a.clone()),
            ],
            Loads,
        ),
        wrong_case("wrong-case-folder", "Pkg/A.class"),
        wrong_case("wrong-case-file", "pkg/a.class"),
        both(
            "empty",
            vec![("pkg/A.class", Vec::new())],
            unusable("pkg/A.class"),
        ),
        both(
            "junk",
            vec![("pkg/A.class", junk())],
            unusable("pkg/A.class"),
        ),
        both(
            "truncated",
            vec![("pkg/A.class", a[..40].to_vec())],
            unusable("pkg/A.class"),
        ),
        both(
            "trailing-bytes",
            vec![("pkg/A.class", [a.as_slice(), b"xx"].concat())],
            unusable("pkg/A.class"),
        ),
        both(
            "hidden-and-appledouble",
            vec![
                good(),
                (".hidden.class", Vec::new()),
                ("pkg/._A.class", junk()),
            ],
            Loads,
        ),
        both(
            "newer",
            vec![("pkg/A.class", version(0, 70))],
            Refused("NewerClassFile", ""),
        ),
        both(
            "preview",
            vec![("pkg/A.class", version(0xffff, 69))],
            Refused("PreviewClassFile", ""),
        ),
        both(
            "older-than-the-first",
            vec![("pkg/A.class", version(0, 44))],
            unusable("pkg/A.class"),
        ),
        Defect {
            name: "shadowed-junk",
            entries: vec![vec![good()], vec![("pkg/A.class", junk())]],
            needs: "UseA",
            folder: Loads,
            jar: Loads,
        },
        Defect {
            name: "junk-shadows",
            entries: vec![vec![("pkg/A.class", junk())], vec![good()]],
            needs: "UseA",
            folder: unusable("pkg/A.class"),
            jar: unusable("pkg/A.class"),
        },
        Defect {
            name: "wrong-name-shadows",
            entries: vec![
                vec![("pkg/A.class", bare_class("pkg/Z", "java/lang/Object"))],
                vec![good()],
            ],
            needs: "UseA",
            folder: unusable("pkg/A.class"),
            jar: unusable("pkg/A.class"),
        },
        Defect {
            name: "new-java-package-class",
            entries: vec![vec![(
                "java/util/Added.class",
                p.bytes("java/util/Added.class"),
            )]],
            needs: "UseJava",
            folder: Refused("ReservedPackage", ""),
            jar: Refused("ReservedPackage", ""),
        },
        both(
            "copies-of-jdk-classes",
            vec![
                good(),
                ("java/lang/Object.class", junk()),
                (
                    "java/lang/String.class",
                    bare_class("java/lang/String", "java/lang/Object"),
                ),
            ],
            Loads,
        ),
        Defect {
            name: "runtime-glue-package",
            entries: vec![vec![(
                "brolga/internal/Own.class",
                p.bytes("brolga/internal/Own.class"),
            )]],
            needs: "UseOwn",
            folder: OnlyOnJvm("ReservedPackageReference", ""),
            jar: OnlyOnJvm("ReservedPackageReference", ""),
        },
        both(
            "module-and-package-info",
            vec![
                good(),
                ("module-info.class", junk()),
                ("pkg/module-info.class", junk()),
                ("pkg/package-info.class", junk()),
            ],
            Loads,
        ),
        both(
            "under-meta-inf",
            vec![
                good(),
                ("META-INF/versions/17/pkg/A.class", junk()),
                ("META-INF/other/B.class", junk()),
            ],
            Loads,
        ),
        Defect {
            name: "multi-release",
            entries: vec![vec![
                ("META-INF/MANIFEST.MF", b"Multi-Release: true\n".to_vec()),
                good(),
                ("META-INF/versions/17/pkg/A.class", junk()),
                ("META-INF/versions/99/pkg/A.class", junk()),
            ]],
            needs: "UseA",
            // A folder has no versions.
            folder: Loads,
            jar: unusable("pkg/A.class"),
        },
        Defect {
            name: "circle",
            entries: vec![vec![
                ("u/U.class", bare_class("u/U", "u/V")),
                ("u/V.class", bare_class("u/V", "u/U")),
            ]],
            needs: "UseU",
            folder: Refused("CircularHierarchy", ""),
            jar: Refused("CircularHierarchy", ""),
        },
        Defect {
            name: "service-provider",
            entries: vec![vec![
                ("pkg/I.class", p.bytes("pkg/I.class")),
                ("pkg/P.class", junk()),
                ("META-INF/services/pkg.I", b"pkg.P\n".to_vec()),
            ]],
            needs: "UseService",
            folder: unusable("pkg/P.class"),
            jar: unusable("pkg/P.class"),
        },
        // A copy beside a bundle class has a name a locale's bundle could have.
        Defect {
            name: "copied-bundle",
            entries: vec![vec![
                ("pkg/Msgs.class", p.bytes("pkg/Msgs.class")),
                ("pkg/Msgs_backup.class", p.bytes("pkg/Msgs.class")),
            ]],
            needs: "UseBundle",
            folder: Loads,
            jar: Loads,
        },
        Defect {
            name: "resource-bundle",
            entries: vec![vec![("pkg/Msgs.class", junk())]],
            needs: "UseBundle",
            folder: unusable("pkg/Msgs.class"),
            jar: unusable("pkg/Msgs.class"),
        },
    ]
}

/// Builds the program that needs nothing of `defect`, then the one that does, and compares each
/// with `java -cp` on the same class path.
fn check_defect(work: &Path, programs: &DefectPrograms, defect: &Defect, jar: bool) {
    let form = if jar { "jar" } else { "folder" };
    let case = format!("{}-{form}", defect.name);
    let dir = work.join(&case);
    let mains = dir.join("mains");
    for main in ["Plain", defect.needs] {
        let file = format!("{main}.class");
        write_tree(&mains, &[(&file, programs.bytes(&file))]);
    }
    let mut classpath = vec!["mains".to_owned()];
    for (index, files) in defect.entries.iter().enumerate() {
        if jar {
            let name = format!("e{index}.jar");
            write_jar(&dir.join(&name), files);
            classpath.push(name);
        } else {
            let name = format!("e{index}");
            write_tree(&dir.join(&name), files);
            classpath.push(name);
        }
    }
    let classpath = classpath.join(":");
    let jvm = |main: &str| {
        oracle::java()
            .current_dir(&dir)
            .args(["-cp", &classpath, main])
            .output()
            .expect("run java")
    };
    let build = |main: &str| brolgac_in(&dir, &["-cp", &classpath, "--main", main, "-o", main]);
    let assert_same_run = |main: &str| {
        let out = build(main);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert!(out.status.success(), "{case} {main}: {stderr}");
        let native = Command::new(dir.join(main)).test_output(main);
        let expected = jvm(main);
        assert!(expected.status.success(), "{case} {main} on the JVM");
        assert_eq!(native.stdout, expected.stdout, "{case} {main}");
        assert!(native.status.success(), "{case} {main}");
    };
    assert_same_run("Plain");
    let (kind, file, on_jvm) = match if jar { defect.jar } else { defect.folder } {
        Needed::Loads => return assert_same_run(defect.needs),
        Needed::Refused(kind, file) => (kind, file, false),
        Needed::OnlyOnJvm(kind, file) => (kind, file, true),
    };
    assert_eq!(
        jvm(defect.needs).status.success(),
        on_jvm,
        "{case} on the JVM"
    );
    let out = build(defect.needs);
    let stderr = String::from_utf8_lossy(&out.stderr);
    assert!(!out.status.success(), "{case}: {stderr}");
    assert!(
        stderr.contains(&format!("error[{kind}]")),
        "{case}: {stderr}"
    );
    assert!(stderr.contains(file), "{case}: {stderr}");
    let checked = brolgac_in(
        &dir,
        &["-cp", &classpath, "--main", defect.needs, "--check"],
    );
    let report = format!(
        "{}{}",
        String::from_utf8_lossy(&checked.stdout),
        String::from_utf8_lossy(&checked.stderr)
    );
    assert!(!checked.status.success(), "{case} --check: {report}");
    assert!(report.contains(file), "{case} --check: {report}");
}

/// A file on the class path that the program does not need never stops a build, whatever is
/// wrong with it, and one that it does need is refused by name. Each row of the table runs in a
/// folder and in a jar, against `java -cp`.
#[test]
fn class_path_defects_stop_only_the_programs_that_need_the_class() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let programs = DefectPrograms::compile(work);
    let table = defects(&programs, ignores_case(work));
    let next = std::sync::atomic::AtomicUsize::new(0);
    let workers = std::thread::available_parallelism().map_or(1, |n| n.get().min(8));
    std::thread::scope(|scope| {
        for _ in 0..workers {
            scope.spawn(|| {
                loop {
                    let index = next.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    let Some(defect) = table.get(index / 2) else {
                        break;
                    };
                    check_defect(work, &programs, defect, index % 2 == 1);
                }
            });
        }
    });
}

/// A main class that no path supplies is named with the file that declares it, a damaged jar
/// entry and an unreadable file stop only a program that needs them, and a check without a main
/// class covers every class of the class path.
#[test]
fn class_path_defects_outside_the_table() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let programs = DefectPrograms::compile(work);
    let plain = ("Plain.class", programs.bytes("Plain.class"));
    let use_a = ("UseA.class", programs.bytes("UseA.class"));
    let a = programs.bytes("pkg/A.class");
    let refused = |args: &[&str], text: &str| {
        let out = brolgac_in(work, args);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(out.status.code(), Some(1), "{args:?}: {stderr}");
        assert!(stderr.contains(text), "{args:?}: {stderr}");
    };
    let builds = |args: &[&str]| {
        let out = brolgac_in(work, args);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert!(out.status.success(), "{args:?}: {stderr}");
    };

    // The class path starts inside the package folder.
    write_tree(
        &work.join("deep"),
        &[(
            "sub/App.class",
            bare_class("pkg/sub/App", "java/lang/Object"),
        )],
    );
    refused(
        &["-cp", "deep", "--main", "pkg.sub.App", "-o", "out"],
        "deep/sub/App.class declares pkg/sub/App",
    );

    // A stored entry whose bytes no longer match its checksum.
    write_jar(
        &work.join("crc.jar"),
        &[plain.clone(), use_a.clone(), ("pkg/A.class", a.clone())],
    );
    let mut jar = fs::read(work.join("crc.jar")).expect("jar");
    let at = jar
        .windows(a.len())
        .position(|w| w == a.as_slice())
        .expect("the stored entry");
    jar[at + a.len() - 1] ^= 1;
    fs::write(work.join("crc.jar"), jar).expect("jar");
    builds(&["-cp", "crc.jar", "--main", "Plain", "-o", "out"]);
    refused(
        &["-cp", "crc.jar", "--main", "UseA", "-o", "out"],
        "crc.jar!pkg/A.class",
    );

    write_tree(
        &work.join("locked"),
        &[plain.clone(), use_a, ("pkg/A.class", a)],
    );
    let file = work.join("locked/pkg/A.class");
    let mode = std::os::unix::fs::PermissionsExt::from_mode(0o0);
    fs::set_permissions(&file, mode).expect("permissions");
    // A privileged user reads it anyway.
    if fs::File::open(&file).is_err() {
        builds(&["-cp", "locked", "--main", "Plain", "-o", "out"]);
        refused(
            &["-cp", "locked", "--main", "UseA", "-o", "out"],
            "locked/pkg/A.class cannot be read",
        );
    }

    write_tree(
        &work.join("all"),
        &[
            plain,
            ("pkg/A.class", b"junk".to_vec()),
            ("copy/Plain.class", programs.bytes("Plain.class")),
        ],
    );
    refused(&["-cp", "all", "--check"], "all/pkg/A.class");
}

/// Compiles the sources, each a path and its text, into `work`/`cls`.
fn compile_into_cls(work: &Path, sources: &[(&str, &str)]) {
    let mut args = vec!["-d".to_owned(), "cls".to_owned()];
    for (path, text) in sources {
        let path = format!("src/{path}");
        write_tree(work, &[(path.as_str(), text.as_bytes().to_vec())]);
        args.push(path);
    }
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    run_tool(work, "javac", &args);
}

/// Asserts that neither the JVM nor the compiler takes `main` from `cls`, and that the compiler
/// says `text`.
fn refused_as_on_the_jvm(work: &Path, main: &str, text: &str) {
    let jvm = oracle::java()
        .current_dir(work)
        .args(["-cp", "cls", main])
        .output()
        .expect("failed to run java");
    assert!(!jvm.status.success(), "the JVM runs {main}");
    let out = brolgac_in(work, &["-cp", "cls", "--main", main, "-o", "prog"]);
    let stderr = String::from_utf8_lossy(&out.stderr);
    assert!(!out.status.success(), "{main} builds");
    assert!(stderr.contains(text), "{main}: {stderr}");
}

/// Asserts that `main` builds from `cls` and prints what it prints on the JVM.
fn runs_as_on_the_jvm(work: &Path, main: &str) {
    let out = brolgac_in(work, &["-cp", "cls", "--main", main, "-o", "prog"]);
    assert!(
        out.status.success(),
        "{main}: {}",
        String::from_utf8_lossy(&out.stderr)
    );
    let run = Command::new(work.join("prog")).output().expect("run");
    assert!(run.status.success(), "{main}");
    assert_eq!(
        String::from_utf8_lossy(&run.stdout),
        java_classpath(work, "cls", main),
        "{main}"
    );
}

#[test]
fn a_provider_under_a_supertype_that_cannot_load_is_refused() {
    for interface in [false, true] {
        for steps in [1, 2] {
            for fits in [false, true] {
                for defect in ["broken", "misplaced", "missing"] {
                    let tmp = TempDir::new().expect("temp dir");
                    let work = tmp.path();
                    let (kind, extends, implements) = if interface {
                        ("interface", "extends", "implements")
                    } else {
                        ("class", "extends", "extends")
                    };
                    let service = match (fits, interface) {
                        (false, _) => "",
                        (true, false) => "implements S",
                        (true, true) => "extends S",
                    };
                    let up = format!("public {kind} Up {service} {{}}");
                    let mid = format!("public {kind} Mid {extends} Up {{}}");
                    let above = if steps == 1 { "Up" } else { "Mid" };
                    let provider = format!("public class P {implements} {above} {{}}");
                    let mut sources = vec![
                        ("Up.java", up.as_str()),
                        ("P.java", provider.as_str()),
                        ("S.java", "public interface S {}"),
                        (
                            "Main.java",
                            "public class Main { public static void main(String[] a) { \
                             for (S s : java.util.ServiceLoader.load(S.class)) {} } }",
                        ),
                    ];
                    if steps == 2 {
                        sources.push(("Mid.java", mid.as_str()));
                    }
                    compile_into_cls(work, &sources);
                    write_tree(
                        &work.join("cls"),
                        &[("META-INF/services/S", b"P\n".to_vec())],
                    );
                    let file = work.join("cls/Up.class");
                    let bytes = fs::read(&file).expect("class");
                    fs::remove_file(&file).expect("remove");
                    match defect {
                        "broken" => fs::write(&file, &bytes[..20]).expect("write"),
                        "misplaced" => {
                            write_tree(&work.join("cls"), &[("backup/Up.class", bytes)]);
                        }
                        _ => {}
                    }
                    refused_as_on_the_jvm(work, "Main", "Up");
                }
            }
        }
    }
}

#[test]
fn private_access_between_nest_members_needs_their_host() {
    let uses = [
        (
            "System.out.println(B.secret());",
            "private static String secret() { return \"s\"; }",
        ),
        (
            "System.out.println(B.x);",
            "private static String x = \"x\" + 1;",
        ),
        ("new B();", "private B() {}"),
        ("System.out.println(new B().y);", "private int y = 2;"),
        (
            "java.util.function.Supplier<String> s = B::secret; System.out.println(s.get());",
            "private static String secret() { return \"s\"; }",
        ),
    ];
    let main = "public class Main { public static void main(String[] a) throws Throwable { \
                Outer.A.go(); } }";
    for (use_, member) in uses {
        let tmp = TempDir::new().expect("temp dir");
        let work = tmp.path();
        let outer = format!(
            "public class Outer {{ public static class A {{ public static void go() {{ {use_} }} }} \
             public static class B {{ {member} }} }}"
        );
        compile_into_cls(work, &[("Outer.java", &outer), ("Main.java", main)]);
        runs_as_on_the_jvm(work, "Main");
        let host = work.join("cls/Outer.class");
        let bytes = fs::read(&host).expect("class");
        fs::write(&host, &bytes[..20]).expect("write");
        refused_as_on_the_jvm(work, "Main", "cls/Outer.class");
        fs::remove_file(&host).expect("remove");
        refused_as_on_the_jvm(work, "Main", "Outer");
        // A host that lists no member.
        let other = TempDir::new().expect("temp dir");
        compile_into_cls(other.path(), &[("Outer.java", "public class Outer {}")]);
        fs::copy(other.path().join("cls/Outer.class"), &host).expect("copy");
        refused_as_on_the_jvm(work, "Main", "UnprovenAccess");
    }
}

/// A member that became private after its user was compiled is refused, as the JVM refuses each
/// use, whether or not one of the two classes names a nest.
#[test]
fn a_member_that_became_private_is_refused() {
    let members = [
        ("static int x = 5;", "Other.x"),
        ("static int x = 5;", "(Other.x = 6)"),
        ("int x = 5;", "new Other().x"),
        ("int x = 5;", "(new Other().x = 6)"),
        ("static int m() { return 6; }", "Other.m()"),
        ("int m() { return 7; }", "new Other().m()"),
        ("Other() {}", "(new Other() != null)"),
        (
            "static int m() { return 8; }",
            "((java.util.function.IntSupplier) Other::m).getAsInt()",
        ),
    ];
    let nests = [
        ("", ""),
        ("static class In {}", ""),
        ("", "static class In {}"),
    ];
    for (member, use_) in members {
        for (user, declarer) in nests {
            let tmp = TempDir::new().expect("temp dir");
            let work = tmp.path();
            let other = |access: &str| format!("class Other {{ {access} {member} {declarer} }}");
            let main = format!(
                "public class Main {{ {user} public static void main(String[] a) {{ \
                 System.out.println({use_}); }} }}"
            );
            compile_into_cls(work, &[("Other.java", &other("")), ("Main.java", &main)]);
            runs_as_on_the_jvm(work, "Main");
            compile_into_cls(work, &[("Other.java", &other("private"))]);
            refused_as_on_the_jvm(work, "Main", "UnprovenAccess");
        }
    }
}

#[test]
fn a_method_handle_of_a_nest_member_needs_their_host() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(
        work,
        &[
            (
                "Outer.java",
                "import java.lang.invoke.*; public class Outer { public static class A { \
                 public static void go() throws Throwable { try { \
                 MethodHandle h = MethodHandles.lookup().findStatic(B.class, \"secret\", \
                 MethodType.methodType(String.class)); \
                 System.out.println((String) h.invokeExact()); } \
                 catch (IllegalAccessException e) { System.out.println(\"denied\"); } } } \
                 public static class B { private static String secret() { return \"s\"; } } }",
            ),
            (
                "Main.java",
                "public class Main { public static void main(String[] a) throws Throwable { \
                 Outer.A.go(); } }",
            ),
        ],
    );
    runs_as_on_the_jvm(work, "Main");
    fs::remove_file(work.join("cls/Outer.class")).expect("remove");
    runs_as_on_the_jvm(work, "Main");
}

/// The method handle and `VarHandle` analyses read every class, so one they cannot read is set
/// aside, and a nest attribute that names no class stops only a program that uses its class.
#[test]
fn an_unused_class_that_the_handle_analyses_cannot_read_does_not_stop_a_build() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(
        work,
        &[
            (
                "Main.java",
                "public class Main { static int f = 3; \
                 public static void main(String[] a) throws Throwable { \
                 var h = java.lang.invoke.MethodHandles.lookup()\
                 .findStaticVarHandle(Main.class, \"f\", int.class); \
                 System.out.println((int) h.get()); } }",
            ),
            (
                "Store.java",
                "public class Store { static int f; static void p() { f = 1; } }",
            ),
            (
                "Nested.java",
                "public class Nested { public static class N {} }",
            ),
            (
                "UseNested.java",
                "public class UseNested { public static void main(String[] a) { \
                 System.out.println(new Nested.N() != null); } }",
            ),
        ],
    );
    let patch = |file: &str, from: &[u8], to: &[u8]| {
        let path = work.join("cls").join(file);
        let mut bytes = fs::read(&path).expect("class");
        let at = bytes
            .windows(from.len())
            .position(|w| w == from)
            .expect("the bytes to patch");
        bytes[at..at + to.len()].copy_from_slice(to);
        fs::write(path, bytes).expect("write");
    };
    // `iconst_1; putstatic` with an index past the pool.
    patch("Store.class", &[0x04, 0xb3], &[0x04, 0xb3, 0xff, 0xf0]);
    // The `NestHost` attribute is last but for `InnerClasses`; its length is 2.
    let path = work.join("cls/Nested$N.class");
    let bytes = fs::read(&path).expect("class");
    let class = ristretto_classfile::ClassFile::from_slice(&bytes).expect("parses");
    let (name_index, host) = class
        .attributes
        .iter()
        .find_map(|a| match a {
            ristretto_classfile::attributes::Attribute::NestHost {
                name_index,
                host_class_index,
            } => Some((*name_index, *host_class_index)),
            _ => None,
        })
        .expect("a nested class names its host");
    let attribute = |host: u16| {
        let mut out = name_index.to_be_bytes().to_vec();
        out.extend(2u32.to_be_bytes());
        out.extend(host.to_be_bytes());
        out
    };
    patch("Nested$N.class", &attribute(host), &attribute(0xfff0));
    runs_as_on_the_jvm(work, "Main");
    refused_as_on_the_jvm(work, "UseNested", "Nested$N.class");
}

#[test]
fn a_finding_names_the_versioned_entry_that_was_read() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(
        work,
        &[
            ("pkg/A.java", "package pkg; public class A {}"),
            (
                "Main.java",
                "public class Main { public static void main(String[] a) { new pkg.A(); } }",
            ),
        ],
    );
    let read = |name: &str| fs::read(work.join("cls").join(name)).expect("class");
    write_jar(
        &work.join("mr.jar"),
        &[
            (
                "META-INF/MANIFEST.MF",
                b"Manifest-Version: 1.0\nMulti-Release: true\n".to_vec(),
            ),
            ("Main.class", read("Main.class")),
            ("pkg/A.class", read("pkg/A.class")),
            ("META-INF/versions/17/pkg/A.class", b"junk".to_vec()),
        ],
    );
    let out = brolgac_in(work, &["-cp", "mr.jar", "--main", "Main", "-o", "prog"]);
    let stderr = String::from_utf8_lossy(&out.stderr);
    assert_eq!(out.status.code(), Some(1), "{stderr}");
    assert!(
        stderr.contains("mr.jar!META-INF/versions/17/pkg/A.class"),
        "{stderr}"
    );
}

/// `javac` writes a `java` class only as part of a JDK module, so it is compiled that way and
/// its user against the result.
#[test]
fn a_class_that_implements_a_set_aside_java_interface_is_refused() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let sources = [
        (
            "src/java/custom/Marker.java",
            "package java.custom; public interface Marker {}",
        ),
        (
            "src/Main.java",
            "public class Main implements java.custom.Marker { \
             public static void main(String[] a) { new Main(); } }",
        ),
    ];
    for (path, text) in sources {
        write_tree(work, &[(path, text.as_bytes().to_vec())]);
    }
    run_tool(
        work,
        "javac",
        &[
            "--patch-module",
            "java.base=src",
            "-d",
            "cls",
            "src/java/custom/Marker.java",
            "src/Main.java",
        ],
    );
    refused_as_on_the_jvm(work, "Main", "java/custom/Marker");
}

#[test]
fn a_broken_main_class_is_named_beside_a_loose_class() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(work, &[("Helper.java", "public class Helper {}")]);
    fs::rename(work.join("cls/Helper.class"), work.join("Helper.class")).expect("rename");
    write_jar(
        &work.join("app.jar"),
        &[("app/Main.class", b"junk".to_vec())],
    );
    let out = brolgac_in(
        work,
        &[
            "Helper.class",
            "-cp",
            "app.jar",
            "--main",
            "app.Main",
            "-o",
            "prog",
        ],
    );
    let stderr = String::from_utf8_lossy(&out.stderr);
    assert_eq!(out.status.code(), Some(1), "{stderr}");
    assert!(stderr.contains("app.jar!app/Main.class"), "{stderr}");
}

/// Makes the class file of `class` in `cls` one that cannot supply it.
fn damage(cls: &Path, class: &str, defect: &str) {
    let file = cls.join(format!("{class}.class"));
    let bytes = fs::read(&file).expect("class");
    fs::remove_file(&file).expect("remove");
    match defect {
        "broken" => fs::write(&file, &bytes[..20]).expect("write"),
        "misplaced" => write_tree(cls, &[(format!("backup/{class}.class").as_str(), bytes)]),
        "missing" => {}
        _ => unreachable!("no such defect"),
    }
}

/// What a finding says about the file of `class` damaged by `defect`.
fn names_the_file(class: &str, defect: &str) -> String {
    match defect {
        "broken" => format!("cls/{class}.class"),
        "misplaced" => format!("cls/backup/{class}.class"),
        _ => class.to_owned(),
    }
}

/// Looks `Messages` up through each route `getBundle` has. The `FORMAT_CLASS` lookup takes no
/// properties file, so it shows the class's failure even where one stands in.
const BUNDLE_LOOKUPS: &str = "
import java.util.*;
public class Main {
    static void look(Locale locale, ResourceBundle.Control control) {
        ResourceBundle.clearCache();
        try {
            ResourceBundle b = control == null
                ? ResourceBundle.getBundle(\"Messages\", locale)
                : ResourceBundle.getBundle(\"Messages\", locale, control);
            System.out.println(b.getString(\"k\"));
        } catch (MissingResourceException e) {
            System.out.println(\"missing \" + (e.getCause() instanceof LinkageError));
        }
    }
    public static void main(String[] args) {
        look(Locale.ROOT, null);
        look(Locale.FRANCE, null);
        look(Locale.ROOT, ResourceBundle.Control.getControl(ResourceBundle.Control.FORMAT_CLASS));
        look(Locale.ROOT, new ResourceBundle.Control() {});
    }
}
";

/// Names the class at run time, so only a direct `newBundle` call reaches it.
const BUNDLE_DIRECT_LOOKUP: &str = "
import java.util.*;
public class Direct {
    public static void main(String[] args) throws Exception {
        String name = args.length > 0 ? args[0] : String.valueOf(new char[] {'M','e','s','s','a','g','e','s'});
        try {
            new ResourceBundle.Control() {}.newBundle(
                name, Locale.ROOT, \"java.class\", Direct.class.getClassLoader(), false);
            System.out.println(\"created\");
        } catch (LinkageError e) {
            System.out.println(System.getenv(\"KIND\") == null ? \"linkage error\" : e.getClass().getName());
        }
    }
}
";

const BUNDLE_CONTENTS: &str =
    "protected Object[][] getContents() { return new Object[][] {{\"k\", \"class\"}}; }";

/// `Messages` under a supertype `Up`, `steps` above it, or on its own with no steps.
fn bundle_sources(work: &Path, interface: bool, steps: u8) {
    let list = "java.util.ListResourceBundle";
    let above = if steps == 1 { "Up" } else { "Mid" };
    let messages = match (steps, interface) {
        (0, _) => format!("public class Messages extends {list} {{ {BUNDLE_CONTENTS} }}"),
        (_, false) => format!("public class Messages extends {above} {{}}"),
        (_, true) => format!(
            "public class Messages extends {list} implements {above} {{ {BUNDLE_CONTENTS} }}"
        ),
    };
    let up = if interface {
        "public interface Up {}".to_owned()
    } else {
        format!("public class Up extends {list} {{ {BUNDLE_CONTENTS} }}")
    };
    let mid = if interface {
        "public interface Mid extends Up {}"
    } else {
        "public class Mid extends Up {}"
    };
    let mut sources = vec![
        ("Messages.java", messages.as_str()),
        ("Main.java", BUNDLE_LOOKUPS),
        ("Direct.java", BUNDLE_DIRECT_LOOKUP),
    ];
    if steps > 0 {
        sources.push(("Up.java", up.as_str()));
    }
    if steps == 2 {
        sources.push(("Mid.java", mid));
    }
    compile_into_cls(work, &sources);
}

/// A bundle class that cannot be loaded, itself or through a superclass or interface, stops a
/// build whose lookup nothing else satisfies. With a properties file of its name, the program
/// prints what it prints on the JVM, and so does a direct `newBundle` call either way.
#[test]
fn a_bundle_that_cannot_load_is_refused_unless_a_properties_file_stands_in() {
    let shapes = [(false, 0), (false, 1), (false, 2), (true, 1), (true, 2)];
    std::thread::scope(|scope| {
        for (interface, steps) in shapes {
            for defect in ["broken", "misplaced", "missing"] {
                // With the bundle's own file missing there is no class at all.
                if steps == 0 && defect == "missing" {
                    continue;
                }
                scope.spawn(move || check_broken_bundle(interface, steps, defect));
            }
        }
    });
}

fn check_broken_bundle(interface: bool, steps: u8, defect: &str) {
    let damaged = if steps == 0 { "Messages" } else { "Up" };
    // With nothing at the path of the bundle's own file there is no class at all.
    let absent = steps == 0 && defect != "broken";
    for fallback in [false, true] {
        let case = format!("interface {interface}, steps {steps}, {defect}, fallback {fallback}");
        let tmp = TempDir::new().expect("temp dir");
        let work = tmp.path();
        bundle_sources(work, interface, steps);
        damage(&work.join("cls"), damaged, defect);
        if fallback {
            write_tree(
                &work.join("cls"),
                &[("Messages.properties", b"k=properties\n".to_vec())],
            );
        }
        if fallback || absent {
            runs_as_on_the_jvm(work, "Main");
        } else {
            let out = brolgac_in(work, &["-cp", "cls", "--main", "Main", "-o", "prog"]);
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert!(!out.status.success(), "{case}: it builds");
            assert!(
                stderr.contains(&names_the_file(damaged, defect)),
                "{case}: {stderr}"
            );
        }
        runs_as_on_the_jvm(work, "Direct");
        // The JVM's error for a damaged file is a `ClassFormatError`.
        let run = Command::new(work.join("prog"))
            .env("KIND", "")
            .output()
            .expect("run");
        let kind = if absent {
            "created\n"
        } else {
            "java.lang.NoClassDefFoundError\n"
        };
        assert_eq!(String::from_utf8_lossy(&run.stdout), kind, "{case}");
    }
}

/// A lookup for a locale tries the classes of its parents too. A properties file of the broken
/// class's name, or of a parent of it, keeps the program as on the JVM. With none, the JVM still
/// finds the other class and the build is refused, as for any class the program needs.
#[test]
fn a_locales_broken_bundle_class_needs_a_properties_file_to_stand_in() {
    let list = "java.util.ListResourceBundle";
    // The name of a base bundle can hold an underscore, and `My` is no parent of it.
    for base in ["Messages", "My_Messages"] {
        let child = format!("{base}_fr");
        let main = format!(
            "public class Main {{ public static void main(String[] args) {{ \
             System.out.println(java.util.ResourceBundle.getBundle(\"{base}\", \
             java.util.Locale.FRANCE).getString(\"k\")); }} }}"
        );
        // The broken one is the child locale's class, then the parent's.
        for broken in [child.as_str(), base] {
            for properties in [None, Some(base), Some(child.as_str()), Some("My")] {
                let tmp = TempDir::new().expect("temp dir");
                let work = tmp.path();
                let class = |name: &str, above: &str| {
                    let source =
                        format!("public class {name} extends {above} {{ {BUNDLE_CONTENTS} }}");
                    (format!("{name}.java"), source)
                };
                let above = |name| if name == broken { "Up" } else { list };
                let sources = [
                    class("Up", list),
                    class(base, above(base)),
                    class(&child, above(&child)),
                    ("Main.java".to_owned(), main.clone()),
                ];
                let sources: Vec<(&str, &str)> = sources
                    .iter()
                    .map(|(file, source)| (file.as_str(), source.as_str()))
                    .collect();
                compile_into_cls(work, &sources);
                damage(&work.join("cls"), "Up", "broken");
                if let Some(name) = properties {
                    let file = format!("{name}.properties");
                    write_tree(
                        &work.join("cls"),
                        &[(file.as_str(), b"k=properties\n".to_vec())],
                    );
                }
                // A child's file does not stand in for its parent.
                let stands_in =
                    properties.is_some_and(|name| name == base || name == child && broken == child);
                if stands_in {
                    runs_as_on_the_jvm(work, "Main");
                } else {
                    java_classpath(work, "cls", "Main");
                    let out = brolgac_in(work, &["-cp", "cls", "--main", "Main", "-o", "prog"]);
                    let stderr = String::from_utf8_lossy(&out.stderr);
                    assert!(!out.status.success(), "{broken} {properties:?} builds");
                    assert!(stderr.contains("cls/Up.class"), "{stderr}");
                }
            }
        }
    }
}

/// Every way the compiler can end names the file of a class it needs and cannot load, and ends
/// with status 1. A lookup that nothing reaches stops only a check without `--main`.
#[test]
fn every_way_to_end_names_the_file_of_a_class_that_cannot_load() {
    let list = "java.util.ListResourceBundle";
    let messages = "public class Messages extends Dmg {}";
    let dmg_bundle = format!("public class Dmg extends {list} {{ {BUNDLE_CONTENTS} }}");
    let main = |body: &str| {
        format!("public class Main {{ public static void main(String[] args) {{ {body} }} }}")
    };
    let cases: [(&str, Vec<(&str, String)>); 6] = [
        (
            "used",
            vec![
                (
                    "Dmg.java",
                    "public class Dmg { public static void run() {} }".into(),
                ),
                ("Main.java", main("Dmg.run();")),
            ],
        ),
        (
            "superclass",
            vec![
                ("Dmg.java", "public class Dmg {}".into()),
                ("Sub.java", "public class Sub extends Dmg {}".into()),
                ("Main.java", main("new Sub();")),
            ],
        ),
        (
            "mains-superclass",
            vec![
                ("Dmg.java", "public class Dmg {}".into()),
                (
                    "Main.java",
                    "public class Main extends Dmg { public static void main(String[] a) {} }"
                        .into(),
                ),
            ],
        ),
        ("main", vec![("Main.java", main(""))]),
        (
            "provider",
            vec![
                ("S.java", "public interface S {}".into()),
                ("Dmg.java", "public class Dmg implements S {}".into()),
                (
                    "Main.java",
                    main("for (S s : java.util.ServiceLoader.load(S.class)) {}"),
                ),
            ],
        ),
        (
            "bundle",
            vec![
                ("Dmg.java", dmg_bundle),
                ("Messages.java", messages.into()),
                (
                    "Main.java",
                    main("java.util.ResourceBundle.getBundle(\"Messages\");"),
                ),
            ],
        ),
    ];
    let routes: [&[&str]; 11] = [
        &["--main", "Main", "-o", "prog"],
        &["--main", "Main", "--run"],
        &["--check"],
        &["--main", "Main", "--check"],
        &["--main", "Main", "--check", "--why=Dmg"],
        &["--main", "Main", "--size-drivers", "-o", "prog"],
        &["--main", "Main", "--check", "--perf"],
        &["--main", "Main", "--check", "--check-exceptions=immediate"],
        &["--main", "Main", "--check", "--check-exceptions=transitive"],
        &["--main", "Main", "--check", "--throws=Main.main"],
        &["--main", "Main", "--check", "--throws-all"],
    ];
    std::thread::scope(|scope| {
        for (case, sources) in &cases {
            scope.spawn(move || {
                let tmp = TempDir::new().expect("temp dir");
                let work = tmp.path();
                let sources: Vec<(&str, &str)> = sources
                    .iter()
                    .map(|(name, text)| (*name, text.as_str()))
                    .collect();
                compile_into_cls(work, &sources);
                let damaged = if *case == "main" { "Main" } else { "Dmg" };
                damage(&work.join("cls"), damaged, "broken");
                if *case == "provider" {
                    write_tree(
                        &work.join("cls"),
                        &[("META-INF/services/S", b"Dmg\n".to_vec())],
                    );
                }
                for route in routes {
                    for json in [false, true] {
                        // Under `--run` the output is the program's.
                        if json && route.contains(&"--run") {
                            continue;
                        }
                        let mut args = vec!["-cp", "cls"];
                        args.extend(route);
                        if json {
                            args.push("--format=json");
                        }
                        let out = brolgac_in(work, &args);
                        let said = [out.stdout, out.stderr].concat();
                        let said = String::from_utf8_lossy(&said);
                        assert_eq!(out.status.code(), Some(1), "{case} {args:?}: {said}");
                        assert!(
                            said.contains(&format!("cls/{damaged}.class")),
                            "{case} {args:?}: {said}"
                        );
                    }
                }
            });
        }
    });
}

/// A check without `--main` covers a bundle that no build would look at.
#[test]
fn a_check_without_a_main_class_names_an_unreached_broken_bundle() {
    for defect in ["broken", "misplaced", "missing"] {
        let tmp = TempDir::new().expect("temp dir");
        let work = tmp.path();
        bundle_sources(work, false, 1);
        compile_into_cls(
            work,
            &[(
                "Main.java",
                "public class Main { public static void main(String[] args) {} }",
            )],
        );
        damage(&work.join("cls"), "Up", defect);
        runs_as_on_the_jvm(work, "Main");
        let out = brolgac_in(work, &["-cp", "cls", "--check"]);
        let said = [out.stdout, out.stderr].concat();
        let said = String::from_utf8_lossy(&said);
        // A check reports a dependency that is not there and does not fail for it.
        assert_eq!(out.status.success(), defect != "broken", "{said}");
        assert!(said.contains(&names_the_file("Up", defect)), "{said}");
    }
}

/// The sources of each of `root`'s two stages, which hold packages `a` and `b`.
fn access_stages(name: &str) -> [Vec<std::path::PathBuf>; 2] {
    let root = fixtures_dir().join("staged").join(name);
    ["stage1", "stage2"].map(|stage| {
        let mut sources = Vec::new();
        for package in ["a", "b"] {
            let Ok(entries) = fs::read_dir(root.join(stage).join(package)) else {
                continue;
            };
            sources.extend(entries.map(|entry| entry.expect("a source file").path()));
        }
        sources.sort();
        sources
    })
}

fn assert_access_fixture(name: &str, entry: &str) {
    let tmp = TempDir::new().expect("temp dir");
    compile_java_stages(&access_stages(name), tmp.path());
    assert_class_dir_success_in(
        tmp.path(),
        entry,
        &[Invocation::default()],
        Default::default(),
        None,
        IrText::Drop,
    );
}

/// A nesting question about a class whose enclosing class extends or implements a class it may
/// no longer access throws the JVM's `IllegalAccessError`.
#[test]
fn an_enclosing_class_with_a_hidden_supertype_throws_as_on_the_jvm() {
    assert_access_fixture("HiddenOuterSupertype", "b/Main");
}

/// The uses that stay allowed after `AccessStillAllowed`'s classes lose `public`: a
/// `protected` member used from a subclass, a public member inherited from a class that is not
/// public, and a hidden type that only a descriptor, a concatenation, a record's methods or an
/// enum label names.
#[test]
fn uses_that_keep_their_access_run_as_on_the_jvm() {
    assert_access_fixture("AccessStillAllowed", "b/Together");
}

/// A method handle lookup of a private member between two classes of a nest, for each way their
/// host can fail: it throws as on the JVM, where a sound host, the class itself and a public
/// member need none.
#[test]
fn private_lookups_through_a_failed_nest_host_throw_as_on_the_jvm() {
    let tmp = TempDir::new().expect("temp dir");
    compile_java_stages(&access_stages("NestHostHandles"), tmp.path());
    for gone in ["a/Gone", "b/Missing"] {
        fs::remove_file(tmp.path().join(format!("{gone}.class"))).expect("remove a class");
    }
    assert_class_dir_success_in(
        tmp.path(),
        "b/Main",
        &[Invocation::default()],
        Default::default(),
        None,
        IrText::Drop,
    );
}

/// A call compiled before its owner became an interface or a class throws the JVM's error,
/// whatever became of the method, with its access too: the owner is resolved first.
#[test]
fn calls_on_a_class_of_the_other_kind_throw_as_on_the_jvm() {
    assert_access_fixture("ChangedKindCalls", "b/Main");
}

/// `HttpServer.create` uses the provider a service file lists, and the system property picks one
/// by name, as on the JVM. A provider declares `createHttpsServer` there, whose return type the
/// library lacks, and still builds because nothing calls it.
#[test]
fn a_listed_http_server_provider_is_used_as_on_the_jvm() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let write = |path: &str, text: &str| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().expect("a folder")).expect("folder");
        fs::write(path, text).expect("write file");
    };
    let provider = |name: &str| {
        format!(
            "package app; import java.io.IOException; import java.net.InetSocketAddress; \
             import com.sun.net.httpserver.*; import com.sun.net.httpserver.spi.HttpServerProvider; \
             public class {name} extends HttpServerProvider {{ \
             public HttpServer createHttpServer(InetSocketAddress at, int backlog) \
             throws IOException {{ System.out.println(\"{name}\"); return null; }} \
             public HttpsServer createHttpsServer(InetSocketAddress at, int backlog) {{ \
             return null; }} }}"
        )
    };
    write("src/app/First.java", &provider("First"));
    write("src/app/Second.java", &provider("Second"));
    write(
        "src/app/Main.java",
        "package app; import com.sun.net.httpserver.HttpServer; \
         import com.sun.net.httpserver.spi.HttpServerProvider; public class Main { \
         static final String KEY = \"com.sun.net.httpserver.HttpServerProvider\"; \
         public static void main(String[] args) throws Exception { \
         System.setProperty(KEY, \"app.Second\"); \
         System.out.println(HttpServerProvider.provider().getClass().getName()); \
         System.out.println(HttpServer.create()); } }",
    );
    write(
        "src/app/Listed.java",
        "package app; import com.sun.net.httpserver.HttpServer; public class Listed { \
         public static void main(String[] args) throws Exception { \
         System.out.println(HttpServer.create()); } }",
    );
    write(
        "classes/META-INF/services/com.sun.net.httpserver.spi.HttpServerProvider",
        "app.First\napp.Second\n",
    );
    run_tool(
        work,
        "javac",
        &[
            "-proc:none",
            "-d",
            "classes",
            "src/app/First.java",
            "src/app/Second.java",
            "src/app/Main.java",
            "src/app/Listed.java",
        ],
    );
    for main in ["app.Main", "app.Listed"] {
        let jvm = java_classpath(work, "classes", main);
        assert_eq!(
            compile_and_run_classpath(work, "classes", Some(main)),
            jvm,
            "{main}"
        );
    }

    // A name no service file lists: the JVM makes the class, and here the error says what to add.
    write("src/app/Third.java", &provider("Third"));
    write(
        "src/app/Unlisted.java",
        "package app; import com.sun.net.httpserver.spi.HttpServerProvider; \
         import java.util.ServiceConfigurationError; public class Unlisted { \
         public static void main(String[] args) { \
         System.setProperty(\"com.sun.net.httpserver.HttpServerProvider\", \"app.Third\"); \
         try { System.out.println(HttpServerProvider.provider().getClass().getName()); } \
         catch (ServiceConfigurationError e) { System.out.println(e.getMessage()); } } }",
    );
    for folder in ["classes", "bare"] {
        run_tool(
            work,
            "javac",
            &[
                "-proc:none",
                "-d",
                folder,
                "src/app/Third.java",
                "src/app/Unlisted.java",
            ],
        );
        assert_eq!(java_classpath(work, folder, "app.Unlisted"), "app.Third\n");
        let said = compile_and_run_classpath(work, folder, Some("app.Unlisted"));
        assert!(
            said.contains("app.Third")
                && said.contains("META-INF/services/com.sun.net.httpserver.spi.HttpServerProvider"),
            "{folder}: {said}"
        );
    }
}

/// A jar with a `Main-Class`, a jar it needs, and the same program as a class folder.
fn jar_program(work: &Path) {
    compile_into_cls(
        work,
        &[
            (
                "lib/Dep.java",
                "package lib; public class Dep { public static String name() { return \"dep\"; } }",
            ),
            (
                "app/Main.java",
                "package app; public class Main { public static void main(String[] a) { \
                 System.out.println(lib.Dep.name() + \" \" + a.length); } }",
            ),
        ],
    );
    let dep = fs::read(work.join("cls/lib/Dep.class")).expect("Dep");
    let main = fs::read(work.join("cls/app/Main.class")).expect("Main");
    fs::create_dir(work.join("lib")).expect("lib");
    fs::create_dir(work.join("empty")).expect("empty");
    write_jar(&work.join("lib/dep.jar"), &[("lib/Dep.class", dep)]);
    let manifest = |extra: &str| {
        format!("Manifest-Version: 1.0\r\nMain-Class: app.Main\r\n{extra}\r\n").into_bytes()
    };
    write_jar(
        &work.join("app.jar"),
        &[
            (
                "META-INF/MANIFEST.MF",
                manifest("Class-Path: lib/dep.jar\r\n"),
            ),
            ("app/Main.class", main.clone()),
        ],
    );
    write_jar(&work.join("plain.jar"), &[("app/Main.class", main)]);
}

/// The status and the whole of standard error.
fn refusal(work: &Path, args: &[&str]) -> (Option<i32>, String) {
    let out = brolgac_in(work, args);
    let stderr = String::from_utf8(out.stderr).expect("UTF-8 output");
    (out.status.code(), stderr)
}

/// `dir/*` stands for the jars of a folder, as for `java -cp`, and says so only when it finds
/// none.
#[test]
fn a_class_path_wildcard_takes_every_jar_of_the_folder() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    jar_program(work);
    let jvm = oracle::java()
        .current_dir(work)
        .args(["-cp", "cls/app/..:lib/*", "app.Main"])
        .output()
        .expect("failed to run java");
    // `cls` without its `lib` folder, so that `Dep` can only come from the jar.
    fs::remove_dir_all(work.join("cls/lib")).expect("remove Dep");
    let built = brolgac_in(
        work,
        &["-cp", "cls:lib/*", "--main", "app.Main", "-o", "prog"],
    );
    assert_eq!(String::from_utf8_lossy(&built.stderr), "");
    assert!(built.status.success());
    let ran = Command::new(work.join("prog")).test_output("prog");
    assert_eq!(ran.stdout, jvm.stdout);

    let (status, stderr) = refusal(
        work,
        &[
            "-cp",
            "cls:lib/*:nowhere/*:empty/*",
            "--main",
            "app.Main",
            "-o",
            "prog",
        ],
    );
    assert_eq!(
        stderr,
        "brolgac: nowhere/*: folder 'nowhere' does not exist\n\
         brolgac: empty/*: no .jar files found in 'empty'\n"
    );
    assert_eq!(status, Some(0));
}

/// Class files, folders and jars named without an option build what `-cp` builds, byte for byte,
/// with the standard library.
#[test]
fn named_inputs_build_what_the_class_path_builds() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    jar_program(work);
    let jvm = oracle::java()
        .current_dir(work)
        .args(["-cp", "cls", "app.Main"])
        .output()
        .expect("failed to run java");
    let build = |inputs: &[&str], out: &str| {
        let built = brolgac_in(work, &[inputs, &["-o", out]].concat());
        assert!(
            built.status.success(),
            "{inputs:?}: {}",
            String::from_utf8_lossy(&built.stderr)
        );
        fs::read(work.join(out)).expect("the binary")
    };
    let runs_as_on_the_jvm = |out: &str| {
        let ran = Command::new(work.join(out)).test_output(out);
        assert_eq!(ran.stdout, jvm.stdout, "{out}");
    };
    // A binary records its class path as written, so each pair names the same entries.
    for (name, named, class_path) in [
        (
            "folder",
            &["cls", "--main", "app.Main"][..],
            &["-cp", "cls", "--main", "app.Main"][..],
        ),
        ("jar", &["app.jar"], &["-cp", "app.jar"]),
        (
            "both",
            &["-cp", "plain.jar", "lib/dep.jar", "--main", "app.Main"],
            &["-cp", "plain.jar:lib/dep.jar", "--main", "app.Main"],
        ),
    ] {
        let direct = build(named, &format!("{name}-named"));
        let by_cp = build(class_path, &format!("{name}-cp"));
        assert!(direct == by_cp, "{name}: the two builds differ");
        runs_as_on_the_jvm(&format!("{name}-named"));
    }
    // One class file named alone is the main class; several, or a mix, take `--main`.
    fs::copy(work.join("cls/app/Main.class"), work.join("Main.class")).expect("copy");
    for (name, inputs) in [
        ("one", &["Main.class", "-cp", "lib/dep.jar"][..]),
        (
            "several",
            &[
                "cls/app/Main.class",
                "cls/lib/Dep.class",
                "--main",
                "app.Main",
            ],
        ),
        (
            "mixed",
            &["Main.class", "lib/dep.jar", "--main", "app.Main"],
        ),
    ] {
        build(inputs, name);
        runs_as_on_the_jvm(name);
        for mode in [&["--run"][..], &["--check"]] {
            let out = brolgac_in(work, &[inputs, mode].concat());
            assert!(
                out.status.success(),
                "{inputs:?} {mode:?}: {}",
                String::from_utf8_lossy(&out.stderr)
            );
        }
    }
}

/// The warning about two jars goes to standard error, so a JSON report stays whole.
#[test]
fn differing_jars_of_a_wildcard_warn_and_go_on() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    jar_program(work);
    let dep = fs::read(work.join("cls/lib/Dep.class")).expect("Dep");
    let mut other = dep.clone();
    other.push(0);
    write_jar(&work.join("lib/other.jar"), &[("lib/Dep.class", other)]);
    let warning = "brolgac: lib/*: warning: lib.Dep differs in dep.jar and other.jar; dep.jar \
                   is used.\n";
    let args = ["-cp", "plain.jar:lib/*", "--main", "app.Main"];
    let out = brolgac_in(work, &[&args[..], &["-o", "prog"]].concat());
    assert_eq!(String::from_utf8_lossy(&out.stderr), warning);
    assert!(out.status.success());
    let out = brolgac_in(work, &[&args[..], &["--check", "--format=json"]].concat());
    assert_eq!(String::from_utf8_lossy(&out.stderr), warning);
    serde_json::from_slice::<serde_json::Value>(&out.stdout).expect("a report alone");
    assert!(out.status.success());
}

/// `-jar app.jar` builds what `-cp app.jar` builds, the manifest's `Class-Path` included.
#[test]
fn jar_option_builds_what_the_class_path_builds() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    jar_program(work);
    for args in [
        ["-jar", "app.jar", "-o", "by-jar"],
        ["-o", "by-cp", "-cp", "app.jar"],
    ] {
        let out = brolgac_in(work, &args);
        assert_eq!(
            String::from_utf8_lossy(&out.stderr),
            "brolgac: followed manifest Class-Path entry ./lib/dep.jar\n"
        );
        assert!(out.status.success());
    }
    assert!(
        fs::read(work.join("by-jar")).expect("by-jar")
            == fs::read(work.join("by-cp")).expect("by-cp"),
        "the two builds differ"
    );
    let jvm = oracle::java()
        .current_dir(work)
        .args(["-jar", "app.jar", "one"])
        .output()
        .expect("failed to run java");
    // `brolgac_in` adds its options last, which after `--` would reach the program.
    let ran = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args(["--no-project", "-j4", "-jar", "app.jar", "--stdlib"])
        .arg(stdlib_dir())
        .args(["--run", "--", "one"])
        .output()
        .expect("run compiler");
    assert_eq!(ran.stdout, jvm.stdout);
    let checked = brolgac_in(work, &["--check", "-jar", "app.jar"]);
    assert!(checked.status.success());
    let report = String::from_utf8_lossy(&checked.stdout);
    assert!(report.contains("app.Main.main"), "{report}");
    let named = brolgac_in(
        work,
        &["-jar", "app.jar", "--main", "app.Main", "-o", "named"],
    );
    assert!(named.status.success());
}

/// As for `java -jar`, the manifest's class wins over the project file's `main`, and `--main` over
/// both. With `-cp` the file's `main` stands.
#[test]
fn a_jar_given_to_jar_starts_its_own_main_class_under_a_project_file() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let class = |name: &str| {
        format!(
            "package app; public class {name} {{ public static void main(String[] a) {{ \
             System.out.println(\"{name}\"); }} }}"
        )
    };
    let (main, filed, asked) = (class("Main"), class("Filed"), class("Asked"));
    compile_into_cls(
        work,
        &[
            ("app/Main.java", &main),
            ("app/Filed.java", &filed),
            ("app/Asked.java", &asked),
        ],
    );
    let entry = |name: &str| {
        let bytes = fs::read(work.join("cls").join(name)).expect("a class");
        (name.to_owned(), bytes)
    };
    let mut entries = vec![(
        "META-INF/MANIFEST.MF".to_owned(),
        b"Manifest-Version: 1.0\r\nMain-Class: app.Main\r\n\r\n".to_vec(),
    )];
    entries.extend(["app/Main.class", "app/Filed.class", "app/Asked.class"].map(entry));
    let entries: Vec<(&str, Vec<u8>)> = entries
        .iter()
        .map(|(name, bytes)| (name.as_str(), bytes.clone()))
        .collect();
    write_jar(&work.join("app.jar"), &entries);
    fs::write(
        work.join("brolga.toml"),
        "[program]\nmain = \"app.Filed\"\n",
    )
    .expect("project");

    let build = |args: &[&str]| {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(args)
            .args(["-o", "program", "--stdlib"])
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("run compiler");
        let stderr = String::from_utf8(out.stderr).expect("UTF-8 output");
        assert!(out.status.success(), "{args:?}: {stderr}");
        let ran = Command::new(work.join("program"))
            .output()
            .expect("run the program");
        (stderr, String::from_utf8(ran.stdout).expect("UTF-8 output"))
    };
    let overrides = |main: &str| {
        format!(
            "brolgac: main = \"{main}\" from the command line, brolga.toml says \"app.Filed\"\n\
             brolgac: classpath = [\"app.jar\"] from the command line, brolga.toml does not set it\n"
        )
    };
    assert_eq!(
        build(&["-jar", "app.jar"]),
        (overrides("app.Main"), "Main\n".to_owned())
    );
    assert_eq!(
        build(&["-jar", "app.jar", "--main=app.Asked"]),
        (overrides("app.Asked"), "Asked\n".to_owned())
    );
    assert_eq!(build(&["-cp", "app.jar"]).1, "Filed\n");
}

/// Every key of the project file, set there one way and on the command line another: a build,
/// `--run` and `--check` all follow the command line.
#[test]
fn the_command_line_wins_over_every_key_of_the_project_file() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let program = |name: &str| {
        format!(
            "package app; public class {name} {{
                 static int depth(int n) {{ return n == 100_000 ? n : depth(n + 1) + 1 - 1; }}
                 public static void main(String[] a) {{
                     boolean asserts = false;
                     assert asserts = true;
                     boolean deep = true;
                     try {{ depth(0); }} catch (StackOverflowError e) {{ deep = false; }}
                     System.out.println(\"{name} \" + From.name() + \" assertions=\" + asserts
                         + \" heap=\" + Runtime.getRuntime().maxMemory() + \" deep=\" + deep
                         + \" resource=\" + ({name}.class.getResourceAsStream(\"/d\" + a.length) != null));
                 }}
             }}"
        )
    };
    for folder in ["filed", "asked"] {
        let from = format!(
            "package app; public class From {{ static String name() {{ return \"{folder}\"; }} }}"
        );
        compile_into_cls(
            &work.join(folder),
            &[
                ("app/From.java", &from),
                ("app/Filed.java", &program("Filed")),
                ("app/Asked.java", &program("Asked")),
            ],
        );
        fs::write(work.join(folder).join("cls/d0"), "d").expect("resource");
    }
    let mut jar = vec![(
        "META-INF/MANIFEST.MF",
        b"Manifest-Version: 1.0\r\nMain-Class: app.Asked\r\n\r\n".to_vec(),
    )];
    for name in ["app/Asked.class", "app/From.class", "d0"] {
        let bytes = fs::read(work.join("asked/cls").join(name)).expect("a jar entry");
        jar.push((name, bytes));
    }
    write_jar(&work.join("asked.jar"), &jar);
    fs::write(
        work.join("brolga.toml"),
        "[program]\nmain = \"app.Filed\"\nclasspath = [\"filed/cls\"]\n\
         resources = \"referenced\"\nassertions = false\nmax-heap = \"32m\"\n\
         stack-size = \"256k\"\n",
    )
    .expect("project");

    let run = |mut command: Command, args: &[&str]| {
        let out = command.current_dir(work).args(args).output().expect("run");
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert!(out.status.success(), "{args:?}: {stderr}");
        String::from_utf8(out.stdout).expect("UTF-8 output")
    };
    let brolgac = |args: &[&str]| {
        let mut command = Command::new(env!("CARGO_BIN_EXE_brolgac"));
        command.arg("--stdlib").arg(stdlib_dir());
        command.arg("--runtime").arg(runtime_staticlib());
        run(command, args)
    };
    let built = |args: &[&str]| {
        brolgac(&[args, &["-o", "program"]].concat());
        run(Command::new(work.join("program")), &[])
    };

    let settings = [
        "--resources=all",
        "-ea",
        "--max-heap=64m",
        "--stack-size=64m",
    ];
    let wanted = "Asked asked assertions=true heap=67108864 deep=true resource=true\n";
    let ways: [&[&str]; 3] = [
        &["--main=app.Asked", "-cp", "asked/cls"],
        &["--main=app.Asked", "asked/cls"],
        // The manifest names the main class.
        &["-jar", "asked.jar"],
    ];
    for way in ways {
        let args = [way, &settings].concat();
        assert_eq!(built(&args), wanted, "build {args:?}");
        assert_eq!(
            brolgac(&[&args[..], &["--run"]].concat()),
            wanted,
            "--run {args:?}"
        );
        let checked = brolgac(&[&args[..], &["--check"]].concat());
        assert!(
            checked.contains("reachable from app.Asked.main") && checked.contains("d0"),
            "--check {args:?}: {checked}"
        );
        let json = brolgac(&[&args[..], &["--check", "--format=json"]].concat());
        let report: serde_json::Value = serde_json::from_str(&json).expect("a report");
        let overridden: Vec<&str> = report["project_overrides"]
            .as_array()
            .expect("overrides")
            .iter()
            .map(|entry| entry["setting"].as_str().expect("a key"))
            .collect();
        assert_eq!(
            overridden,
            [
                "main",
                "classpath",
                "resources",
                "assertions",
                "max-heap",
                "stack-size"
            ],
            "{way:?}"
        );
    }

    // A class file named alone is the main class.
    compile_into_cls(
        &work.join("lone"),
        &[(
            "Lone.java",
            "public class Lone { public static void main(String[] a) { \
             System.out.println(\"lone\"); } }",
        )],
    );
    assert_eq!(built(&["lone/cls/Lone.class"]), "lone\n");
    assert_eq!(brolgac(&["lone/cls/Lone.class", "--run"]), "lone\n");
    let checked = brolgac(&["lone/cls/Lone.class", "--check"]);
    assert!(checked.contains("reachable from Lone.main"), "{checked}");
}

/// A label and the manifest entries of one jar, in order, each an entry name and its bytes.
type ManifestVariant = (String, Vec<(&'static str, Vec<u8>)>);

/// The manifest headers the compiler reads, each written every way that might matter: blanks,
/// the case of names, repeats, continuation lines, line ends, sections, odd bytes and the entry's
/// own name.
fn manifest_variants() -> Vec<ManifestVariant> {
    const EXACT: &str = "META-INF/MANIFEST.MF";
    const VERSION: &[u8] = b"Manifest-Version: 1.0\r\n";
    const MAIN: &[u8] = b"Main-Class: Main\r\n";
    let mut all: Vec<ManifestVariant> = Vec::new();
    // Cases whose entries have other names.
    let mut entries: Vec<ManifestVariant> = Vec::new();
    let mut add = |label: String, parts: &[&[u8]]| all.push((label, vec![(EXACT, parts.concat())]));

    // Each attribute in turn, `before` being what the case needs ahead of it.
    let attributes: [(&str, &str, &str, &[u8]); 3] = [
        ("Main-Class", "Main", "Other", b""),
        ("Class-Path", "lib/a.jar", "lib/b.jar", MAIN),
        ("Multi-Release", "true", "false", MAIN),
    ];
    for (name, value, other, before) in attributes {
        let (n, v, w) = (name.as_bytes(), value.as_bytes(), other.as_bytes());
        let line = [n, b": ", v].concat();
        let (upper, lower) = (n.to_ascii_uppercase(), n.to_ascii_lowercase());
        let (head, tail) = v.split_at(2);
        let case = |what: &str| format!("{name}, {what}");
        for (what, start, rest) in [
            ("plain", &b": "[..], &b"\r\n"[..]),
            ("leading blanks", b":    ", b"\r\n"),
            ("leading tab", b": \t", b"\r\n"),
            ("trailing blanks", b": ", b"   \r\n"),
            ("trailing tab", b": ", b"\t\r\n"),
            ("empty continuation", b": ", b"\r\n \r\n"),
            ("continuation with text", b": ", b"\r\n x\r\n"),
            ("non-ASCII after the value", b": ", b"\xc3\xa9\r\n"),
            ("no space", b":", b"\r\n"),
            ("space before the colon", b" : ", b"\r\n"),
        ] {
            add(case(what), &[VERSION, before, n, start, v, rest]);
        }
        add(
            case("upper name"),
            &[VERSION, before, &upper, b": ", v, b"\r\n"],
        );
        add(
            case("lower name"),
            &[VERSION, before, &lower, b": ", v, b"\r\n"],
        );
        let shouted = v.to_ascii_uppercase();
        add(
            case("upper value"),
            &[VERSION, before, n, b": ", &shouted, b"\r\n"],
        );
        for (what, first, second) in [("given twice", v, w), ("given twice, turned", w, v)] {
            add(
                case(what),
                &[
                    VERSION, before, n, b": ", first, b"\r\n", n, b": ", second, b"\r\n",
                ],
            );
        }
        add(
            case("value then empty"),
            &[VERSION, before, &line, b"\r\n", n, b": \r\n"],
        );
        add(case("empty value"), &[VERSION, before, n, b": \r\n"]);
        for (what, end) in [("CRLF", &b"\r\n"[..]), ("LF", b"\n"), ("CR", b"\r")] {
            add(
                case(&format!("continued, {what}")),
                &[VERSION, before, n, b": ", head, end, b" ", tail, end],
            );
            add(
                case(&format!("ended by {what}")),
                &[b"Manifest-Version: 1.0", end, before, &line, end],
            );
        }
        add(
            case("value on the next line"),
            &[VERSION, before, n, b": \r\n ", v, b"\r\n"],
        );
        add(case("no line end"), &[VERSION, before, &line]);
        add(
            case("no line end after CR"),
            &[b"Manifest-Version: 1.0\r", before, &line],
        );
        add(
            case("later section"),
            &[VERSION, before, b"\r\nName: x\r\n", &line, b"\r\n"],
        );
        add(
            case("main then section"),
            &[
                VERSION,
                before,
                &line,
                b"\r\n\r\nName: x\r\n",
                n,
                b": ",
                w,
                b"\r\n",
            ],
        );
        add(
            case("blank line first"),
            &[b"\r\n", VERSION, before, &line, b"\r\n"],
        );
        add(case("no version"), &[before, &line, b"\r\n"]);
        for (what, entry) in [
            ("lower", "meta-inf/manifest.mf"),
            ("mixed", "META-INF/Manifest.mf"),
        ] {
            let manifest = [VERSION, before, &line, b"\r\n"].concat();
            entries.push((case(&format!("{what} entry name")), vec![(entry, manifest)]));
        }
    }

    // Values with a form of their own.
    for value in [
        &b"Ma in"[..],
        b"Main\x0c",
        b"Main\x00",
        b"Main\x0b",
        b"\x0cMain",
        b"\x01Main \x0c ",
        b"Main\xc2\xa0",
        b"Main\xff",
        b"Main.class",
        b"Ma \r\n in",
        b"Ma\r\n  in",
    ] {
        add(
            format!("Main-Class value {}", value.escape_ascii()),
            &[VERSION, b"Main-Class: ", value, b"\r\n"],
        );
    }
    for value in [
        &b"dir"[..],
        b"dir/",
        b"./dir/",
        b"dir/.",
        b"dir/./",
        b"dir//",
        b"dir%2F",
        b"dir/%2E",
        b"d%69r/",
        b"dir/#f",
        b"dir#/",
        b"dir/?q",
        b".",
        b"./",
        b"%2E",
        b"bjar",
        b"bjar/",
        b"dir lib/b.jar",
        b"lib/a.jar\tlib/b.jar",
        b"\tlib/a.jar",
        b"lib/none.jar\x0clib/a.jar",
        b"none.jar\x0blib/a.jar",
        b"lib/sp%20ace.jar",
        b"lib/\xc3\xa9.jar",
        b"lib/%C3%A9.jar",
        b"lib/h%23x.jar",
        b"lib/h#x.jar",
        b"lib/a.jar#f",
        b"lib/a.jar#",
        b"lib/a.jar?q",
        b"lib/q?x.jar",
        b"lib/q%3Fx.jar",
        b"lib/p%25x.jar",
        b"lib%2Fa.jar",
        b"lib/c:d.jar",
        b"lib//a.jar",
        b".//lib/a.jar",
        b"#x lib/a.jar",
    ] {
        add(
            format!("Class-Path value {}", value.escape_ascii()),
            &[VERSION, MAIN, b"Class-Path: ", value, b"\r\n"],
        );
    }

    // `Multi-Release` beside a second writing of itself.
    let flag: &[u8] = b"Multi-Release: true\r\n";
    let split: &[u8] = b"Multi-Release: tr\r\n ue\r\n";
    let off: &[u8] = b"Multi-Release: false\r\n";
    let off_split: &[u8] = b"Multi-Release: fa\r\n lse\r\n";
    for (what, parts) in [
        ("split then plain", &[split, flag][..]),
        ("plain then split", &[flag, split]),
        ("split false then plain", &[off_split, flag]),
        ("plain then split false", &[flag, off_split]),
        (
            "split, plain in a section",
            &[split, b"\r\nName: z\r\n", flag],
        ),
        (
            "false, plain in a section",
            &[off, b"\r\nName: z\r\n", flag],
        ),
        (
            "plain, false in a section",
            &[flag, b"\r\nName: z\r\n", off],
        ),
        ("inside another value", &[b"X: Multi-Release: true\r\n"]),
        (
            "on a continuation line",
            &[b"X: a\r\n Multi-Release: true\r\n"],
        ),
        ("after a continuation", &[b"X: a\r\n b\r\n", flag]),
        ("name split", &[b"Multi-Rel\r\n ease: true\r\n"]),
        ("unfinished continuation", &[flag, b" x"]),
        ("another word", &[b"Multi-Release: truex\r\n"]),
    ] {
        add(
            format!("Multi-Release {what}"),
            &[VERSION, MAIN, &parts.concat()],
        );
    }

    // The grammar: line lengths, malformed lines and sections.
    let long = |length: usize| [b"X: ".to_vec(), vec![b'y'; length - 3]].concat();
    for length in [72, 509, 510, 511, 512, 513, 600, 65535] {
        for (end_name, end) in [("CRLF", &b"\r\n"[..]), ("LF", b"\n"), ("CR", b"\r")] {
            let line = long(length);
            add(
                format!("{length} bytes {end_name}, last"),
                &[VERSION, MAIN, &line, end],
            );
            add(
                format!("{length} bytes {end_name}, first"),
                &[VERSION, &line, end, MAIN],
            );
        }
        let line = long(length);
        add(
            format!("{length} bytes in a section"),
            &[VERSION, MAIN, b"\r\nName: z\r\n", &line, b"\r\n"],
        );
        add(
            format!("{length} bytes as a continuation"),
            &[VERSION, MAIN, b"X: a\r\n ", &line[1..], b"\r\n"],
        );
        add(
            format!("{length} bytes unfinished"),
            &[VERSION, MAIN, &line],
        );
    }
    let name_70 = [vec![b'n'; 70], b": z\r\n".to_vec()].concat();
    let name_71 = [vec![b'n'; 71], b": z\r\n".to_vec()].concat();
    for (what, after) in [
        ("no colon", &b"junk\r\n"[..]),
        ("no space after the colon", b"X:y\r\n"),
        ("empty name", b": y\r\n"),
        ("dot in a name", b"X.y: z\r\n"),
        ("space in a name", b"X y: z\r\n"),
        ("non-ASCII name", b"X\xc3\xa9: z\r\n"),
        ("digits, hyphen and underscore", b"1_-: z\r\n"),
        ("70-byte name", &name_70),
        ("71-byte name", &name_71),
        ("NUL in a value", b"X: a\x00b\r\n"),
        ("non-UTF-8 value", b"X: \xff\r\n"),
        ("blank lines", b"\r\n\r\n\r\n"),
        ("spaces line", b"   \r\n"),
        ("upper NAME", b"\r\nNAME: z\r\n"),
        ("section without Name", b"\r\nX: y\r\n"),
        ("junk in a section", b"\r\nName: z\r\njunk\r\n"),
        ("unfinished junk", b"junk"),
        ("unfinished header", b"X: y"),
        ("unfinished continuation", b" x"),
        ("unfinished junk in a section", b"\r\nName: z\r\njunk"),
        ("final Ctrl-Z", b"\x1a"),
    ] {
        add(what.to_owned(), &[VERSION, MAIN, after]);
    }
    add("continuation first".to_owned(), &[b" x\r\n", VERSION, MAIN]);
    add(
        "byte order mark".to_owned(),
        &[b"\xef\xbb\xbf", VERSION, MAIN],
    );
    add("CR CR".to_owned(), &[b"Manifest-Version: 1.0\r\r", MAIN]);
    add("empty".to_owned(), &[]);
    add("one empty line".to_owned(), &[b"\r\n"]);

    // Two entries for the manifest.
    let main = [VERSION, MAIN].concat();
    let other = [VERSION, b"Main-Class: Other\r\n"].concat();
    let none = VERSION.to_vec();
    let lower = "meta-inf/manifest.mf";
    all.extend(entries);
    for (what, both) in [
        ("exact then lower", [(EXACT, &main), (lower, &other)]),
        ("lower then exact", [(lower, &other), (EXACT, &main)]),
        ("exact without Main-Class", [(EXACT, &none), (lower, &main)]),
    ] {
        let both = both.map(|(name, bytes)| (name, bytes.clone()));
        all.push((format!("two entries, {what}"), both.to_vec()));
    }
    // A broken exact entry is not made good by one of the name in other letters.
    let broken = [VERSION, MAIN, b"junk\r\n"].concat();
    for (what, both) in [
        ("junk exact then lower", [(EXACT, &broken), (lower, &main)]),
        ("lower then junk exact", [(lower, &main), (EXACT, &broken)]),
        ("exact then junk lower", [(EXACT, &main), (lower, &broken)]),
    ] {
        let both = both.map(|(name, bytes)| (name, bytes.clone()));
        all.push((format!("two entries, {what}"), both.to_vec()));
    }

    // A continuation that no line end finishes, after each header and line end.
    for header in [
        "Main-Class: Main",
        "Class-Path: lib/b.jar",
        "Multi-Release: true",
        "X: y",
    ] {
        for (end_name, end) in [("CRLF", "\r\n"), ("LF", "\n"), ("CR", "\r")] {
            for rest in [" x", " ", " .jar", " \tlib/a.jar"] {
                let manifest = [
                    VERSION,
                    MAIN,
                    header.as_bytes(),
                    end.as_bytes(),
                    rest.as_bytes(),
                ];
                all.push((
                    format!("unfinished {rest:?} after {header} {end_name}"),
                    vec![(EXACT, manifest.concat())],
                ));
            }
        }
    }

    // Every control byte beside a `Class-Path` entry.
    for byte in (0..0x20u8)
        .chain([0x7f])
        .filter(|b| !matches!(b, b'\r' | b'\n'))
    {
        for (what, value) in [
            ("after", [&b"lib/a.jar"[..], &[byte]].concat()),
            ("before", [&[byte][..], b"lib/a.jar"].concat()),
        ] {
            let manifest = [VERSION, MAIN, b"Class-Path: ", &value, b"\r\n"];
            all.push((
                format!("Class-Path byte {byte:#x} {what}"),
                vec![(EXACT, manifest.concat())],
            ));
        }
    }
    all.push(("no manifest".to_owned(), Vec::new()));
    all
}

/// Version folders, links to jars, folders with a jar's name and `..` entries: the loader finds the
/// copy of `Dep` that `java` finds, or refuses the jar.
#[test]
fn the_class_path_finds_the_class_that_java_finds() {
    use std::os::unix::fs::symlink;

    use brolgac::classpath::Classpath;

    let tmp = TempDir::new().expect("temp dir");
    let work = &tmp.path().canonicalize().expect("a real temp dir");
    let copy = |name: &str| {
        let source =
            format!("public class Dep {{ public static String name() {{ return \"{name}\"; }} }}");
        compile_into_cls(&work.join("copies").join(name), &[("Dep.java", &source)]);
        fs::read(work.join("copies").join(name).join("cls/Dep.class")).expect("Dep")
    };
    let copies = ["a", "b"].map(|name| (name, copy(name)));
    let (a, b) = (copies[0].1.clone(), copies[1].1.clone());
    compile_into_cls(
        &work.join("main"),
        &[
            (
                "Dep.java",
                "public class Dep { public static String name() { return \"\"; } }",
            ),
            (
                "Main.java",
                "public class Main { public static void main(String[] args) { \
                 System.out.println(Dep.name()); } }",
            ),
        ],
    );
    let main = fs::read(work.join("main/cls/Main.class")).expect("Main");
    let file = |path: &str, bytes: &[u8]| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().expect("below the folder")).expect("folder");
        fs::write(path, bytes).expect("a file");
    };
    let jar = |path: &str, manifest: &str, entries: &[(&str, &[u8])]| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().expect("below the folder")).expect("folder");
        let manifest = format!("Manifest-Version: 1.0\r\nMain-Class: Main\r\n{manifest}");
        let mut all = vec![
            ("META-INF/MANIFEST.MF", manifest.into_bytes()),
            ("Main.class", main.clone()),
        ];
        all.extend(entries.iter().map(|(name, bytes)| (*name, bytes.to_vec())));
        write_jar(&path, &all);
    };
    let link = |target: &str, path: &str| {
        let path = work.join(path);
        fs::create_dir_all(path.parent().expect("below the folder")).expect("folder");
        symlink(target, path).expect("a link");
    };
    // Each case: what is given to `java -jar`, if it starts a jar, and the class path.
    let mut cases: Vec<(String, Option<String>, String)> = Vec::new();
    let mut starts = |label: &str, jar: &str, class_path: &str| {
        cases.push((
            label.to_owned(),
            (!jar.is_empty()).then(|| jar.to_owned()),
            class_path.to_owned(),
        ));
    };

    // Version folders, in a multi-release jar whose base `Dep` is `a`.
    for (index, version) in [
        "0",
        "1",
        "2",
        "3",
        "4",
        "5",
        "6",
        "7",
        "8",
        "9",
        "10",
        "17",
        "24",
        "25",
        "26",
        "08",
        "09",
        "025",
        "+8",
        "+9",
        " 9",
        "9 ",
        "-9",
        "9.0",
        "x",
        "8a",
        "4294967305",
    ]
    .into_iter()
    .enumerate()
    {
        let name = format!("versions/{index}.jar");
        let entry = format!("META-INF/versions/{version}/Dep.class");
        jar(
            &name,
            "Multi-Release: true\r\n",
            &[("Dep.class", &a), (&entry, &b)],
        );
        starts(&format!("version folder {version:?}"), &name, &name);
    }
    for entry in ["META-INF/versions/9", "META-INF/versions"] {
        let name = format!("versions/file-{}.jar", entry.len());
        jar(
            &name,
            "Multi-Release: true\r\n",
            &[("Dep.class", &a), (entry, b"x")],
        );
        starts(&format!("a file for {entry}"), &name, &name);
    }

    // Links: `real` holds `b` beside the jar, `alias` holds `a`.
    jar("real/start.jar", "Class-Path: next.jar\r\n", &[]);
    jar("real/next.jar", "", &[("Dep.class", &b)]);
    jar("alias/next.jar", "", &[("Dep.class", &a)]);
    jar("real/start.bin", "Class-Path: next.jar\r\n", &[]);
    link("../real/start.jar", "alias/start.jar");
    link(
        work.join("real/start.jar").to_str().expect("UTF-8"),
        "alias/absolute.jar",
    );
    link("start.jar", "alias/chain.jar");
    link("../real/start.jar", "middle/one.jar");
    link("../middle/one.jar", "alias/two.jar");
    link("../real/start.bin", "alias/other-name.jar");
    link("nothing.jar", "alias/dangling.jar");
    link("real", "linked-folder");
    for name in [
        "alias/start.jar",
        "alias/absolute.jar",
        "alias/chain.jar",
        "alias/two.jar",
        "alias/other-name.jar",
        "linked-folder/start.jar",
    ] {
        starts(&format!("a link, {name}"), name, name);
    }
    starts(
        "a link that points nowhere",
        "alias/dangling.jar",
        "alias/dangling.jar:real/start.jar",
    );
    jar("outer.jar", "Class-Path: alias/start.jar\r\n", &[]);
    starts("a link a manifest names", "outer.jar", "outer.jar");
    jar(
        "folder-outer.jar",
        "Class-Path: linked-folder/start.jar\r\n",
        &[],
    );
    starts(
        "a linked folder a manifest names",
        "folder-outer.jar",
        "folder-outer.jar",
    );
    starts(
        "a link a manifest names, then its file",
        "",
        "outer.jar:real/start.jar",
    );
    jar("wild/sub/next.jar", "", &[("Dep.class", &a)]);
    jar("real/w.jar", "Class-Path: sub/next.jar\r\n", &[]);
    jar("real/sub/next.jar", "", &[("Dep.class", &b)]);
    link("../real/w.jar", "wild/w.jar");
    starts("a link a wildcard finds", "", "wild/*");

    // A folder with a jar's name among the jars, before a folder that holds `a`.
    file("last/Dep.class", &a);
    for name in ["d.jar", "d.JAR", "d.Jar", ".d.jar", "d.zip"] {
        let folder = format!("named-{name}");
        file(&format!("{folder}/{name}/Dep.class"), &b);
        starts(
            &format!("a folder named {name}"),
            "",
            &format!("real/w.jar:{folder}/*:last"),
        );
        starts(
            &format!("only a folder named {name}"),
            "",
            &format!("{folder}/*:last:outer.jar"),
        );
    }
    file("elsewhere/Dep.class", &b);
    link("../elsewhere", "linked-member/d.jar");
    starts(
        "a linked folder as a member",
        "",
        "linked-member/*:last:outer.jar",
    );
    jar("inner/d.jar/in.jar", "", &[("Dep.class", &b)]);
    starts("a jar in such a folder", "", "inner/*:last:outer.jar");

    // With `Class-Path` or `Multi-Release`, a repeated header makes `java -cp` take a jar's
    // classes from later entries. Such a jar is refused.
    for (index, manifest) in [
        "Class-Path: q\r\nX: 1\r\nX: 2\r\n",
        "Class-Path: q\r\nClass-Path: q\r\n",
        "Multi-Release: true\r\nMulti-Release: true\r\n",
        "class-path: q\r\nX: 1\r\nx: 2\r\n",
        "X: 1\r\nX: 2\r\n\r\nName: z\r\nClass-Path: q\r\n",
        "Class-Path: q\r\n\r\nName: z\r\nX: 1\r\nX: 2\r\n",
        "Class-Path: q\r\n\r\nName: z\r\nX: 1\r\n\r\nName: z\r\nX: 2\r\n",
        "Class-Path: \r\n\r\nName: z\r\nX: 1\r\n\r\nName: y\r\n\r\nName: z\r\nx: 2\r\n",
        "Class-Path: q\r\n\r\nName: zz\r\nX: 1\r\n\r\nName: z\r\n z\r\nX: 2\r\n",
        "Multi-Release: true\r\n\r\nName: z\r\nX: 1\r\n\r\nName: z\r\nX: 2\r\n",
        "Class-Path: q\r\n\r\nName: z\r\nName: a\r\n\r\nName: z\r\nName: b\r\n",
    ]
    .into_iter()
    .enumerate()
    {
        let name = format!("repeated/{index}.jar");
        jar(&name, manifest, &[("Dep.class", &b)]);
        let loaded = Classpath::load(&[work.join(&name), work.join("last")]);
        let said: Vec<_> = loaded.problems.iter().map(ToString::to_string).collect();
        assert!(
            loaded.refused() && said.iter().any(|line| line.contains("repeats a header")),
            "{manifest:?}: {said:?}"
        );
    }

    // A folder named with a fragment is read. A jar named with one is refused, since `java`
    // finds its classes and not its resources.
    file("fragment/dd/Dep.class", &b);
    jar("fragment/next.jar", "", &[("Dep.class", &b)]);
    for (index, written) in [
        "next.jar%23f",
        "dd#f",
        "dd#/",
        "dd/#f",
        "dd/#",
        "dd/.#f",
        "#next.jar",
    ]
    .into_iter()
    .enumerate()
    {
        let name = format!("fragment/{index}.jar");
        jar(&name, &format!("Class-Path: {written}\r\n"), &[]);
        starts(
            &format!("an entry {written:?}"),
            &name,
            &format!("{name}:last"),
        );
    }
    for written in [
        "next.jar#f",
        "next.jar#",
        "next.jar#f/",
        "./next.jar#f",
        "n%65xt.jar#f",
    ] {
        jar(
            "fragment/jar.jar",
            &format!("Class-Path: {written}\r\n"),
            &[],
        );
        let loaded = Classpath::load(&[work.join("fragment/jar.jar")]);
        let said: Vec<_> = loaded.problems.iter().map(ToString::to_string).collect();
        assert!(
            loaded.refused() && said.iter().any(|line| line.contains("with a `#`")),
            "{written}: {said:?}"
        );
    }

    // Sections of different names, or of one name with different headers, repeat nothing.
    jar(
        "sections.jar",
        "Class-Path: q\r\n\r\nName: z\r\nX: 1\r\n\r\nName: y\r\nX: 1\r\n\r\nName: z\r\nY: 1\r\n",
        &[("Dep.class", &b)],
    );
    starts("sections that repeat nothing", "", "sections.jar:last");

    // `..` in an entry is refused, with what to write instead.
    for (written, advice) in [
        ("x/../next.jar", "next.jar"),
        ("x/../sp%20ace.jar", "sp%20ace.jar"),
        ("x/%2e%2E/d%30/", "d%30/"),
        ("x/..", "./"),
        ("x/../", "./"),
    ] {
        jar("advice.jar", &format!("Class-Path: {written}\r\n"), &[]);
        let loaded = Classpath::load(&[work.join("advice.jar")]);
        let said: Vec<_> = loaded.problems.iter().map(ToString::to_string).collect();
        assert!(
            said.iter()
                .any(|line| line.contains(&format!("write it as {advice} in"))),
            "{written}: {said:?}"
        );
    }
    jar("dots/d.jar", "Class-Path: x/../next.jar\r\n", &[]);
    jar("dots/next.jar", "", &[("Dep.class", &b)]);

    for (label, started, class_path) in &cases {
        let java = |args: &[&str]| {
            let out = oracle::java()
                .current_dir(work)
                .args(args)
                .output()
                .expect("failed to run java");
            let printed = String::from_utf8_lossy(&out.stdout).trim().to_owned();
            out.status.success().then_some(printed)
        };
        let found = |entries: &[std::path::PathBuf]| {
            let loaded = Classpath::load(entries);
            if loaded.refused() || !loaded.classes.iter().any(|c| c.name == "Main") {
                return None;
            }
            let dep = loaded.classes.iter().find(|c| c.name == "Dep")?;
            let (name, _) = copies
                .iter()
                .find(|(_, bytes)| *bytes == dep.bytes)
                .expect("one of the copies");
            Some((*name).to_owned())
        };
        let entries: Vec<_> = class_path.split(':').map(|e| work.join(e)).collect();
        assert_eq!(
            found(&entries),
            java(&["-cp", class_path, "Main"]),
            "{label}: -cp {class_path}"
        );
        // A jar `java -jar` cannot open is refused by the command line, not by the loader.
        if let Some(started) = started
            && work.join(started).exists()
        {
            assert_eq!(
                found(&[work.join(started)]),
                java(&["-jar", started]),
                "{label}: -jar {started}"
            );
        }
    }
    let refused = Classpath::load(&[work.join("dots/d.jar")]);
    assert_eq!(
        refused
            .problems
            .iter()
            .map(ToString::to_string)
            .collect::<Vec<_>>(),
        [format!(
            "{}!x/../next.jar: refused: manifest Class-Path entries with `..` are not followed; \
             write it as next.jar in the jar's manifest",
            work.join("dots/d.jar").display()
        )]
    );
}

/// Each variant is read as `java -jar` and `java -cp` read it: the same class starts and the same
/// copy of `Dep` is found, or the jar is refused where `java` fails. Under `-cp` a manifest `java`
/// does not read is refused even where `java` runs the classes without it.
#[test]
fn a_manifest_is_read_as_java_reads_it() {
    use brolgac::classpath::{Classpath, ProblemKind};

    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let app = work.join("app");
    let dep = |name: &str| {
        format!("public class Dep {{ public static String name() {{ return \"{name}\"; }} }}")
    };
    for copy in ["a", "b", "base", "v25"] {
        compile_into_cls(&work.join(copy), &[("Dep.java", &dep(copy))]);
    }
    compile_into_cls(
        &work.join("programs"),
        &[
            ("Dep.java", &dep("unused")),
            (
                "Main.java",
                "public class Main { public static void main(String[] args) { String found; \
                 try { found = Dep.name(); } catch (NoClassDefFoundError e) { found = \"nodep\"; } \
                 System.out.println(\"main \" + found); } }",
            ),
            (
                "Other.java",
                "public class Other { public static void main(String[] args) { \
                 System.out.println(\"other\"); } }",
            ),
        ],
    );
    let class = |folder: &str, name: &str| {
        fs::read(work.join(folder).join("cls").join(name)).expect("a compiled class")
    };
    let copies = ["a", "b", "base", "v25"].map(|copy| (copy, class(copy, "Dep.class")));
    fs::create_dir_all(app.join("lib")).expect("lib");
    fs::create_dir_all(app.join("dir")).expect("dir");
    fs::write(app.join("dir/Dep.class"), &copies[0].1).expect("dir/Dep");
    for (path, copy) in [
        ("lib/a.jar", 0),
        ("lib/b.jar", 1),
        ("bjar", 1),
        ("lib/sp ace.jar", 1),
        ("lib/é.jar", 1),
        ("lib/h#x.jar", 1),
        ("lib/q?x.jar", 1),
        ("lib/p%x.jar", 1),
        ("lib/c:d.jar", 1),
    ] {
        write_jar(&app.join(path), &[("Dep.class", copies[copy].1.clone())]);
    }

    let variants = manifest_variants();
    for (index, (label, manifests)) in variants.iter().enumerate() {
        let mut entries: Vec<(&str, Vec<u8>)> = manifests.clone();
        entries.push(("Main.class", class("programs", "Main.class")));
        entries.push(("Other.class", class("programs", "Other.class")));
        if label.starts_with("Multi-Release") {
            entries.push(("Dep.class", copies[2].1.clone()));
            entries.push(("META-INF/versions/25/Dep.class", copies[3].1.clone()));
        }
        write_jar(&app.join(format!("t{index}.jar")), &entries);
    }

    let java = |args: &[&str]| {
        let out = oracle::java()
            .current_dir(&app)
            .args(args)
            .output()
            .expect("failed to run java");
        let printed = String::from_utf8_lossy(&out.stdout).trim().to_owned();
        out.status.success().then_some(printed)
    };
    // What a build from `loaded` would print when it starts `main`.
    let ours = |loaded: &Classpath, main: &str| {
        let found = |name: &str| loaded.classes.iter().find(|class| class.name == name);
        found(main)?;
        if main == "Other" {
            return Some("other".to_owned());
        }
        let dep = found("Dep").map_or("nodep", |dep| {
            copies
                .iter()
                .find(|(_, bytes)| *bytes == dep.bytes)
                .expect("one of the copies")
                .0
        });
        Some(format!("main {dep}"))
    };
    let differences = |index: usize, label: &str| {
        let name = format!("t{index}.jar");
        let loaded = Classpath::load(&[app.join(&name)]);
        let mut wrong = Vec::new();

        let by_jar = java(&["-jar", &name]);
        let startable = !loaded.refused() && loaded.launch_fault.is_none();
        let main = loaded.main_class.as_deref().filter(|_| startable);
        let built = main.and_then(|main| ours(&loaded, main));
        let declined = loaded.problems.iter().any(|p| {
            matches!(
                p.kind,
                ProblemKind::MalformedManifest { .. } | ProblemKind::ManifestEntryHasFragment
            )
        });
        if built != by_jar && !(built.is_none() && declined) {
            wrong.push(format!("{label}: -jar gives {built:?}, java {by_jar:?}"));
        }

        let by_cp = java(&["-cp", &name, "Main"]);
        let built = (!loaded.refused()).then(|| ours(&loaded, "Main")).flatten();
        if built != by_cp && !(built.is_none() && declined) {
            wrong.push(format!("{label}: -cp gives {built:?}, java {by_cp:?}"));
        }
        wrong
    };
    let numbered: Vec<(usize, &str)> = variants
        .iter()
        .enumerate()
        .map(|(index, (label, _))| (index, label.as_str()))
        .collect();
    let wrong: Vec<String> = std::thread::scope(|scope| {
        let workers: Vec<_> = numbered
            .chunks(numbered.len().div_ceil(8))
            .map(|chunk| {
                let differences = &differences;
                scope.spawn(move || {
                    chunk
                        .iter()
                        .flat_map(|(index, label)| differences(*index, label))
                        .collect::<Vec<_>>()
                })
            })
            .collect();
        workers
            .into_iter()
            .flat_map(|worker| worker.join().expect("a worker finishes"))
            .collect()
    });
    assert!(wrong.is_empty(), "{}", wrong.join("\n"));
}

/// What the loader makes of a manifest is what a build does, by `-jar` and by `-cp`.
#[test]
fn a_build_follows_the_manifest_as_java_does() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(
        &work.join("v25"),
        &[(
            "Dep.java",
            "public class Dep { public static String name() { return \"b\"; } }",
        )],
    );
    compile_into_cls(
        &work.join("base"),
        &[
            (
                "Dep.java",
                "public class Dep { public static String name() { return \"a\"; } }",
            ),
            (
                "Main.java",
                "public class Main { public static void main(String[] args) { \
                 System.out.println(Dep.name()); } }",
            ),
            (
                "Other.java",
                "public class Other { public static void main(String[] args) { \
                 System.out.println(\"other\"); } }",
            ),
        ],
    );
    let class = |folder: &str, name: &str| {
        fs::read(work.join(folder).join("cls").join(name)).expect("a compiled class")
    };
    let (a, b) = (class("base", "Dep.class"), class("v25", "Dep.class"));
    fs::create_dir(work.join("b")).expect("b");
    fs::write(work.join("b/Dep.class"), &b).expect("b/Dep");
    fs::create_dir(work.join("lib")).expect("lib");
    write_jar(&work.join("lib/a.jar"), &[("Dep.class", a.clone())]);
    let jar = |name: &str, entry: &str, manifest: &str, dep: bool| {
        let mut entries = vec![
            (entry, manifest.as_bytes().to_vec()),
            ("Main.class", class("base", "Main.class")),
            ("Other.class", class("base", "Other.class")),
        ];
        if dep {
            entries.push(("Dep.class", a.clone()));
            entries.push(("META-INF/versions/25/Dep.class", b.clone()));
        }
        write_jar(&work.join(name), &entries);
    };
    let entry = "META-INF/MANIFEST.MF";
    let main = "Manifest-Version: 1.0\r\nMain-Class: Main\r\n";
    jar(
        "dir.jar",
        entry,
        &format!("{main}Class-Path: b lib/a.jar\r\n"),
        false,
    );
    jar(
        "slash.jar",
        entry,
        &format!("{main}Class-Path: b/ lib/a.jar\r\n"),
        false,
    );
    jar(
        "blank.jar",
        entry,
        &format!("{main}Multi-Release: true \r\n"),
        true,
    );
    jar(
        "unended.jar",
        entry,
        &format!("{main}Main-Class: Other"),
        true,
    );
    jar(
        "cr.jar",
        entry,
        "Manifest-Version: 1.0\rMain-Class: Main\r",
        true,
    );

    let brolgac = |args: &[&str]| {
        Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(["--no-project", "--run", "--stdlib"])
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .args(args)
            .output()
            .expect("run compiler")
    };
    for (name, printed) in [
        ("dir.jar", "a\n"),
        ("slash.jar", "b\n"),
        ("blank.jar", "a\n"),
        ("unended.jar", "a\n"),
        ("cr.jar", "a\n"),
    ] {
        let jvm = oracle::java()
            .current_dir(work)
            .args(["-jar", name])
            .output()
            .expect("failed to run java");
        assert_eq!(String::from_utf8_lossy(&jvm.stdout), printed, "{name}");
        for args in [&["-jar", name][..], &["-cp", name]] {
            let out = brolgac(args);
            assert_eq!(String::from_utf8_lossy(&out.stdout), printed, "{args:?}");
        }
    }

    // What only `-jar` refuses.
    jar("lower.jar", "meta-inf/manifest.mf", main, true);
    jar("tail.jar", entry, &format!("{main}junk"), true);
    jar(
        "longtail.jar",
        entry,
        &format!("{main}X: {}", "y".repeat(600)),
        true,
    );
    for (name, fault) in [
        (
            "longtail.jar",
            "its manifest's last line is 512 bytes or more without a newline; fold the value and \
             end the line",
        ),
        (
            "lower.jar",
            "its manifest entry has to be named exactly META-INF/MANIFEST.MF",
        ),
        (
            "tail.jar",
            "its manifest's last line ends without a newline and is no header",
        ),
    ] {
        assert_eq!(
            refusal(work, &["-jar", name]),
            (
                Some(2),
                format!(
                    "brolgac: {name}: `java -jar` cannot start it: {fault}. Pass it with -cp and \
                     name the class:\n  brolgac -cp {name} --main=<class>\n"
                )
            )
        );
        assert_eq!(brolgac(&["-cp", name]).stdout, b"a\n", "{name}");
    }

    // A manifest `java` does not read.
    jar(
        "bare.jar",
        entry,
        "Manifest-Version: 1.0\r\nMain-Class:Main\r\n",
        true,
    );
    jar(
        "long.jar",
        entry,
        &format!("{main}X: {}\r\n", "y".repeat(600)),
        true,
    );
    for (name, fault) in [
        (
            "bare.jar",
            "line 2 is not a `Name: value` header, with a space after the colon",
        ),
        ("long.jar", "line 3 is 512 bytes or more"),
    ] {
        for option in ["-jar", "-cp"] {
            let (status, stderr) = refusal(work, &[option, name, "--main=Main"]);
            assert_eq!(status, Some(1), "{stderr}");
            assert_eq!(
                stderr,
                format!(
                    "brolgac: {name}!META-INF/MANIFEST.MF: refused: manifest can be read in two ways, so \
                     brolgac refuses it: {fault}\n"
                ),
                "{option}"
            );
        }
    }
}

/// A path that `-cp` cannot hold is given advice in place of a command.
#[test]
fn a_path_no_class_path_can_hold_gets_no_command() {
    use std::{ffi::OsStr, os::unix::ffi::OsStrExt as _};

    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    jar_program(work);
    fs::copy(work.join("app.jar"), work.join("a:b.jar")).expect("a jar with a colon");
    let advice = |path: &str| {
        format!(
            "brolgac: -jar and -cp cannot be combined, because `java -jar` ignores -cp. Put the \
             jar on the class path and name the class. -cp cannot name {path}: rename it, or \
             link to it by a name in UTF-8 without a ':'.\n"
        )
    };
    assert_eq!(
        refusal(work, &["-jar", "a:b.jar", "-cp", "lib/*"]),
        (Some(2), advice("a:b.jar"))
    );
    let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args(["--no-project", "-jar", "app.jar", "-cp"])
        .arg(OsStr::from_bytes(b"bad\xff.jar"))
        .output()
        .expect("run compiler");
    assert_eq!(
        String::from_utf8_lossy(&out.stderr),
        advice("bad\u{fffd}.jar")
    );
}

/// Each way a jar can be broken is said in the compiler's own words.
#[test]
fn a_broken_jar_is_refused_in_our_own_words() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    write_jar(
        &work.join("good.jar"),
        &[
            ("META-INF/MANIFEST.MF", b"Main-Class: Main\r\n".to_vec()),
            ("Main.class", vec![7; 400]),
        ],
    );
    let good = fs::read(work.join("good.jar")).expect("good.jar");
    let find = |mark: &[u8], nth: usize| {
        good.windows(mark.len())
            .enumerate()
            .filter(|(_, window)| *window == mark)
            .nth(nth)
            .expect("the record")
            .0
    };
    // The second entry's header at its data, and in the directory.
    let (local, central) = (find(b"PK\x03\x04", 1), find(b"PK\x01\x02", 1));
    let patched = |changes: &[(usize, u8)]| {
        let mut bytes = good.clone();
        for &(at, byte) in changes {
            bytes[at] = byte;
        }
        bytes
    };
    let manifest_data = find(b"Main-Class", 0);
    let cut_short = "refused: cannot be read as a jar: the archive is cut short or damaged; get a fresh copy of it, or build it again";
    let cases: [(&str, Vec<u8>, &str); 10] = [
        ("end.jar", good[..good.len() - 12].to_vec(), cut_short),
        ("half.jar", good[..good.len() / 2].to_vec(), cut_short),
        ("start.jar", good[..3].to_vec(), cut_short),
        (
            "empty.jar",
            Vec::new(),
            "refused: cannot be read as a jar: the file is empty; get a fresh copy of it, or build it again",
        ),
        (
            "text.jar",
            b"not a jar\n".to_vec(),
            "refused: cannot be read as a jar: it is not a zip archive; get a fresh copy of it, or build it again",
        ),
        (
            "manifest.jar",
            patched(&[(manifest_data, b'm')]),
            "!META-INF/MANIFEST.MF: refused: cannot be read as a jar: its data is damaged; get a fresh copy of it, or build it again",
        ),
        (
            "header.jar",
            patched(&[(local, 0)]),
            "!Main.class: refused: cannot be read as a jar: its data is damaged; get a fresh copy of it, or build it again",
        ),
        ("directory.jar", patched(&[(central, 0)]), cut_short),
        (
            "encrypted.jar",
            patched(&[(local + 6, 1), (central + 8, 1)]),
            "!Main.class: refused: entry is encrypted; build the jar again without encryption, with \
             stored or deflated entries",
        ),
        (
            "method.jar",
            patched(&[(local + 8, 99), (central + 10, 99)]),
            "!Main.class: refused: compression method 99 is not supported; build the jar again with \
             stored or deflated entries",
        ),
    ];
    for (name, bytes, said) in cases {
        fs::write(work.join(name), bytes).expect("a broken jar");
        let separator = if said.starts_with('!') { "" } else { ": " };
        assert_eq!(
            refusal(work, &["-jar", name]),
            (Some(1), format!("brolgac: {name}{separator}{said}\n"))
        );
    }
}

/// A check of one class file looks at every method, and the file is the main class beside `-cp`
/// too.
#[test]
fn one_class_file_is_checked_whole_and_starts_beside_a_class_path() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(
        work,
        &[
            (
                "Dep.java",
                "public class Dep { public static void unused() {} }",
            ),
            (
                "Start.java",
                "public class Start { public static void main(String[] args) { \
                 System.out.println(\"start\"); } }",
            ),
            (
                "Filed.java",
                "public class Filed { public static void main(String[] args) { \
                 System.out.println(\"filed\"); } }",
            ),
        ],
    );
    let checked = brolgac_in(work, &["--check", "cls/Dep.class"]);
    let report = String::from_utf8_lossy(&checked.stdout);
    assert!(
        checked.status.success() && report.contains("Program methods: 2/2 clean"),
        "{report}{}",
        String::from_utf8_lossy(&checked.stderr)
    );

    fs::write(work.join("brolga.toml"), "[program]\nmain = \"Filed\"\n").expect("project");
    let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args(["cls/Start.class", "-cp", "cls", "--run", "--stdlib"])
        .arg(stdlib_dir())
        .arg("--runtime")
        .arg(runtime_staticlib())
        .output()
        .expect("run compiler");
    assert_eq!(
        String::from_utf8_lossy(&out.stdout),
        "start\n",
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
}

/// Of two class files that declare one name, the first is used.
#[test]
fn the_first_of_two_named_class_files_of_one_name_is_used() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    for copy in ["one", "two"] {
        let dep =
            format!("public class Dep {{ public static String name() {{ return \"{copy}\"; }} }}");
        let main = "public class Main { public static void main(String[] args) { \
                    System.out.println(Dep.name()); } }";
        compile_into_cls(&work.join(copy), &[("Dep.java", &dep), ("Main.java", main)]);
    }
    for (order, printed) in [(["one", "two"], "one\n"), (["two", "one"], "two\n")] {
        let [first, second] = order.map(|copy| format!("{copy}/cls/Dep.class"));
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work)
            .args(["--no-project", &first, &second, "one/cls/Main.class"])
            .args(["--main=Main", "--run", "--stdlib"])
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("run compiler");
        assert_eq!(String::from_utf8_lossy(&out.stdout), printed);
    }
}

#[test]
fn jar_option_refusals_say_what_to_write() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    jar_program(work);
    let no_main = |main: &str| {
        format!(
            "brolgac: plain.jar has no Main-Class line in its manifest, so -jar cannot start it \
             (`java -jar` says \"no main manifest attribute\"). Pass it with -cp and name the \
             class:\n  brolgac -cp plain.jar {main}\n"
        )
    };
    let both = |class_path: &str| {
        format!(
            "brolgac: -jar and -cp cannot be combined, because `java -jar` ignores -cp. Put the \
             jar on the class path and name the class:\n  brolgac -cp {class_path} \
             --main=app.Main\n"
        )
    };
    let inputs = "brolgac: -jar takes the whole program from the jar, so it cannot be combined \
                  with class files or folders. Arguments for the program go after `--`, with \
                  --run\n";
    let cases: &[(&[&str], String)] = &[
        (&["-jar", "plain.jar"], no_main("--main=<class>")),
        (
            &["-jar", "plain.jar", "--main=app/Main"],
            no_main("--main=app.Main"),
        ),
        (&["--check", "-jar", "plain.jar"], no_main("--main=<class>")),
        (
            &["-jar", "app.jar", "-cp", "lib/*"],
            both("'app.jar:lib/*'"),
        ),
        (
            &["-cp", "cls", "-jar", "app.jar", "--check"],
            both("app.jar:cls"),
        ),
        (&["-jar", "app.jar", "cls"], inputs.to_owned()),
        (
            &["-jar", "cls"],
            "brolgac: -jar takes a jar file, and cls is a folder. Pass it with -cp and name the \
             class:\n  brolgac -cp cls --main=<class>\n"
                .to_owned(),
        ),
        (
            &["-jar", "cls/app/Main.class"],
            "brolgac: -jar takes a jar file, and cls/app/Main.class is a class file. Pass its \
             folder with -cp and name the class:\n  brolgac -cp <folder> --main=<class>\n"
                .to_owned(),
        ),
        (
            &["-jar", "gone.jar"],
            "brolgac: cannot read the jar gone.jar: No such file or directory (os error 2)\n"
                .to_owned(),
        ),
    ];
    for (args, expected) in cases {
        assert_eq!(refusal(work, args), (Some(2), expected.clone()), "{args:?}");
    }
    // What the argument reader refuses comes with the usage text.
    for (args, expected) in [
        (
            &["-jar", "app.jar", "-jar", "app.jar"][..],
            "brolgac: `-jar` is given more than once",
        ),
        (&["-jar"], "brolgac: `-jar` needs a value"),
        (&["-jarapp.jar"], "brolgac: unknown option `-jarapp.jar`"),
        (&["-jobs"], "brolgac: unknown option `-jobs`"),
    ] {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .args(args)
            .output()
            .expect("run compiler");
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(stderr.lines().next(), Some(expected), "{args:?}");
        assert_eq!(out.status.code(), Some(2), "{args:?}");
    }
}

/// Each kind of finding a forgotten jar causes names the class and says to add it to `-cp`.
#[test]
fn a_forgotten_jar_is_named_by_every_finding_it_causes() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(
        work,
        &[
            (
                "lib/Dep.java",
                "package lib; public class Dep { public static int count; \
                 public Dep(int a) {} public static void name() {} }",
            ),
            ("lib/Base.java", "package lib; public class Base {}"),
            (
                "lib/Face.java",
                "package lib; public interface Face { default void d() {} }",
            ),
            (
                "app/Sub.java",
                "package app; public class Sub extends lib.Base {}",
            ),
            (
                "app/Impl.java",
                "package app; public class Impl implements lib.Face {}",
            ),
            (
                "app/Main.java",
                "package app;\nimport lib.*;\npublic class Main {\n\
                 static void call() { Dep.name(); }\n\
                 static void field() { Dep.count = 1; }\n\
                 static void make() { new Dep(3); }\n\
                 static void constant() { System.out.println(Dep.class); }\n\
                 static void sup() { new Sub(); }\n\
                 static void impl() { new Impl(); }\n\
                 public static void main(String[] a) { call(); field(); make(); constant(); \
                 sup(); impl(); } }",
            ),
        ],
    );
    fs::remove_dir_all(work.join("cls/lib")).expect("forget the library");
    let finding = |name: &str, place: &str, message: &str, class: &str| {
        format!(
            "error[{name}:MissingDependency]: app.Main.{place}: {message}\n  \
             Add the jar or folder containing {class} to -cp.\n  \
             More: brolgac --explain {name}:MissingDependency\n"
        )
    };
    let expected = [
        finding(
            "UnresolvedMethod",
            "call, line 4",
            "class lib.Dep was not found (called Dep.name())",
            "lib.Dep",
        ),
        finding(
            "UnresolvedClass",
            "constant, line 7",
            "class lib.Dep was not found",
            "lib.Dep",
        ),
        finding(
            "UnresolvedField",
            "field, line 5",
            "class lib.Dep was not found (used Dep.count)",
            "lib.Dep",
        ),
        finding(
            "MissingSupertype",
            "impl, line 9",
            "class lib.Face was not found (interface of app.Impl)",
            "lib.Face",
        ),
        finding(
            "UnresolvedClass",
            "make, line 6",
            "class lib.Dep was not found",
            "lib.Dep",
        ),
        finding(
            "UnresolvedMethod",
            "make, line 6",
            "class lib.Dep was not found (called new Dep(int))",
            "lib.Dep",
        ),
        finding(
            "MissingSupertype",
            "sup, line 8",
            "class lib.Base was not found (superclass of app.Sub)",
            "lib.Base",
        ),
    ]
    .concat()
        + "brolgac: --check in place of -o lists everything in the program that does not \
           compile\n";
    assert_eq!(
        refusal(work, &["-cp", "cls", "--main", "app.Main", "-o", "prog"]),
        (Some(3), expected)
    );
}

/// A folder, or a jar's folder entry, with a class's name is refused, since `java` takes it for
/// the class. With a resource's name it is no resource, and a program that asks for it is warned.
#[test]
fn a_folder_with_a_files_name_is_refused_for_a_class_and_no_resource() {
    use brolgac::classpath::Classpath;

    let tmp = TempDir::new().expect("temp dir");
    let work = &tmp.path().canonicalize().expect("a real temp dir");
    compile_into_cls(
        work,
        &[
            ("Dep.java", "public class Dep {}"),
            (
                "Main.java",
                "public class Main { public static void main(String[] args) throws Exception { \
                 var in = Main.class.getResourceAsStream(\"/r.txt\"); System.out.println(in == null ? \
                 \"none\" : new String(in.readAllBytes())); } }",
            ),
        ],
    );
    let dep = fs::read(work.join("cls/Dep.class")).expect("Dep");
    let jar = |name: &str, entries: &[(&str, &[u8])]| {
        let entries: Vec<_> = entries.iter().map(|(n, b)| (*n, b.to_vec())).collect();
        write_jar(&work.join(name), &entries);
        work.join(name)
    };
    let later = jar("later.jar", &[("Dep.class", &dep), ("r.txt", b"later")]);
    let said = |loaded: &Classpath| -> String {
        let lines: Vec<_> = loaded.problems.iter().map(ToString::to_string).collect();
        lines.join("\n")
    };

    // A class: refused, with or without bytes in the entry, and in a class folder.
    for (name, bytes) in [("empty.jar", &[][..]), ("full.jar", &dep)] {
        let first = jar(name, &[("Dep.class/", bytes)]);
        let loaded = Classpath::load(&[first, later.clone()]);
        assert!(loaded.refused(), "{name}");
        assert!(
            said(&loaded).contains("folder with a class file's name"),
            "{name}"
        );
    }
    fs::create_dir_all(work.join("folder/p/Dep.class")).expect("folder");
    let loaded = Classpath::load(&[work.join("folder")]);
    assert!(
        said(&loaded).contains("p/Dep.class: refused"),
        "{}",
        said(&loaded)
    );
    // A name that is no class's, and a folder entry beside its file, change nothing.
    fs::create_dir_all(work.join("other/.class")).expect("folder");
    fs::create_dir_all(work.join("other/a.b/Dep.class")).expect("folder");
    let both = jar("both.jar", &[("Dep.class/", b""), ("Dep.class", &dep)]);
    let loaded = Classpath::load(&[work.join("other"), both]);
    assert!(loaded.problems.is_empty(), "{}", said(&loaded));

    // A resource.
    jar("entry.jar", &[("r.txt/", b"inside")]);
    jar("beside.jar", &[("r.txt/", b""), ("r.txt", b"file")]);
    fs::create_dir_all(work.join("listed/r.txt/item")).expect("folder");
    fs::create_dir_all(work.join("unasked/META-INF/LICENSE")).expect("folder");
    jar("license.jar", &[("META-INF/LICENSE", b"text")]);
    let warned = |folder: &str, here: &str| {
        format!(
            "{folder}: warning: `java` finds this folder as resource \"r.txt\"; a folder is no \
             resource in the compiled program, so {here}"
        )
    };
    for (class_path, printed, warning) in [
        (
            "entry.jar:later.jar",
            "later",
            Some(("entry.jar!r.txt/", "later.jar!r.txt is used")),
        ),
        (
            "entry.jar",
            "none",
            Some(("entry.jar!r.txt/", "nothing is found")),
        ),
        (
            "listed:later.jar",
            "later",
            Some(("listed/r.txt", "later.jar!r.txt is used")),
        ),
        ("listed", "none", Some(("listed/r.txt", "nothing is found"))),
        ("later.jar:entry.jar:listed", "later", None),
        ("beside.jar:later.jar", "file", None),
        ("unasked:license.jar:later.jar", "later", None),
    ] {
        let class_path = format!("cls:{class_path}");
        let out = brolgac_in(work, &["-cp", &class_path, "--main=Main", "--run"]);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert!(out.status.success(), "{class_path}: {stderr}");
        assert_eq!(
            String::from_utf8_lossy(&out.stdout).trim(),
            printed,
            "{class_path}"
        );
        match warning {
            Some((folder, here)) => {
                assert!(
                    stderr.contains(&warned(folder, here)),
                    "{class_path}: {stderr}"
                );
                assert!(
                    !stderr.contains("not on the class path"),
                    "{class_path}: {stderr}"
                );
            }
            None => assert!(!stderr.contains("warning"), "{class_path}: {stderr}"),
        }
    }
}

/// A class folder is read through its links. A link to a folder that holds it is named and left
/// alone, and what cannot be listed or resolved stops the build.
#[test]
fn a_class_folder_that_cannot_be_read_whole_says_so() {
    use std::os::unix::fs::{PermissionsExt as _, symlink};

    use brolgac::classpath::Classpath;

    let tmp = TempDir::new().expect("temp dir");
    let work = &tmp.path().canonicalize().expect("a real temp dir");
    compile_into_cls(work, &[("Dep.java", "public class Dep {}")]);
    let dep = fs::read(work.join("cls/Dep.class")).expect("Dep");
    let said = |loaded: &Classpath| -> Vec<String> {
        let lines = loaded.problems.iter().map(ToString::to_string);
        lines.collect()
    };

    let linked = work.join("linked");
    fs::create_dir_all(linked.join("real")).expect("folder");
    fs::write(linked.join("real/Dep.class"), &dep).expect("Dep");
    symlink("real", linked.join("alias")).expect("a link");
    symlink(".", linked.join("itself")).expect("a link");
    symlink("nothing", linked.join("dangling")).expect("a link");
    let loaded = Classpath::load(std::slice::from_ref(&linked));
    let shown = linked.display();
    assert_eq!(
        said(&loaded),
        [format!(
            "{shown}!itself: warning: symbolic link to '{shown}', a folder that holds it; not \
             followed"
        )]
    );
    assert!(!loaded.refused());
    let names: Vec<_> = loaded.classes.iter().map(|c| c.name.as_str()).collect();
    assert_eq!(names, ["alias/Dep", "real/Dep"]);

    // A link to itself cannot be resolved.
    fs::create_dir_all(work.join("circle")).expect("folder");
    symlink("self", work.join("circle/self")).expect("a link");
    let loaded = Classpath::load(&[work.join("circle")]);
    assert!(loaded.refused());
    let lines = said(&loaded).join("\n");
    assert!(
        lines.contains("circle/self: refused: cannot be read: "),
        "{lines}"
    );

    // What permissions hide, from a user they apply to.
    let closed = work.join("closed/p");
    fs::create_dir_all(&closed).expect("folder");
    fs::write(closed.join("Dep.class"), &dep).expect("Dep");
    let mode = |mode| {
        fs::set_permissions(&closed, fs::Permissions::from_mode(mode)).expect("permissions");
    };
    for bits in [0o111, 0o000, 0o666] {
        mode(bits);
        let denied =
            fs::read_dir(&closed).is_err() || fs::metadata(closed.join("Dep.class")).is_err();
        let loaded = Classpath::load(&[work.join("closed")]);
        mode(0o755);
        if denied {
            let lines = said(&loaded).join("\n");
            assert!(loaded.refused(), "{bits:o}: {lines}");
            // The folder that cannot be listed, or the file in it that cannot be reached.
            let named = lines.contains("closed/p") || lines.contains("closed!p/");
            assert!(named, "{bits:o}: {lines}");
            assert!(lines.contains("Permission denied"), "{bits:o}: {lines}");
        }
    }

    // Linked paths and folders count toward the limit on entries.
    let many = work.join("many");
    fs::create_dir_all(many.join("real/sub")).expect("folder");
    fs::write(many.join("real/sub/Dep.class"), &dep).expect("Dep");
    symlink("real", many.join("alias")).expect("a link");
    let limits = |max_entries| brolgac::classpath::Limits {
        max_entries,
        ..Default::default()
    };
    let loaded = Classpath::load_with_limits(std::slice::from_ref(&many), limits(6));
    assert!(loaded.problems.is_empty(), "{:?}", said(&loaded));
    for entries in [1, 3, 5] {
        let loaded = Classpath::load_with_limits(std::slice::from_ref(&many), limits(entries));
        assert_eq!(
            said(&loaded),
            [format!(
                "{}: refused: contains more than {entries} entries, counting linked paths",
                many.display()
            )]
        );
    }
    let loaded = Classpath::load_with_limits(&[many.clone(), many.join("real")], limits(6));
    assert!(
        said(&loaded)
            .join("\n")
            .contains("contains more than 6 entries")
    );
}

/// A resource that two jars of a wildcard entry hold differently is warned about when the program
/// asks for it.
#[test]
fn a_resource_that_a_wildcards_order_decides_is_warned_about() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    compile_into_cls(
        work,
        &[(
            "Main.java",
            "public class Main { public static void main(String[] args) throws Exception { \
             System.out.println(new String(Main.class.getResourceAsStream(\"/r.txt\")\
             .readAllBytes())); } }",
        )],
    );
    let jar = |name: &str, entries: &[(&str, &[u8])]| {
        let entries: Vec<_> = entries.iter().map(|(n, b)| (*n, b.to_vec())).collect();
        let path = work.join(name);
        fs::create_dir_all(path.parent().expect("below the folder")).expect("folder");
        write_jar(&path, &entries);
    };
    for (folder, second) in [("differ", "b"), ("same", "a")] {
        for (name, text) in [("a", "a"), ("b", second)] {
            jar(
                &format!("{folder}/{name}.jar"),
                &[
                    ("r.txt", text.as_bytes()),
                    ("other.txt", name.as_bytes()),
                    ("META-INF/NOTICE", name.as_bytes()),
                ],
            );
        }
    }
    let warning = "differ/*: warning: r.txt differs in a.jar and b.jar; a.jar is used.";
    for (class_path, args, warned) in [
        ("cls:differ/*", &[][..], true),
        ("cls:differ/*", &["--resources=all"][..], true),
        ("cls:same/*", &[][..], false),
        // The order is the user's.
        ("cls:differ/a.jar:differ/b.jar", &[][..], false),
    ] {
        let mut all = vec!["-cp", class_path, "--main=Main", "--run"];
        all.splice(0..0, args.iter().copied());
        let out = brolgac_in(work, &all);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert!(out.status.success(), "{stderr}");
        assert_eq!(String::from_utf8_lossy(&out.stdout), "a\n");
        assert_eq!(
            stderr.contains(warning),
            warned,
            "{class_path} {args:?}: {stderr}"
        );
        // `other.txt` differs too, and is asked for only with every resource embedded.
        let other = stderr.contains("other.txt differs");
        assert_eq!(
            other,
            class_path == "cls:differ/*" && !args.is_empty(),
            "{stderr}"
        );
        assert!(!stderr.contains("NOTICE differs"), "{stderr}");
    }
}
