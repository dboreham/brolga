//! What a program in which C calls Java adds: the one method that runs every callback, which
//! only the runtime calls.

use std::sync::LazyLock;

use brolga_frontend::mangle_method_symbol;

const CLASS: &str = "brolga/internal/foreign/Upcalls";

/// The method that every stub is made through.
pub(crate) static OPEN_SYMBOL: LazyLock<String> = LazyLock::new(|| {
    mangle_method_symbol(
        CLASS,
        "open",
        "(Lbrolga/internal/foreign/Upcallable;Lbrolga/internal/foreign/Signature;)J",
    )
});

/// The method that the runtime calls to run a callback. A program that has it records where each
/// call to C is made from.
pub(crate) static RUN_SYMBOL: LazyLock<String> =
    LazyLock::new(|| mangle_method_symbol(CLASS, "run", "(Ljava/lang/Object;J)J"));
