//! Writing the executable. A build that fails leaves the output path as it was, and one that
//! succeeds replaces it in a single `rename`.
//!
//! The linker never sees the output path, because GNU ld removes the file it is asked to write
//! before it knows the link will succeed. It writes into a private folder under the temporary
//! folder. A finished executable is then copied to a new file beside the output, since `rename`
//! does not cross file systems, and renamed over it.
//!
//! Anyone who can write the output's folder can change what a name there leads to at any moment.
//! So the build writes only through descriptors it has opened and looked at, never by name. How
//! it holds and fills one differs between systems, and [`Host`] does it.

use std::{
    fs::{self, File, Metadata, Permissions},
    io,
    marker::PhantomData,
    os::unix::fs::{MetadataExt, PermissionsExt},
    path::{Path, PathBuf},
};

use crate::{
    CompilerError,
    host::{Current, Host},
};

/// A folder only this user can enter, where the linker writes the executable. Dropping it removes
/// the folder and whatever the linker left in it.
pub(crate) struct Staging {
    folder: PathBuf,
}

impl Staging {
    pub(crate) fn new() -> Result<Self, CompilerError> {
        // An empty `TMPDIR` would mean the current folder.
        let under = Some(std::env::temp_dir())
            .filter(|set| !set.as_os_str().is_empty())
            .unwrap_or_else(|| PathBuf::from("/tmp"));
        Self::under(&under).map_err(|source| CompilerError::LinkFolder { under, source })
    }

    /// A new folder in the folder `under`.
    pub(crate) fn under(under: &Path) -> io::Result<Self> {
        let (_, name) = tempfile::Builder::new()
            .prefix("brolgac-link-")
            // Nobody without write access to the temporary folder can swap the executable
            // before it is installed.
            .make_in(under, Current::create_private_folder)?
            .into_parts();
        // `Drop` removes the folder. A `TempPath` would remove a file.
        let staging = Self {
            folder: name.keep().map_err(|failed| failed.error)?,
        };
        // The umask applies to a new folder, and may take the owner's access too.
        fs::set_permissions(&staging.folder, Permissions::from_mode(0o700))?;
        Ok(staging)
    }

    /// Where the linker writes.
    pub(crate) fn executable(&self) -> PathBuf {
        // The linker for Windows adds `.exe` to a name that has no extension.
        let name = if crate::platform::targets_windows() {
            "executable.exe"
        } else {
            "executable"
        };
        self.folder.join(name)
    }

    /// Where a copy of the object file goes when the link needs it changed.
    pub(crate) fn object(&self) -> PathBuf {
        self.folder.join("object.o")
    }

    /// Where a linker that writes a list of what it dropped writes it.
    pub(crate) fn listing(&self) -> PathBuf {
        self.folder.join("listing")
    }
}

impl Drop for Staging {
    fn drop(&mut self) {
        // The build has its result by now, and a folder that stays behind does not change it.
        let _ = fs::remove_dir_all(&self.folder);
    }
}

/// Puts a copy of the executable `linked` at `output`.
///
/// A file or symlink at `output` is replaced, and a symlink's target is left alone. A device or
/// pipe, reached directly or through a symlink, receives the bytes and stays what it is. On an
/// error a file, symlink or directory at `output` is unchanged.
pub(crate) fn install(linked: &Path, output: &Path) -> io::Result<()> {
    install_on::<Current>(linked, output)
}

fn install_on<H: Host>(linked: &Path, output: &Path) -> io::Result<()> {
    // The umask may have left the linker's output unreadable.
    fs::set_permissions(linked, Permissions::from_mode(0o700))?;
    Destination::<H>::of(output).receive(linked, output)
}

/// What the output path leads to.
enum Destination<H: Host> {
    Device(H::Device),
    /// Anything else, or nothing. A new file is renamed over the path.
    Replaceable,
}

impl<H: Host> Destination<H> {
    fn of(output: &Path) -> Self {
        match H::device(output) {
            Some(device) => Self::Device(device),
            None => Self::Replaceable,
        }
    }

    fn receive(self, linked: &Path, output: &Path) -> io::Result<()> {
        match self {
            Self::Device(device) => H::write_device(device, linked),
            Self::Replaceable => Reservation::<H>::beside(output)?.replace(linked, output),
        }
    }
}

