//! Links the generated object, which `run.sh` writes before this crate builds.

use std::{env, path::PathBuf};

fn main() {
    let object = PathBuf::from(env::var("CARGO_MANIFEST_DIR").expect("cargo sets it"))
        .join("../build/java.o");
    println!("cargo:rerun-if-changed={}", object.display());
    println!("cargo:rustc-link-arg-bins={}", object.display());
}
