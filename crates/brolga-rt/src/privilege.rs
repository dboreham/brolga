//! Whether the process runs with privileges its user did not start it with, and the one way the
//! runtime reads its own environment variables.
//!
//! Linux reports privilege through `AT_SECURE` in its auxiliary vector. macOS reports set-ID
//! history through `issetugid`, and unequal real and effective IDs also mark a privileged process.
//! The runtime's own variables (`BROLGA_*`, `JRT_*` and `JAVA_TOOL_OPTIONS`) change limits and
//! collector behaviour, so a privileged process does not read them. Every such read goes through
//! [`own_variable`].

use std::ffi::OsString;

/// Whether the platform reports elevated or changed process privileges.
pub fn is_privileged() -> bool {
    #[cfg(test)]
    if let Some(faked) = faked::get() {
        return faked;
    }
    secure_exec()
}

#[cfg(not(miri))]
fn secure_exec() -> bool {
    // The platform answers whether the process has acquired elevated privileges.
    crate::platform::is_privileged()
}

/// Miri cannot inspect OS privilege state, and a process it runs is never set-user-ID.
#[cfg(miri)]
fn secure_exec() -> bool {
    false
}

/// The value of one of the runtime's own variables, or `None` when it is unset or the process is
/// privileged.
pub fn own_variable(name: &str) -> Option<OsString> {
    if is_privileged() {
        return None;
    }
    std::env::var_os(name)
}

/// Removes the variables that let the caller name a file for the C library to read. Apple's library
/// ignores them only when `issetugid` is set, which misses a program that a set-user-ID wrapper
/// starts and a set-group-ID program whose caller is in the group.
///
/// `setlocale` reads locale files from the folder in `PATH_LOCALE`. `localtime_r` reads the file that
/// `TZ` names when that is a path. A zone's name stays, since the zone is the caller's choice.
///
/// # Safety
/// Nothing else may touch the environment at the same time.
#[cfg(target_os = "macos")]
pub(crate) unsafe fn remove_the_callers_files() {
    use std::os::unix::ffi::OsStrExt;

    // SAFETY: The caller's promise.
    unsafe { std::env::remove_var("PATH_LOCALE") };
    if let Some(zone) = std::env::var_os("TZ") {
        let zone = zone.as_bytes();
        let zone = zone.strip_prefix(b":").unwrap_or(zone);
        if zone.starts_with(b"/") || zone.split(|&byte| byte == b'/').any(|part| part == b"..") {
            // SAFETY: The caller's promise.
            unsafe { std::env::remove_var("TZ") };
        }
    }
}

/// Replaces the predicate for the calling thread, so tests can run both answers in one process.
#[cfg(test)]
pub(crate) mod faked {
    use std::cell::Cell;

    thread_local! {
        static ANSWER: Cell<Option<bool>> = const { Cell::new(None) };
    }

    pub(super) fn get() -> Option<bool> {
        ANSWER.with(Cell::get)
    }

    /// Restores the real predicate when dropped.
    pub(crate) struct Guard;

    impl Drop for Guard {
        fn drop(&mut self) {
            ANSWER.with(|answer| answer.set(None));
        }
    }