/// A new file beside the output, under a name nothing else had. Dropping it removes the file,
/// unless it was renamed or the name has since been given to something else.
struct Reservation<H: Host> {
    file: File,
    name: PathBuf,
    host: PhantomData<H>,
}

impl<H: Host> Reservation<H> {
    fn beside(output: &Path) -> io::Result<Self> {
        let folder = match output.parent() {
            Some(parent) if !parent.as_os_str().is_empty() => parent,
            _ => Path::new("."),
        };
        let (file, name) = tempfile::Builder::new()
            .prefix(".brolgac-")
            .make_in(folder, H::create)?
            .into_parts();
        // `Drop` removes the file, after making sure the name still leads to it.
        let name = name.keep().map_err(|failed| failed.error)?;
        Ok(Self {
            file,
            name,
            host: PhantomData,
        })
    }

    /// Copies `linked` into the reserved file and renames it to `output`.
    fn replace(self, linked: &Path, output: &Path) -> io::Result<()> {
        let mode = self.file.metadata()?.permissions();
        // The copy may open the file for writing, whatever the umask left of its mode.
        self.file.set_permissions(Permissions::from_mode(0o600))?;
        H::fill(&self.file, linked)?;
        self.file.set_permissions(mode)?;
        if !self.holds_its_name() {
            return Err(io::Error::other(format!(
                "something else replaced {} while brolgac was writing it",
                self.name.display()
            )));
        }
        fs::rename(&self.name, output)
    }

    /// Whether the name still leads to the reserved file itself.
    fn holds_its_name(&self) -> bool {
        match (fs::symlink_metadata(&self.name), self.file.metadata()) {
            (Ok(named), Ok(held)) => identity(&named) == identity(&held),
            _ => false,
        }
    }
}

impl<H: Host> Drop for Reservation<H> {
    fn drop(&mut self) {
        if self.holds_its_name() {
            // The build has already failed, and that is the error to report.
            let _ = fs::remove_file(&self.name);
        }
    }
}

