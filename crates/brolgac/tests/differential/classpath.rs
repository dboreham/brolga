//! Class path search, jars, resources, bundles and service providers.

use std::{fs, path::Path, process::Command};

use tempfile::TempDir;

use super::common::{
    assert_fixture_parity_all_modes, compile_and_run_classpath, compile_classpath, fixtures_dir,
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
                stderr.contains("g.jar!X.class: refused: not a readable class file"),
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

/// A class file newer than Java 25 is refused in the JVM's words by a build, a run and a check,
/// which name every such class at once. That holds for a version the parser reads (70) and one
/// it does not (99), and for a class the program never reaches.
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
            for expected in [jvm_words, unused, advice] {
                assert!(stderr.contains(expected), "{inputs:?} {mode:?}: {stderr}");
            }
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
    // Explanation example: supplying `dyn/Dyn.class` from both `dyn-classes` and `dup` causes this finding.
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
             System.out.println(\"ran\");\n    }\n}\n",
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
    // Two class files that define one class stop a check with a finding.
    fs::create_dir_all(work.join("dup")).expect("dup folder");
    fs::copy(
        work.join("dyn-classes/dyn/Dyn.class"),
        work.join("dup/Dyn.class"),
    )
    .expect("copy class");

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
            &["ReservedPackage", "ReservedPackage", "NewerClassFile"],
        ),
        (
            &["-cp", "classes", "--main", "app.Main", "--check"],
            1,
            &["ReservedPackage", "ReservedPackage", "NewerClassFile"],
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
                "dup/Dyn.class",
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