    /// Makes [`super::is_privileged`] answer `privileged` on this thread until the guard drops.
    pub(crate) fn set(privileged: bool) -> Guard {
        ANSWER.with(|answer| answer.set(Some(privileged)));
        Guard
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_test_process_is_not_privileged() {
        assert!(!is_privileged());
    }

    #[test]
    fn the_faked_answer_holds_until_the_guard_drops() {
        {
            let _guard = faked::set(true);
            assert!(is_privileged());
        }
        assert!(!is_privileged());
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri hides the host environment")]
    fn a_privileged_process_reads_no_variable_of_its_own() {
        // PATH stands in for a runtime variable, since a test cannot set one without racing
        // other threads.
        assert!(own_variable("PATH").is_some());
        let _guard = faked::set(true);
        assert_eq!(own_variable("PATH"), None);
    }

    /// The readers of the runtime's own variables, each in a process of its own because
    /// each caches its answer and a bad value ends the process. The parent sets a value no
    /// reader accepts. A child that fakes a privileged process must start without noticing it,
    /// and the same child without the fake must fail, which shows the value was bad and was
    /// read.
    const CHILD: &str = "BROLGA_TEST_PRIVILEGE_CHILD";

    const READERS: [(&str, &str); 4] = [
        ("max-heap", "BROLGA_MAX_HEAP"),
        ("stack-size", "BROLGA_STACK_SIZE"),
        ("gc-stress", "JRT_GC_STRESS"),
        ("tool-options", "JAVA_TOOL_OPTIONS"),
    ];

    fn run_child_reader(reader: &str) {
        match reader {
            "max-heap" => {
                let heap =
                    crate::limits::setting(crate::limits::MAX_HEAP_VAR, "heap", 7, |v| v > 0);
                assert_eq!(heap, 7, "the compiled value stands");
            }
            "stack-size" => {
                let stack =
                    crate::limits::setting(crate::limits::STACK_SIZE_VAR, "stack", 7, |_| true);
                assert_eq!(stack, 7, "the compiled value stands");
            }
            "gc-stress" => assert_eq!(crate::gc::read_gc_stress_env(), 0),
            "tool-options" => {
                assert_eq!(crate::launcher_options::options(), &Default::default());
            }
            other => panic!("no reader {other}"),
        }
    }

    #[test]
    #[cfg_attr(miri, ignore = "starts a process")]
    fn a_privileged_process_ignores_every_runtime_variable() {
        if let Ok(spec) = std::env::var(CHILD) {
            let (reader, mode) = spec.split_once(':').expect("the spec has a mode");
            let _guard = (mode == "faked").then(|| faked::set(true));
            run_child_reader(reader);
            std::process::exit(0);
        }
        let exe = std::env::current_exe().expect("the test binary has a path");
        for (reader, variable) in READERS {
            for mode in ["faked", "real"] {
                let out = std::process::Command::new(&exe)
                    .args([
                        "--exact",
                        "privilege::tests::a_privileged_process_ignores_every_runtime_variable",
                        "--nocapture",
                        "--test-threads=1",
                    ])
                    .env(CHILD, format!("{reader}:{mode}"))
                    .env(variable, "not-a-value")
                    .output()
                    .expect("the test binary starts");
                let stderr = String::from_utf8_lossy(&out.stderr);
                assert_eq!(
                    out.status.success(),
                    mode == "faked",
                    "{variable} {mode}: {stderr}"
                );
            }
        }
    }

    /// `JRT_STACK_HIGH_WATER` names a file the runtime writes at exit, so it is the variable
    /// that matters most in a privileged process. Its child arms the report and exits. A
    /// faked privileged child must leave no file, and the same child without the fake must
    /// write one.
    #[cfg(all(debug_assertions, not(miri)))]
    #[test]
    fn a_privileged_process_writes_no_high_water_file() {
        const VARIABLE: &str = "JRT_STACK_HIGH_WATER";
        if let Ok(mode) = std::env::var(CHILD) {
            let _guard = (mode == "faked").then(|| faked::set(true));
            crate::limits::arm_high_water_for_test();
            std::process::exit(0);
        }
        let exe = std::env::current_exe().expect("the test binary has a path");
        for mode in ["faked", "real"] {
            let path = std::env::temp_dir()
                .join(format!("brolga-high-water-{}-{mode}", std::process::id()));
            let _ = std::fs::remove_file(&path);
            let out = std::process::Command::new(&exe)
                .args([
                    "--exact",
                    "privilege::tests::a_privileged_process_writes_no_high_water_file",
                    "--nocapture",
                    "--test-threads=1",
                ])
                .env(CHILD, mode)
                .env(VARIABLE, &path)
                .output()
                .expect("the test binary starts");
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert!(out.status.success(), "{mode}: {stderr}");
            let written = path.exists();
            let _ = std::fs::remove_file(&path);
            assert_eq!(written, mode == "real", "{VARIABLE} {mode}: {stderr}");
        }
    }

    /// A privileged process ignores the pause report path; the plain child writes it.
    #[cfg(all(debug_assertions, not(miri)))]
    #[test]
    fn a_privileged_process_writes_no_pause_file() {
        const VARIABLE: &str = "BROLGA_GC_PAUSE_REPORT";
        if let Ok(mode) = std::env::var(CHILD) {
            let _guard = (mode == "faked").then(|| faked::set(true));
            crate::pauses::arm();
            std::process::exit(0);
        }
        let exe = std::env::current_exe().expect("the test binary has a path");
        for mode in ["faked", "real"] {
            let path =
                std::env::temp_dir().join(format!("brolga-pauses-{}-{mode}", std::process::id()));
            let _ = std::fs::remove_file(&path);
            let out = std::process::Command::new(&exe)
                .args([
                    "--exact",
                    "privilege::tests::a_privileged_process_writes_no_pause_file",
                    "--nocapture",
                    "--test-threads=1",
                ])
                .env(CHILD, mode)
                .env(VARIABLE, &path)
                .output()
                .expect("the test binary starts");
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert!(out.status.success(), "{mode}: {stderr}");
            let written = path.exists();
            let _ = std::fs::remove_file(&path);
            assert_eq!(written, mode == "real", "{VARIABLE} {mode}: {stderr}");
        }
    }

    /// A panic in a privileged program prints no backtrace. Rust's default hook reads
    /// `RUST_BACKTRACE` and prints instruction pointers, so the runtime's hook replaces it. Each
    /// child panics with the variable set. The control child keeps the default hook and must print
    /// a backtrace under `full`, which shows the setup can see one. The children with the
    /// runtime's hook, privileged by the fake and not, must print the message and nothing else.
    #[test]
    #[cfg_attr(miri, ignore = "starts a process")]
    fn a_panic_prints_no_backtrace_whatever_the_variable_says() {
        if let Ok(mode) = std::env::var(CHILD) {
            let _guard = (mode != "plain").then(|| faked::set(true));
            if mode != "control" {
                crate::shutdown::jrt_install_panic_hook();
            }
            panic!("planted panic");
        }
        let exe = std::env::current_exe().expect("the test binary has a path");
        for backtrace in ["0", "1", "full"] {
            for mode in ["control", "privileged", "plain"] {
                let out = std::process::Command::new(&exe)
                    .args([
                        "--exact",
                        "privilege::tests::a_panic_prints_no_backtrace_whatever_the_variable_says",
                        "--nocapture",
                        "--test-threads=1",
                    ])
                    .env(CHILD, mode)
                    .env("RUST_BACKTRACE", backtrace)
                    .output()
                    .expect("the test binary starts");
                let stderr = String::from_utf8_lossy(&out.stderr);
                let printed = stderr.contains("stack backtrace:");
                let label = format!("RUST_BACKTRACE={backtrace} {mode}: {stderr}");
                if mode == "control" {
                    assert_eq!(printed, backtrace != "0", "{label}");
                } else {
                    assert!(!printed, "{label}");
                    assert!(stderr.starts_with("brolga runtime panicked at "), "{label}");
                    assert!(stderr.contains("planted panic"), "{label}");
                    assert_eq!(stderr.lines().count(), 2, "{label}");
                }
            }
        }
    }

    /// Copies this program into `folder` and runs its test `name` as a child with `env`, plain and
    /// then set-group-ID for another group of the caller's. `issetugid` is 0 in both. The child also
    /// gets `arguments`, which the test harness takes for names of tests. Returns what each printed.
    #[cfg(target_os = "macos")]
    fn plain_and_set_group_id(
        folder: &std::path::Path,
        name: &str,
        env: &[(&str, &std::ffi::OsStr)],
        arguments: &[&str],
    ) -> [String; 2] {
        use std::{fs, os::unix::fs::PermissionsExt};

        let mut groups = [0; 64];
        // SAFETY: `groups` holds as many ids as the call is told, and `getgid` has no conditions.
        let (count, own) = unsafe { (libc::getgroups(64, groups.as_mut_ptr()), libc::getgid()) };
        let count = usize::try_from(count).expect("the caller's groups");
        let other = groups[..count].iter().find(|&&group| group != own);
        let other = *other.expect("every macOS user is in a second group");

        let copy = folder.join("program");
        let exe = std::env::current_exe().expect("the test binary has a path");
        // A new file each time: macOS kills a program that was written over one it has run.
        let _ = fs::remove_file(&copy);
        fs::copy(exe, &copy).expect("a copy of this program");
        std::os::unix::fs::chown(&copy, None, Some(other)).expect("a group of the caller's");
        [0o755, 0o2755].map(|mode| {
            // After `chown`, which clears the set-group-ID bit.
            fs::set_permissions(&copy, fs::Permissions::from_mode(mode)).expect("the mode");
            let name = format!("privilege::tests::{name}");
            let out = std::process::Command::new(&copy)
                .args(["--exact", &name, "--nocapture", "--test-threads=1", "--"])
                .args(arguments)
                .env(CHILD, "copy")
                .envs(env.iter().copied())
                .output()
                .expect("the copy starts");
            String::from_utf8_lossy(&out.stdout).into_owned()
        })
    }

    /// `setlocale` reads its files from the folder in `PATH_LOCALE`, which a privileged process must
    /// not. The folder holds a locale that the system doesn't have, so `setlocale` shows where it
    /// looked. The plain copy finds it, which shows that the variable works.
    #[cfg(target_os = "macos")]
    #[test]
    fn a_privileged_process_reads_no_locale_files_of_its_callers() {
        use std::fs;

        const LOCALE: &str = "xx_XX.UTF-8";
        if std::env::var_os(CHILD).is_some() {
            crate::shutdown::jrt_install_panic_hook();
            let kept = std::env::var_os("PATH_LOCALE").is_some();
            // SAFETY: The name is a C string, and no other thread runs Java or uses the locale.
            let found = !unsafe { libc::setlocale(libc::LC_ALL, c"".as_ptr()) }.is_null();
            println!("privileged {}, kept {kept}, found {found}", is_privileged());
            std::process::exit(0);
        }
        let folder = std::env::temp_dir().join(format!("brolga-locale-{}", std::process::id()));
        let locale = folder.join(LOCALE);
        fs::create_dir_all(&locale).expect("a folder for the locale");
        for file in fs::read_dir("/usr/share/locale/en_US.UTF-8").expect("the system's locale") {
            let file = file.expect("an entry");
            // `LC_MESSAGES` is a folder.
            if fs::metadata(file.path()).expect("its metadata").is_file() {
                fs::copy(file.path(), locale.join(file.file_name())).expect("a copy");
            }
        }
        let messages = "LC_MESSAGES/LC_MESSAGES";
        fs::create_dir(locale.join("LC_MESSAGES")).expect("a folder for the messages");
        fs::copy(
            format!("/usr/share/locale/en_US.UTF-8/{messages}"),
            locale.join(messages),
        )
        .expect("a copy");

        let said = plain_and_set_group_id(
            &folder,
            "a_privileged_process_reads_no_locale_files_of_its_callers",
            &[
                ("LC_ALL", LOCALE.as_ref()),
                ("PATH_LOCALE", folder.as_os_str()),
            ],
            &[],
        );
        fs::remove_dir_all(&folder).expect("the folder goes");
        let expected = [
            "privileged false, kept true, found true",
            "privileged true, kept false, found false",
        ];
        for (said, expected) in said.iter().zip(expected) {
            assert!(said.contains(expected), "not {expected:?}: {said}");
        }
    }

    /// `localtime_r` reads the file that a path in `TZ` names, which a privileged process must not.
    /// The file holds a zone of its own, 5 hours and 37 minutes ahead. The name of a zone works in
    /// both copies, since that choice is the caller's.
    #[cfg(target_os = "macos")]
    #[test]
    fn a_privileged_process_reads_no_zone_file_of_its_callers() {
        const OFFSET: i32 = (5 * 60 + 37) * 60;
        if std::env::var_os(CHILD).is_some() {
            crate::shutdown::jrt_install_panic_hook();
            let kept = std::env::var_os("TZ").is_some();
            // In November 2023, when Berlin is one hour ahead.
            let offset = crate::host::jrt_local_utc_offset(1_700_000_000);
            println!(
                "privileged {}, kept {kept}, offset {offset}.",
                is_privileged()
            );
            std::process::exit(0);
        }
        let folder = std::env::temp_dir().join(format!("brolga-zone-{}", std::process::id()));
        std::fs::create_dir(&folder).expect("a folder for the zone");
        // One type and no changes, in the first version of the format (tzfile(5)).
        let mut zone = b"TZif".to_vec();
        zone.resize(20, 0);
        for count in [0i32, 0, 0, 0, 1, 5] {
            zone.extend(count.to_be_bytes());
        }
        zone.extend(OFFSET.to_be_bytes());
        zone.extend(b"\0\0MINE\0");
        let file = folder.join("Mine");
        std::fs::write(&file, zone).expect("the zone");

        let file = file.to_str().expect("a UTF-8 path");
        let up = "../".repeat(30);
        let theirs = format!("offset {OFFSET}.");
        let said = [
            (file.to_owned(), true),
            (format!(":{file}"), true),
            (format!("{up}{}", &file[1..]), true),
            (format!(":Europe/{up}{}", &file[1..]), true),
            ("Europe/Berlin".to_owned(), false),
            (":Europe/Berlin".to_owned(), false),
        ]
        .map(|(tz, is_path)| {
            let copies = plain_and_set_group_id(
                &folder,
                "a_privileged_process_reads_no_zone_file_of_its_callers",
                &[("TZ", tz.as_ref())],
                &[],
            );
            (tz, is_path, copies)
        });
        std::fs::remove_dir_all(&folder).expect("the folder goes");
        for (tz, is_path, [plain, privileged]) in said {
            let offset = if is_path { &theirs } else { "offset 3600." };
            let expected = format!("privileged false, kept true, {offset}");
            assert!(plain.contains(&expected), "{tz}: not {expected:?}: {plain}");
            if is_path {
                let expected = "privileged true, kept false, ";
                assert!(privileged.contains(expected), "{tz}: {privileged}");
                assert!(!privileged.contains(&theirs), "{tz}: {privileged}");
            } else {
                let expected = "privileged true, kept true, offset 3600.";
                assert!(privileged.contains(expected), "{tz}: {privileged}");
            }
        }
    }

    /// The language settings come from the caller's preferences, or from the program's arguments as
    /// here. A privileged process doesn't ask for them, so only the plain copy says Welsh.
    #[cfg(target_os = "macos")]
    #[test]
    fn a_privileged_process_does_not_ask_for_the_language_settings() {
        if std::env::var_os(CHILD).is_some() {
            crate::shutdown::jrt_install_panic_hook();
            let language = crate::locale::environment_default_language();
            let language = String::from_utf8_lossy(&language);
            println!("privileged {}, language {language}.", is_privileged());
            std::process::exit(0);
        }
        let folder = std::env::temp_dir().join(format!("brolga-language-{}", std::process::id()));
        std::fs::create_dir(&folder).expect("a folder for the program");
        let [plain, privileged] = plain_and_set_group_id(
            &folder,
            "a_privileged_process_does_not_ask_for_the_language_settings",
            &[("LC_ALL", "fr_FR.UTF-8".as_ref())],
            &["-AppleLanguages", "(cy-GB)"],
        );
        std::fs::remove_dir_all(&folder).expect("the folder goes");
        assert!(plain.contains("privileged false, language cy."), "{plain}");
        let expected = "privileged true, language fr.";
        assert!(privileged.contains(expected), "{privileged}");
    }

    /// An allocation failure goes to std's allocation error hook, not the panic hook, and that
    /// hook reads `RUST_BACKTRACE` itself. With the runtime's panic hook installed and the
    /// process faked privileged, neither an infallible allocation the allocator refuses nor an
    /// explicit `handle_alloc_error` may print a backtrace, whatever the variable says. The
    /// control child skips the hook, so it shows that a backtrace is printed when nothing
    /// removes the variable. The test allocator that refuses an allocation refuses std's own too,
    /// so only the explicit case can show frames, and the refused case checks that none appear.
    #[test]
    #[cfg_attr(miri, ignore = "starts a process")]
    fn an_allocation_failure_prints_no_backtrace_whatever_the_variable_says() {
        if let Ok(spec) = std::env::var(CHILD) {
            let (mode, hook) = spec.split_once(':').expect("the spec has a hook setting");
            let _guard = faked::set(true);
            if hook == "hook" {
                crate::shutdown::jrt_install_panic_hook();
            }
            match mode {
                "refused" => {
                    let v: Vec<u8> = crate::rust_heap::refusing(|| Vec::with_capacity(64));
                    std::hint::black_box(v);
                }
                "explicit" => std::alloc::handle_alloc_error(std::alloc::Layout::new::<u64>()),
                other => panic!("no mode {other}"),
            }
            std::process::exit(0);
        }
        let exe = std::env::current_exe().expect("the test binary has a path");
        for backtrace in ["1", "full"] {
            for mode in ["refused", "explicit"] {
                for hook in ["control", "hook"] {
                    let out = std::process::Command::new(&exe)
                        .args([
                            "--exact",
                            "privilege::tests::an_allocation_failure_prints_no_backtrace_whatever_the_variable_says",
                            "--nocapture",
                            "--test-threads=1",
                        ])
                        .env(CHILD, format!("{mode}:{hook}"))
                        .env("RUST_BACKTRACE", backtrace)
                        .output()
                        .expect("the test binary starts");
                    let stderr = String::from_utf8_lossy(&out.stderr);
                    let label = format!("RUST_BACKTRACE={backtrace} {mode} {hook}: {stderr}");
                    assert!(stderr.contains("memory allocation of "), "{label}");
                    // The test allocator refuses every allocation under `refusing`, std's
                    // included, so the control cannot print its frames in that mode.
                    let printable = mode == "explicit" && hook == "control";
                    assert_eq!(stderr.contains("stack backtrace:"), printable, "{label}");
                }
            }
        }
    }

    /// The files that read the environment on purpose: this one, `System.getenv` in `host.rs`,
    /// and the locale variables in `locale.rs`. A read elsewhere must go through
    /// [`own_variable`], or be listed here with its reason. A line that names `CHILD` reads the
    /// marker a test sets for its own child process.
    const READS_THE_ENVIRONMENT: [&str; 3] = ["privilege.rs", "host.rs", "locale.rs"];

    #[test]
    #[cfg_attr(miri, ignore = "Miri does not read the source folder")]
    fn the_runtime_reads_its_variables_only_through_the_privilege_check() {
        let reads = [
            concat!("env::", "var"),
            concat!("env::", "vars"),
            concat!("get", "env("),
        ];
        for path in crate::runtime_sources() {
            let name = path.file_name().expect("a file name").to_string_lossy();
            if READS_THE_ENVIRONMENT.contains(&name.as_ref()) {
                continue;
            }
            let text = std::fs::read_to_string(&path).expect("read a source");
            for (number, line) in text.lines().enumerate() {
                if !line.contains("CHILD") {
                    for read in reads {
                        assert!(
                            !line.contains(read),
                            "{}:{} reads the environment directly: {line}",
                            path.display(),
                            number + 1
                        );
                    }
                }
            }
        }
    }
}
