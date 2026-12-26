//! A cache of compiled object files that the differential suites share for one verify run.
//!
//! `BROLGAC_TEST_COMPILE_CACHE` names the cache folder. Without it every compile runs. With it,
//! check, stress and AddressSanitizer runs of the same test binary compile each program once,
//! and each mode links the object against its own runtime, so a mode's link flags and runtime
//! archive still apply to its executables. `scripts/guards/verify.py` creates an empty folder at the
//! start of a run and removes it at the end, so an entry never outlives the run that made it.
//!
//! The key covers everything the compiler reads:
//!
//! - The test binary's own bytes, into which the compiler and its dependencies are linked.
//!   Every mode in a verify run executes the same binary file, so all three share entries; a
//!   rebuilt binary has new bytes and shares nothing with the old one.
//! - The entry class.
//! - Every class file's bytes, in the order given, the standard library's included.
//! - The `OptConfig` and `ProgramSettings` the compile runs with, through their derived `Hash`,
//!   so a field added to either is in the key without a change here. `OptConfig::symbols` is the
//!   exception: only the link reads it, and every caller links anew.
//!
//! The compiler reads no environment variable and no file but the class bytes it is given.
//! Codegen targets the host CPU, which one run on one machine cannot change.
//!
//! An entry holds the object file and the `CompileArtifacts`. Failed compiles are not stored.
//! A lock file per key makes processes that want the same entry at once wait for one compile.

use std::fs::{self, File};
use std::hash::{Hash, Hasher};
use std::path::{Path, PathBuf};
use std::sync::OnceLock;

use brolgac::{CompileArtifacts, CompilerError, OptConfig, ProgramSettings, Symbols};
use sha2::{Digest, Sha256};

/// Whether a compile came from the cache.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Source {
    Compiled,
    Cached,
}

/// What a cached compile needs from its caller.
pub struct Program<'a> {
    pub class_binaries: &'a [Vec<u8>],
    pub entry_class: &'a str,
    pub opt_config: &'a OptConfig,
    pub settings: ProgramSettings,
}

/// The cache folder `BROLGAC_TEST_COMPILE_CACHE` names, if any.
pub fn root() -> Option<PathBuf> {
    std::env::var_os("BROLGAC_TEST_COMPILE_CACHE").map(PathBuf::from)
}

/// Compiles `program` and links it into `output_exe`, taking the object file from `root` when
/// a run with the same key has stored it.
pub fn compile_and_link(
    root: &Path,
    compiler: &[u8],
    program: &Program<'_>,
    runtime_lib: &Path,
    output_exe: &Path,
) -> Result<(CompileArtifacts, Source), CompilerError> {
    let entry = root.join(key(compiler, program));
    let lock = File::create(entry.with_extension("lock")).expect("compile cache lock file");
    lock.lock().expect("lock the compile cache entry");
    let (artifacts, source) = match replay(&entry) {
        Some(artifacts) => (artifacts, Source::Cached),
        None => (store(root, &entry, program)?, Source::Compiled),
    };
    lock.unlock().expect("unlock the compile cache entry");
    brolgac::link_executable(
        &entry.join("program.o"),
        runtime_lib,
        output_exe,
        program.opt_config.symbols,
    )?;
    Ok((artifacts, source))
}

/// A hash of the running test binary, which contains the compiler.
pub fn this_compiler() -> &'static [u8] {
    static HASH: OnceLock<Vec<u8>> = OnceLock::new();
    HASH.get_or_init(|| {
        let exe = std::env::current_exe().expect("the test binary's path");
        Sha256::digest(fs::read(exe).expect("read the test binary")).to_vec()
    })
}

/// The entry name for `program` compiled by the compiler whose hash is `compiler`.
pub fn key(compiler: &[u8], program: &Program<'_>) -> String {
    let mut h = KeyHasher(Sha256::new());
    compiler.hash(&mut h);
    program.entry_class.hash(&mut h);
    program.class_binaries.hash(&mut h);
    OptConfig {
        symbols: Symbols::Stripped,
        ..program.opt_config.clone()
    }
    .hash(&mut h);
    program.settings.hash(&mut h);
    h.0.finalize().iter().map(|b| format!("{b:02x}")).collect()
}

/// Feeds a derived `Hash` into SHA-256. Slices and strings write their length or a terminator
/// first, so adjacent fields cannot run together.
struct KeyHasher(Sha256);

impl Hasher for KeyHasher {
    fn write(&mut self, bytes: &[u8]) {
        self.0.update(bytes);
    }

    fn finish(&self) -> u64 {
        unreachable!("the key is read with finalize")
    }
}

fn replay(entry: &Path) -> Option<CompileArtifacts> {
    let json = fs::read(entry.join("artifacts.json")).ok()?;
    Some(serde_json::from_slice(&json).expect("compile cache entry"))
}

/// Compiles `program` into a staging folder and renames it to `entry`, so a reader sees a whole
/// entry or none.
fn store(
    root: &Path,
    entry: &Path,
    program: &Program<'_>,
) -> Result<CompileArtifacts, CompilerError> {
    let staging = tempfile::Builder::new()
        .prefix(".staging-")
        .tempdir_in(root)
        .expect("compile cache staging folder");
    let artifacts = brolgac::testing::compile_program_to_object(
        program.class_binaries,
        program.entry_class,
        &staging.path().join("program.o"),
        program.opt_config.clone(),
        program.settings,
    )?;
    let json = serde_json::to_vec(&artifacts).expect("serialize compile artifacts");
    fs::write(staging.path().join("artifacts.json"), json).expect("write compile cache entry");
    fs::rename(staging.keep(), entry).expect("move the compile cache entry into place");
    Ok(artifacts)
}
