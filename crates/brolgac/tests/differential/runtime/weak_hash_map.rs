//! `java.util.WeakHashMap` against the JVM. No fixture's output depends on when a collection runs.

use brolgac::{Limits, ProgramSettings};

use super::super::common::{
    Invocation, IrText, assert_class_dir_success_in, assert_fixture_parity_all_modes, fixtures_dir,
    javac_class_dir,
};

#[test]
fn weak_hash_map_keeps_the_map_contract() {
    assert_fixture_parity_all_modes("WeakHashMapContract", &[]);
}

/// Under `gc-stress` every allocation collects, so a key an iterator should hold is cleared.
#[test]
fn weak_hash_map_entries_leave_when_their_keys_die() {
    assert_fixture_parity_all_modes("WeakHashMapCollected", &[]);
}

/// The values alone are several times the heap maximum.
#[test]
fn weak_hash_map_entries_of_dead_keys_free_their_values() {
    let settings = ProgramSettings {
        limits: Limits {
            max_heap: Some(16 << 20),
            stack_size: None,
        },
        ..Default::default()
    };
    let classes = javac_class_dir(&[fixtures_dir().join("WeakHashMapBounded.java")]);
    assert_class_dir_success_in(
        classes.path(),
        "WeakHashMapBounded",
        &[Invocation::default()],
        settings,
        None,
        IrText::Drop,
    );
}