fn identity(metadata: &Metadata) -> (u64, u64) {
    (metadata.dev(), metadata.ino())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::host::macos::MacOs;
    use std::{fs::OpenOptions, io::Read, os::unix::fs::symlink, process::Command};

    /// Another writer of the folder takes the reserved name for a symlink to a file, or for a
    /// file of their own, before the copy.
    #[test]
    fn a_name_that_is_swapped_before_the_copy_receives_nothing() {
        swap_the_reserved_name::<Current>();
    }

    #[test]
    fn a_swapped_name_receives_nothing_from_the_macos_copy_either() {
        swap_the_reserved_name::<MacOs>();
    }

    fn swap_the_reserved_name<H: Host>() {
        for takes_a_symlink in [true, false] {
            let folder = tempfile::tempdir().expect("temp dir");
            let [linked, output, victim, aside] =
                ["linked", "app", "victim", "aside"].map(|name| folder.path().join(name));
            fs::write(&linked, "the executable").expect("write");
            fs::write(&output, "the previous build").expect("write");
            fs::write(&victim, "kept").expect("write");

            let reservation = Reservation::<H>::beside(&output).expect("reserve");
            let name = reservation.name.clone();
            fs::rename(&name, &aside).expect("rename");
            if takes_a_symlink {
                symlink(&victim, &name).expect("symlink");
            } else {
                fs::write(&name, "theirs").expect("write");
            }
            let refused = reservation
                .replace(&linked, &output)
                .expect_err("the name was swapped");

            assert!(refused.to_string().contains("something else"), "{refused}");
            let read = |path: &Path| fs::read_to_string(path).expect("read");
            assert_eq!(read(&victim), "kept");
            assert_eq!(read(&output), "the previous build");
            // The copy went into the reserved file, wherever it is now.
            assert_eq!(read(&aside), "the executable");
            // What took the name is not the build's to remove.
            if takes_a_symlink {
                assert_eq!(fs::read_link(&name).expect("still a link"), victim);
            } else {
                assert_eq!(read(&name), "theirs");
            }
        }
    }

    /// The output is a symlink to a pipe when the build looks, and to a file when it writes.
    /// Linux holds the device it found.
    #[cfg(target_os = "linux")]
    #[test]
    fn a_device_path_that_changes_after_the_check_still_writes_to_the_device() {
        let folder = tempfile::tempdir().expect("temp dir");
        let [linked, output, victim, pipe] =
            ["linked", "app", "victim", "pipe"].map(|name| folder.path().join(name));
        fs::write(&linked, "the executable").expect("write");
        fs::write(&victim, "a file that is longer than the executable").expect("write");
        make_pipe(&pipe);
        // Holding both ends keeps either side from waiting for the other.
        let mut reader = OpenOptions::new()
            .read(true)
            .write(true)
            .open(&pipe)
            .expect("open the pipe");
        symlink(&pipe, &output).expect("symlink");

        let destination = Destination::<Current>::of(&output);
        fs::remove_file(&output).expect("remove");
        symlink(&victim, &output).expect("symlink");
        destination.receive(&linked, &output).expect("write");

        assert_eq!(
            fs::read_to_string(&victim).expect("read"),
            "a file that is longer than the executable"
        );
        let mut received = [0; "the executable".len()];
        reader.read_exact(&mut received).expect("read the pipe");
        assert_eq!(&received, b"the executable");
    }

    /// macOS cannot hold a device without opening it, so it looks again at what it opened.
    #[test]
    fn a_device_path_that_becomes_a_file_is_not_written_on_macos() {
        let folder = tempfile::tempdir().expect("temp dir");
        let [linked, output, victim, pipe] =
            ["linked", "app", "victim", "pipe"].map(|name| folder.path().join(name));
        fs::write(&linked, "the executable").expect("write");
        fs::write(&victim, "a file that is longer than the executable").expect("write");
        make_pipe(&pipe);
        symlink(&pipe, &output).expect("symlink");

        let destination = Destination::<MacOs>::of(&output);
        fs::remove_file(&output).expect("remove");
        symlink(&victim, &output).expect("symlink");
        let refused = destination
            .receive(&linked, &output)
            .expect_err("the path leads to a file now");

        assert!(refused.to_string().contains("something else"), "{refused}");
        assert_eq!(
            fs::read_to_string(&victim).expect("read"),
            "a file that is longer than the executable"
        );
    }

    #[test]
    fn the_macos_copy_replaces_a_file_and_writes_to_a_pipe() {
        let folder = tempfile::tempdir().expect("temp dir");
        let [linked, output, pipe] = ["linked", "app", "pipe"].map(|name| folder.path().join(name));
        fs::write(&linked, "the executable").expect("write");
        fs::write(&output, "the previous build, which is longer").expect("write");
        install_on::<MacOs>(&linked, &output).expect("install");
        assert_eq!(fs::read(&output).expect("read"), b"the executable");
        let mode = fs::metadata(&output)
            .expect("metadata")
            .permissions()
            .mode();
        assert_eq!(mode & 0o100, 0o100, "{mode:o}");

        make_pipe(&pipe);
        let mut reader = OpenOptions::new()
            .read(true)
            .write(true)
            .open(&pipe)
            .expect("open the pipe");
        install_on::<MacOs>(&linked, &pipe).expect("write to the pipe");
        let mut received = [0; "the executable".len()];
        reader.read_exact(&mut received).expect("read the pipe");
        assert_eq!(&received, b"the executable");
    }

    fn make_pipe(path: &Path) {
        let made = Command::new("mkfifo").arg(path).status().expect("mkfifo");
        assert!(made.success());
    }

    /// A process that starts others on many threads can run an executable as soon as it has
    /// installed it. A child between `fork` and `exec` holds every descriptor of its parent,
    /// and a file that anything holds open for writing cannot be run.
    #[test]
    fn an_installed_executable_runs_while_other_threads_start_processes() {
        let folder = tempfile::tempdir().expect("temp dir");
        let linked = folder.path().join("linked");
        // Linux has it in `/bin` everywhere, and macOS only in `/usr/bin`.
        let program = ["/bin/true", "/usr/bin/true"]
            .into_iter()
            .find(|path| Path::new(path).exists())
            .expect("the system has `true`");
        fs::copy(program, &linked).expect("copy an executable");
        std::thread::scope(|scope| {
            for thread in 0..8 {
                let (folder, linked) = (folder.path(), &linked);
                scope.spawn(move || {
                    for round in 0..100 {
                        let output = folder.join(format!("{thread}-{round}"));
                        install(linked, &output).expect("install");
                        let status = Command::new(&output).status();
                        assert!(
                            status.as_ref().is_ok_and(|s| s.success()),
                            "thread {thread}, round {round}: {status:?}"
                        );
                    }
                });
            }
        });
    }
}
