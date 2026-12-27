//! Collections, streams, collectors, spliterators and concurrency utilities.

use std::fs;
use std::process::Command;

use brolgac::OptConfig;
use tempfile::TempDir;

use super::common::{
    assert_differential_parity, assert_fixture_parity_all_modes, assert_fixture_parity_keeping_ir,
    assert_fixture_parity_with_args, assert_native_output_all_modes, build_fixture_natively,
    collect_files_with_ext, compile_program_to_executable_with_opts, javac_command,
    run_fixture_natively, runtime_staticlib, stdlib_classes, stdlib_dir, under_gc_stress,
    workspace_root,
};
use crate::test_program::TestProgram;

#[test]
fn collections_and_optional_match_openjdk() {
    let artifacts = assert_differential_parity("CollectionsAndOptional");
    assert!(
        artifacts.java_ir().contains("java/util/Optional"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.java_ir().contains("java/util/HashMap"),
        "{}",
        artifacts.java_ir()
    );
}

#[test]
fn util_hash_order_matches_openjdk() {
    assert_fixture_parity_all_modes("UtilHashOrder", &[]);
}

#[test]
fn util_lists_match_openjdk() {
    assert_fixture_parity_all_modes("UtilLists", &[]);
}

#[test]
fn util_sorted_collections_match_openjdk() {
    assert_fixture_parity_all_modes("UtilSorted", &[]);
}

#[test]
fn arrays_sort_orders_every_primitive_type() {
    assert_fixture_parity_all_modes("UtilPrimitiveSort", &[]);
}

#[test]
fn mixed_enum_ordering_and_factories_match_openjdk() {
    assert_fixture_parity_all_modes("MixedEnums", &[]);
}

#[test]
fn enum_factories_preserve_initialization_order() {
    assert_fixture_parity_all_modes("EnumInitOrder", &[]);
}

#[test]
fn empty_foreign_enum_map_put_all_preserves_entries() {
    assert_fixture_parity_all_modes("EnumMapPutAll", &[]);
}

#[test]
fn arrays_parallel_prefix_matches_openjdk() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("ArraysParallelPrefix");
    assert!(
        optimized
            .jrt_ir()
            .contains("java_util_Arrays__parallelPrefix"),
        "{}",
        optimized.jrt_ir()
    );
}

/// A program that uses `Arrays` without `parallelPrefix` links none of its overloads.
#[test]
fn only_a_program_that_calls_parallel_prefix_links_it() {
    let (unoptimized, optimized) = assert_fixture_parity_keeping_ir("ArraysWithoutParallelPrefix");
    for artifacts in [&unoptimized, &optimized] {
        assert!(
            !artifacts.jrt_ir().contains("parallelPrefix"),
            "{}",
            artifacts.jrt_ir()
        );
    }
}

#[test]
fn util_arrays_and_objects_match_openjdk() {
    assert_fixture_parity_all_modes("UtilArraysObjects", &[]);
}

#[test]
fn arrays_compare_overloads_match_openjdk() {
    assert_fixture_parity_all_modes("ArraysCompare", &[]);
}

#[test]
fn bit_sets_match_openjdk() {
    assert_fixture_parity_all_modes("BitSets", &[]);
}

#[test]
fn immutable_collections_min_hash_match_openjdk() {
    assert_fixture_parity_all_modes("ImmutableCollectionsMinHash", &[]);
}

#[test]
fn tokenizer_and_joiner_match_openjdk() {
    assert_fixture_parity_all_modes("TokenizerAndJoiner", &[]);
}

#[test]
fn spliterators_and_stream_support_match_openjdk() {
    assert_fixture_parity_all_modes("SpliteratorsAndStreamSupport", &[]);
}

/// What a library stream's `spliterator()` reports, by source and by operation.
#[test]
fn stream_spliterators_match_openjdk() {
    assert_fixture_parity_all_modes("StreamSpliterators", &[]);
}

#[test]
fn random_streams_report_the_jvms_characteristics() {
    assert_fixture_parity_all_modes("RandomStreamCharacteristics", &[]);
}

#[test]
fn a_sort_of_an_endless_stream_is_refused_as_on_the_jvm() {
    assert_fixture_parity_all_modes("RandomStreamSorted", &[]);
}

#[test]
fn random_streams_of_known_size_stay_lazy() {
    assert_fixture_parity_all_modes("RandomStreamDraws", &[]);
}

/// Which streams of tree, concurrent and set-backed map views know their size.
#[test]
fn view_stream_sizes_match_openjdk() {
    assert_fixture_parity_all_modes("ViewStreamSizes", &[]);
}

/// Each collection's characteristics, sizes and splits.
#[test]
fn collection_spliterators_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionSpliterators", &[]);
}

/// When a spliterator binds, what a change does to it, and how the factories' spliterators split.
#[test]
fn spliterator_binding_matches_openjdk() {
    assert_fixture_parity_all_modes("SpliteratorBinding", &[]);
}

/// `stream()` and `parallelStream()` of a program's collection read the `spliterator()` it
/// declares, and a subclass of a library collection without one behaves as on the JVM.
#[test]
fn stream_user_spliterators_match_openjdk() {
    assert_fixture_parity_all_modes("StreamUserSpliterators", &[]);
}

/// How far a spliterator or stream gets around a change, and which tree views bind early.
#[test]
fn spliterator_timing_matches_openjdk() {
    assert_fixture_parity_all_modes("SpliteratorTiming", &[]);
}

/// `distinct()` passes elements that arrive reporting `DISTINCT`, through every stage.
#[test]
fn stream_overridden_access_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamOverriddenAccess", &[]);
}

#[test]
fn stream_entry_set_views_match_openjdk() {
    assert_fixture_parity_all_modes("StreamEntrySetViews", &[]);
}

#[test]
fn stream_distinct_sources_match_openjdk() {
    assert_fixture_parity_all_modes("StreamDistinctSources", &[]);
}

#[test]
fn collections_sorted_wrappers_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsSortedWrappers", &[]);
}

#[test]
fn unmodifiable_map_views_match_openjdk() {
    assert_fixture_parity_all_modes("UnmodifiableMapViews", &[]);
}

#[test]
fn sequenced_and_checked_wrappers_match_openjdk() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("CollectionsSequencedChecked");
    let ir = optimized.jrt_ir();
    for item in [
        "java_util_Collections__unmodifiableSequencedCollection",
        "java_util_Collections__unmodifiableSequencedSet",
        "java_util_CheckedNavigableSet",
        "java_util_CheckedNavigableMap",
    ] {
        assert!(ir.contains(item), "lacks {item}\n{ir}");
    }
}

#[test]
fn a_bad_index_of_a_list_has_the_exception_class_it_has_on_openjdk() {
    assert_fixture_parity_all_modes("ListIndexErrors", &[]);
}

#[test]
fn unmodifiable_lists_and_their_views_refuse_as_on_openjdk() {
    assert_fixture_parity_all_modes("UnmodifiableListViews", &[]);
}

#[test]
fn a_bulk_removal_of_an_array_list_whose_argument_changes_it_matches_openjdk_where_it_is_sound() {
    assert_fixture_parity_all_modes("ArrayListKeepMutate", &[]);
}

#[test]
fn an_array_list_subclass_sees_the_calls_openjdk_makes() {
    assert_fixture_parity_all_modes("ArrayListOverrides", &[]);
}

#[test]
fn collection_algorithms_make_the_calls_openjdk_makes() {
    assert_fixture_parity_all_modes("CollectionCalls", &[]);
}

#[test]
fn judged_views_and_algorithms_match_openjdk() {
    assert_fixture_parity_all_modes("JudgeQuestions", &[]);
}

#[test]
fn abstract_list_cursors_and_stack_match_openjdk() {
    assert_fixture_parity_all_modes("CursorAndStack", &[]);
}

#[test]
fn list_cursors_report_a_refused_index_as_openjdk_does() {
    assert_fixture_parity_all_modes("ListCursorRefusals", &[]);
}

#[test]
fn list_bulk_operations_report_a_change_through_any_view() {
    assert_fixture_parity_all_modes("ListBulkChanges", &[]);
}

#[test]
fn sublists_follow_changes_as_on_openjdk() {
    assert_fixture_parity_all_modes("SublistChanges", &[]);
}

#[test]
fn sublists_of_sublists_and_disjoint_behave_as_on_openjdk() {
    // Keep every operation and level, with a shorter deep walk when each allocation collects.
    let args: &[&str] = if under_gc_stress() { &["2000"] } else { &[] };
    assert_fixture_parity_with_args("SublistLevels", args);
}

#[test]
fn disjoint_of_two_sets_walks_the_smaller() {
    assert_native_output_all_modes(
        "DisjointSets",
        "0,0: true | iterator 0 contains 0 | iterator 0 contains 0\n\
         0,3: true | iterator 0 contains 0 | iterator 0 contains 0\n\
         3,0: true | iterator 0 contains 0 | iterator 0 contains 0\n\
         3,3 apart: true | iterator 0 contains 3 | iterator 1 contains 0\n\
         3,3 common: false | iterator 0 contains 1 | iterator 1 contains 0\n\
         3,1000 apart: true | iterator 1 contains 0 | iterator 0 contains 3\n\
         1000,3 apart: true | iterator 0 contains 3 | iterator 1 contains 0\n\
         3,1000 common: false | iterator 1 contains 0 | iterator 0 contains 1\n\
         1000,3 common: false | iterator 0 contains 1 | iterator 1 contains 0\n\
         same 0: true | iterator 0 contains 0\n\
         same 3: false | iterator 1 contains 1\n\
         set,null: NullPointerException | iterator 0 contains 0\n\
         null,set: NullPointerException | iterator 0 contains 0\n",
    );
}

#[test]
fn reversed_lists_fill_an_array_as_openjdk_does() {
    assert_fixture_parity_all_modes("ReversedToArray", &[]);
}

#[test]
fn tree_map_views_clear_as_openjdk_does() {
    assert_fixture_parity_all_modes("TreeMapClearViews", &[]);
}

#[test]
fn a_tree_map_whose_comparator_throws_is_left_as_openjdk_leaves_it() {
    assert_fixture_parity_all_modes("TreeMapComparisons", &[]);
}

#[test]
fn a_tree_map_asks_an_overridden_size_where_openjdk_does() {
    assert_fixture_parity_all_modes("TreeMapOverriddenSize", &[]);
}

#[test]
fn skip_list_collections_stay_whole_when_a_comparison_throws() {
    assert_fixture_parity_all_modes("SkipListFailures", &[]);
}

#[test]
fn clone_calls_what_openjdk_calls() {
    assert_fixture_parity_all_modes("CloneCalls", &[]);
}

#[test]
fn an_overridden_add_all_may_write_the_arrays_it_is_given() {
    assert_fixture_parity_all_modes("HandedOverCollections", &[]);
}

#[test]
fn empty_sorted_collections_take_a_sorted_source_as_openjdk_does() {
    assert_fixture_parity_all_modes("TreeMapPutAllSorted", &[]);
}

#[test]
fn linked_hash_map_places_nested_insertions_as_openjdk_does() {
    assert_fixture_parity_all_modes("LinkedHashMapPlacement", &[]);
}

#[test]
fn collection_constructors_make_the_calls_openjdk_makes() {
    assert_fixture_parity_all_modes("CollectionConstructorCalls", &[]);
}

#[test]
fn array_deque_copies_keep_their_class() {
    assert_fixture_parity_all_modes("ArrayDequeCopies", &[]);
}

#[test]
fn subclass_copies_and_views_match_openjdk() {
    assert_fixture_parity_all_modes("SubclassCopies", &[]);
}

#[test]
fn collections_changed_through_their_own_views_match_openjdk() {
    assert_fixture_parity_all_modes("ViewsOfItself", &[]);
}

#[test]
fn list_subclasses_see_the_changing_calls_openjdk_makes() {
    assert_fixture_parity_all_modes("OverridesLists", &[]);
}

#[test]
fn queue_subclasses_see_the_changing_calls_openjdk_makes() {
    assert_fixture_parity_all_modes("OverridesQueues", &[]);
}

#[test]
fn set_subclasses_see_the_changing_calls_openjdk_makes() {
    assert_fixture_parity_all_modes("OverridesSets", &[]);
}

#[test]
fn map_subclasses_see_the_changing_calls_openjdk_makes() {
    assert_fixture_parity_all_modes("OverridesMaps", &[]);
}

#[test]
fn bulk_removals_of_an_array_list_ask_and_keep_as_on_openjdk() {
    assert_fixture_parity_all_modes("ArrayListBulkByContains", &[]);
}

/// The JVM can leave an element twice or nowhere here, so this asserts the invariant and not parity.
#[test]
fn a_bulk_removal_that_sees_the_list_change_moves_nothing() {
    let out = run_fixture_natively("ArrayListKeepChanged", &[], &[]);
    assert_eq!(out.lines().count(), 3 * 2 * 6 * 3, "{out}");
    for line in out.lines() {
        assert!(
            line.ends_with(" ConcurrentModificationException intact=true"),
            "{line}"
        );
    }
}

#[test]
fn a_late_binding_spliterator_of_a_changed_list_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamLateBinding", &[]);
}

#[test]
fn a_list_changed_at_the_end_of_a_loop_fails_as_on_openjdk() {
    assert_fixture_parity_all_modes("ListEndChanges", &[]);
}

#[test]
fn walks_over_a_changed_collection_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionWalkChanges", &[]);
}

#[test]
fn a_queue_refuses_to_add_itself() {
    assert_fixture_parity_all_modes("QueueAddsItself", &[]);
}

#[test]
fn tree_map_updates_of_a_null_key_match_openjdk() {
    assert_fixture_parity_all_modes("TreeMapNullKeyUpdates", &[]);
}

#[test]
fn checked_iterators_match_openjdk() {
    assert_fixture_parity_all_modes("CheckedIterators", &[]);
}

#[test]
fn checked_map_entries_match_openjdk() {
    assert_fixture_parity_all_modes("CheckedMapEntries", &[]);
}

#[test]
fn checked_queues_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsCheckedQueues", &[]);
}

#[test]
fn checked_sorted_sets_and_maps_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsCheckedSorted", &[]);
}

#[test]
fn lifo_queue_views_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsLifoQueue", &[]);
}

/// A program that uses the other `Collections` wrappers links none of those that wrap
/// sequenced, navigable or sorted collections and queues, nor the classes made for them.
#[test]
fn only_a_program_that_wraps_sequenced_or_navigable_collections_links_them() {
    let (unoptimized, optimized) =
        assert_fixture_parity_keeping_ir("CollectionsWithoutSequencedChecked");
    for artifacts in [&unoptimized, &optimized] {
        let ir = artifacts.jrt_ir();
        for item in [
            "unmodifiableSequencedCollection",
            "unmodifiableSequencedSet",
            "checkedNavigableSet",
            "checkedNavigableMap",
            "java_util_CheckedNavigableSet",
            "java_util_CheckedNavigableMap",
            "checkedQueue",
            "checkedSortedSet",
            "checkedSortedMap",
            "asLifoQueue",
            "java_util_CheckedQueue",
            "java_util_CheckedSortedSet",
            "java_util_CheckedSortedMap",
            "java_util_LifoQueue",
        ] {
            assert!(!ir.contains(item), "links {item}\n{ir}");
        }
    }
}

#[test]
fn uuids_match_openjdk() {
    assert_fixture_parity_all_modes("Uuids", &[]);
}

#[test]
fn thread_locals_match_openjdk() {
    assert_fixture_parity_all_modes("ThreadLocals", &[]);
}

#[test]
fn atomics_match_openjdk() {
    assert_fixture_parity_all_modes("Atomics", &[]);
}

/// `DoubleAdder`, `LongAccumulator` and `DoubleAccumulator`: every method, the conversions at the
/// ends of each type, functions that throw or change the accumulator while they run, and a
/// function that waits while another thread accumulates.
#[test]
fn adders_and_accumulators_match_openjdk() {
    assert_fixture_parity_all_modes("Adders", &[]);
}

/// Every method of `AtomicIntegerArray` and `AtomicLongArray`, their exceptions, and update
/// functions that change the array themselves.
#[test]
fn atomic_arrays_match_openjdk() {
    assert_fixture_parity_all_modes("AtomicArrays", &[]);
}

/// `AtomicMarkableReference` and `AtomicStampedReference` compare references with `==`,
/// `AbstractOwnableSynchronizer` keeps an owner, and `Executors.unconfigurableExecutorService`
/// passes each call on and hides the executor's other methods.
#[test]
fn atomic_pairs_match_openjdk() {
    assert_fixture_parity_all_modes("AtomicPairs", &[]);
}

/// An atomic's update function that yields while another thread changes the value runs again,
/// so neither update is lost.
#[test]
fn atomic_updates_keep_a_change_made_while_the_function_yields() {
    assert_fixture_parity_all_modes("AtomicRetry", &[]);
}

#[test]
fn locks_match_openjdk() {
    assert_fixture_parity_all_modes("LocksOneThread", &[]);
}

#[test]
fn locks_call_no_override_of_their_own_methods() {
    assert_fixture_parity_all_modes("LocksOverrides", &[]);
}

/// `CountDownLatch` and `Semaphore` on one thread and in a shutdown hook: counts, permits below
/// zero and at the ends of an `int`, the documented exceptions in the order the JVM checks them,
/// interrupts, and waits whose time runs out.
#[test]
fn latches_and_semaphores_match_openjdk() {
    assert_fixture_parity_all_modes("LatchSemaphoreOneThread", &[]);
}

#[test]
fn lock_boundaries_match_openjdk() {
    assert_fixture_parity_all_modes("LocksBoundaries", &[]);
}

/// A call that only another thread could end waits for good on the JVM, so there is no output to
/// match. The lock classes do not yet wait for another thread, and each such call throws an
/// `Error` that names it and the limit.
#[test]
fn locks_that_only_another_thread_could_release_throw_an_error_naming_the_call() {
    let forever = |call: &str| {
        format!(
            "java.lang.Error: {call} would wait for another thread, which these locks do not \
             support yet"
        )
    };
    let expected = [
        format!("await: {}", forever("Condition.await")),
        format!(
            "awaitUninterruptibly: {}",
            forever("Condition.awaitUninterruptibly")
        ),
        format!(
            "write lock while reading: {}",
            forever("ReentrantReadWriteLock.WriteLock.lock")
        ),
        format!(
            "write lockInterruptibly while reading: {}",
            forever("ReentrantReadWriteLock.WriteLock.lock")
        ),
        "false".to_owned(),
        "write tryLock timed while reading: returned".to_owned(),
    ]
    .join("\n");
    assert_eq!(
        run_fixture_natively("LocksWouldWait", &[], &[]).trim_end(),
        expected
    );
}

#[test]
fn concurrent_hash_map_contract_matches_openjdk() {
    assert_fixture_parity_all_modes("ConcurrentHashMapContract", &[]);
}

/// What `put`, `putIfAbsent` and `putAll` of a `ConcurrentHashMap` refuse, return and ask of
/// their keys and sources, also from inside a compute function.
#[test]
fn concurrent_hash_map_puts_match_openjdk() {
    assert_fixture_parity_all_modes("ConcurrentMapPuts", &[]);
}

/// Thousands of keys with one hash code in a `ConcurrentHashMap` are added, found and removed,
/// and a thread writes a key that another is computing.
#[test]
fn long_concurrent_bins_match_openjdk() {
    assert_fixture_parity_all_modes("ConcurrentMapSameHash", &[]);
}

/// Random operations on a `ConcurrentHashMap` whose keys have few hash codes, with functions that
/// change the map and throw, each compared with a list of pairs.
#[test]
fn long_concurrent_bins_match_a_list_of_pairs() {
    assert_eq!(
        run_fixture_natively("ConcurrentMapSameHashModel", &[], &[]).trim_end(),
        "matches the list, one hash code held over 80 keys: true"
    );
}

/// A `ConcurrentHashMap` compute is atomic while its function yields, so another thread's write
/// of the key comes after it; other threads' computations are not recursive; a conditional remove
/// is atomic; a lookup finds its key while another thread grows the table.
#[test]
fn concurrent_hash_map_stays_atomic_when_a_callback_yields() {
    assert_fixture_parity_all_modes("ConcurrentMapYields", &[]);
}

/// Every method of `CopyOnWriteArrayList`, of its sublists and of its reversed views, with the
/// documented exceptions; iterators, and the spliterators of the list and its sublists, keep the
/// elements they were made with; a sublist and its reversed view share their range, and both
/// throw `ConcurrentModificationException` after the list changed behind them.
#[test]
fn copy_on_write_lists_match_openjdk() {
    assert_fixture_parity_all_modes("CopyOnWriteLists", &[]);
}

/// Every method of `CopyOnWriteArraySet`, and callbacks that change the set or throw.
#[test]
fn copy_on_write_sets_match_openjdk() {
    assert_fixture_parity_all_modes("CopyOnWriteSets", &[]);
}

/// An `equals`, a comparator, a function or a collection that changes the list or throws while
/// the list calls it gets the JVM's outcome and leaves the list holding what the callback and
/// the call wrote, never a half-made state. An `equals` that changes the list every time it is
/// called does not keep `addIfAbsent` or `remove` going.
#[test]
fn copy_on_write_lists_stay_whole_when_a_callback_changes_them() {
    assert_fixture_parity_all_modes("CopyOnWriteCallbacks", &[]);
}

/// `addAllAbsent`, of the list and behind a set's `addAll`: which element's `equals` is asked
/// about which, and in what order; that `toArray` is all it calls on the collection, with no
/// monitor held; what a change made by an `equals` or by another thread leaves; and what
/// iterators and sublists made before the call see.
#[test]
fn copy_on_write_add_all_absent_matches_openjdk() {
    assert_fixture_parity_all_modes("CopyOnWriteAbsent", &[]);
}

/// Where OpenJDK 25 departs from the documentation, this library follows the documentation: a
/// reversed view's `remove(Object)` removes an equal element also when the search changed the
/// list, its `toArray(T[])` fills an array that is large enough, its `addAll` checks the index
/// of an empty collection, a sublist's `addAll` fails after a change behind it, and a sublist
/// keeps the size of its range when a `replaceAll` or `sort` callback changed it and was written
/// over. The JVM prints another outcome for each line.
#[test]
fn copy_on_write_views_follow_the_documentation_where_openjdk_does_not() {
    let expected = [
        "reversed remove while equals adds in front: true [K9, K0, K2, K3]",
        "reversed remove while equals removes it: false [K0, K2, K3]",
        "reversed toArray into a larger array: true [K3, K2, K1, K0, null, 6] [K0, K1, K2, K3]",
        "reversed addAll of nothing at a bad index: java.lang.IndexOutOfBoundsException \
         [K0, K1, K2, K3]",
        "reversed sublist addAll of nothing after the list grew: \
         java.util.ConcurrentModificationException [K0, K1, K2, K3, K4]",
        "sublist replaceAll while the function adds to the sublist: 1 [K2] K2 [K0, K1, K2, K3]",
        "sublist sort while the comparator clears the sublist: 2 [K2, K1] K1 [K0, K2, K1, K3]",
        "sublist addAll while toArray adds to the list: \
         java.util.ConcurrentModificationException [K9, K0, K1, K2, K3]",
    ];
    assert_eq!(
        run_fixture_natively("CopyOnWriteDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// Every method of `ConcurrentLinkedQueue` and `ConcurrentLinkedDeque` and of the deque's
/// reversed views, with the documented exceptions and the refusal of null at every entry;
/// iterators and spliterators follow the collection and never throw
/// `ConcurrentModificationException`.
#[test]
fn concurrent_linked_queues_match_openjdk() {
    assert_fixture_parity_all_modes("ConcurrentLinkedMethods", &[]);
}

/// An `equals`, a `toString`, a function or a collection that changes the queue or deque, or
/// throws, while the collection calls it gets the JVM's outcome and leaves the collection whole,
/// with a size that is the number of its elements. Every case makes a finite number of changes;
/// a callback that puts a new element behind the walk on every call keeps it going, here and on
/// the JVM, and no case does that.
#[test]
fn concurrent_linked_queues_stay_whole_when_a_callback_changes_them() {
    assert_fixture_parity_all_modes("ConcurrentLinkedCallbacks", &[]);
}

/// Where the two classes differ from OpenJDK 25 on purpose. No public method of
/// `ConcurrentLinkedQueue` or `ConcurrentLinkedDeque` calls another one that a subclass can
/// override; OpenJDK 25's do in 16 of the 53 calls the fixture makes, such as `add`, which calls
/// `offer`, and the deque's `clear`, which calls `pollFirst`, and its documentation states none
/// of them. A spliterator's split leaves at least one element behind, as `Spliterator` documents
/// for an ordered one; OpenJDK 25's deque, made from a collection of one element, hands that
/// element to the split. `toString` goes on from the element it stands on when that one is
/// removed, where OpenJDK 25 starts over in some cases. The fixture lists what the JVM prints.
#[test]
fn concurrent_linked_queues_differ_from_openjdk_where_intended() {
    let expected = [
        // The JVM prints [next].
        "queue text when the first element removes itself: [actor, next]",
        // The JVM prints [].
        "deque text when its second element clears it: [first, actor]",
        "0 of 53 calls reached another method of the class",
        "queue splits leave an element behind: true",
        "deque splits leave an element behind: true",
    ];
    assert_eq!(
        run_fixture_natively("ConcurrentLinkedDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// `ArrayBlockingQueue`, `LinkedBlockingQueue`, `LinkedBlockingDeque` and `SynchronousQueue` on
/// one thread: every public method, the documented exceptions, timed waits that run out, an
/// interrupt that is already set, and a random run checked against a list after every step.
#[test]
fn blocking_queues_match_openjdk() {
    assert_fixture_parity_all_modes("BlockingQueueMethods", &[]);
}

/// A blocking queue stays whole when an `equals`, a predicate, a consumer or a collection it
/// calls adds to it, takes from it or throws, in the cases where OpenJDK does too.
#[test]
fn blocking_queues_stay_whole_when_a_callback_changes_them() {
    assert_fixture_parity_all_modes("BlockingQueueCallbacks", &[]);
}

/// What this library does where it differs from OpenJDK 25 on the blocking queues. The first
/// nineteen lines are callbacks that change the queue, for which the API promises nothing: the
/// JVM prints another outcome for at least one kind of queue on each, and on fifteen of them it
/// leaves a queue that throws from `toString` or a walk that does not end. Then come an
/// iterator, a `drainTo` whose collection uses the queue or waits for another thread to, and
/// the choices the API leaves open; the JVM's outcome is given beside each.
#[test]
fn blocking_queues_differ_from_openjdk_only_where_listed() {
    let expected = [
        // The JVM's linked queues answer true.
        "contains what equals adds: false [K0, K1, K2, K3, K60, K60, K60, K60]",
        // The JVM's linked deque does not end.
        "contains while equals takes the first: true []",
        // The JVM's linked queue does not end.
        "contains while equals clears: false []",
        // The JVM answers true and its array and linked queues are left broken; its deque does
        // not end.
        "remove while equals takes the first: false []",
        // The JVM answers true and leaves [K2, K3], or a broken linked queue.
        "remove what equals takes: false []",
        // The JVM's linked queue does not end.
        "remove while equals clears: false []",
        // The JVM answers true and leaves [K1], or a broken linked queue.
        "remove while equals clears and adds an equal: false [K7, K1]",
        // The JVM's array queue is left broken, here and on the next five.
        "removeIf while the predicate adds: true [K1, K3, K10, K11, K12, K13]",
        "removeIf while the predicate takes the first: false []",
        "removeIf while the predicate clears: false []",
        "removeIf while the predicate removes what it accepts: false []",
        "removeAll while contains adds: true [K2, K3, K10, K11, K12, K13]",
        "retainAll while contains takes the first: false []",
        // The JVM's array queue passes nulls to the action; its linked queues pass all four.
        "forEach while the action clears: [K0] []",
        // The JVM moves the same four and leaves the queue broken, or throws
        // NullPointerException.
        "drainTo while add takes the next: 4 [K0, K1, K2, K3] []",
        // The JVM moves K0 and three nulls and leaves the queue broken, or throws.
        "drainTo while add clears: 4 [K0, K1, K2, K3] []",
        // The JVM's array and linked queues refuse every offer made during the drain and keep
        // K2 to K7. Here the offers take the room, and the six that the collection did not add
        // have none to come back to.
        "drainTo a full queue while add fills the room: thrown after [K0, K1] [K101, K102, K103, \
         K104, K105, K106, K107, K108]",
        // The JVM's array queue throws NullPointerException; its linked queues pass all four.
        "spliterator while the action removes: [K0, K2] [K0, K2]",
        // The JVM's deque does not end.
        "removeLastOccurrence while equals takes the last: false []",
        // The JVM's array iterator does not see the 2 and its remove throws
        // IllegalStateException after forEachRemaining.
        "array iterator made before an add, then remove: [1, 2] removed [1]",
        "linked iterator made before an add, then remove: [1, 2] removed [1]",
        // The JVM's array queue splits off all ten, and its linked queue one.
        "array split of ten: 5 and 5",
        "linked split of ten: 5 and 5",
        // The JVM's drain holds the queue's lock while the collection adds, and its queue still
        // counts the element: the put waits for itself for good, and the thread that takes
        // cannot run before the drain ends, so a collection that waits for it waits in vain.
        "array drainTo of a full queue of one while add puts to it: 1 [A size 1 room 0] [A2]",
        "array drainTo of one while add waits for a taker: 1 [A] B added, interrupt false; taker \
         B, interrupt false []",
        "array drainTo of one while add waits for a taker and then throws: refused [] B added, \
         interrupt false; taker B, interrupt false [A]",
        "linked drainTo of a full queue of one while add puts to it: 1 [A size 1 room 0] [A2]",
        "linked drainTo of one while add waits for a taker: 1 [A] B added, interrupt false; \
         taker B, interrupt false []",
        "linked drainTo of one while add waits for a taker and then throws: refused [] B added, \
         interrupt false; taker B, interrupt false [A]",
        // The JVM promises no order among the waiters of these three.
        "ArrayBlockingQueue, not fair, three takers: t0 A, interrupt false; t1 B, interrupt \
         false; t2 C, interrupt false",
        "ArrayBlockingQueue, not fair, three adders: A added, interrupt false; B added, \
         interrupt false [A, B] C added, interrupt false [X, Y, A] [B, C]",
        "LinkedBlockingQueue, not fair, three takers: t0 A, interrupt false; t1 B, interrupt \
         false; t2 C, interrupt false",
        "LinkedBlockingQueue, not fair, three adders: A added, interrupt false; B added, \
         interrupt false [A, B] C added, interrupt false [X, Y, A] [B, C]",
        "LinkedBlockingDeque, not fair, three takers: t0 A, interrupt false; t1 B, interrupt \
         false; t2 C, interrupt false",
        "LinkedBlockingDeque, not fair, three adders: A added, interrupt false; B added, \
         interrupt false [A, B] C added, interrupt false [X, Y, A] [B, C]",
        // The JVM's array queue leaves the adders waiting after these three.
        "array removeIf with adders waiting: true A added, interrupt false; B added, interrupt \
         false [A, B]",
        "array retainAll with an adder waiting: true C added, interrupt false [B, C]",
        "array removeAll with an adder waiting: true D added, interrupt false [D]",
        // The JVM serves the last to come first.
        "synchronous queue, not fair, three takers: t0 A, interrupt false; t1 B, interrupt \
         false; t2 C, interrupt false",
        "synchronous queue, not fair, three adders: [D, E, F] D added, interrupt false; E added, \
         interrupt false; F added, interrupt false",
        // On the JVM the poll takes the element back unless the taker has run, and a fair
        // queue's poll gives null.
        "array put then poll with a taker waiting: null 0 t0 A, interrupt false",
        // The waiter is interrupted and then served before it has run: here it returns what it
        // was served with the interrupt set, and on the JVM whichever of the two it sees first
        // wins.
        "array taker interrupted, then an element added: t0 B, interrupt true; t1 C, interrupt \
         false []",
        "array adder interrupted, then room made: XY A added, interrupt true; B added, interrupt \
         false [A, B]",
        "fair array put then poll with a taker waiting: null 0 t0 A, interrupt false",
        "fair array taker interrupted, then an element added: t0 B, interrupt true; t1 C, \
         interrupt false []",
        "fair array adder interrupted, then room made: XY A added, interrupt true; B added, \
         interrupt false [A, B]",
    ];
    assert_eq!(
        run_fixture_natively("BlockingQueueDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// Where this library's `ThreadPoolExecutor` does something else than OpenJDK 25's: an
/// `afterExecute` that throws is called once for its task, `close` waits with no time limit and
/// calls no `awaitTermination` of a subclass, a factory that runs the pool's `Runnable` itself
/// runs nothing, a second run of that `Runnable` returns at once, a task rejected after the
/// queue took it is taken back by identity though an equal one is queued, a factory that submits
/// and shuts down has its thread started for the queued task, a `start` that runs its thread and
/// throws leaves no count behind, and a timed `invokeAny` ends when the executor cancelled what
/// it was given. The fixture says what the JVM does in each case.
#[test]
fn thread_pools_differ_from_openjdk_only_where_listed() {
    let expected = [
        "task",
        "afterExecute null",
        "uncaught: after",
        "close calls [shutdown]",
        "a factory that runs the worker: asked 2 pool 0 active 0 queued 1 completed 0 shutdown \
         false terminating false terminated false",
        "left 1 pool 0 active 0 queued 0 completed 0 shutdown true terminating false terminated \
         true",
        "a second run of a pool thread's task ended: pool 1 active 0 queued 0 completed 1 \
         shutdown false terminating false terminated false",
        "an offer that shuts down, with an equal task queued: later rejected, ran [earlier]",
        "a factory that submits and shuts down: outer rejected, terminated true, ran [inner], \
         asked 1",
        "a start that runs the thread and throws: threw start pool 0 active 0 queued 0 completed \
         1 shutdown true terminating false terminated true, prestart false",
        "invokeAny on an executor that cancels: failed with CancellationException",
    ];
    assert_eq!(
        run_fixture_natively("ThreadPoolDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// Every method of `ConcurrentSkipListMap` and `ConcurrentSkipListSet` and of their key sets,
/// values, entry sets, range views, descending views and views of views, with the documented
/// exceptions, the refusal of null and of a key outside a view's range; the views write through
/// and reverse back to an equal view; the documented spliterator characteristics; and a seeded
/// run of changes beside a `TreeMap` with iterators left open across them, which never throw
/// `ConcurrentModificationException` and show every key that stayed exactly once, in order.
#[test]
fn skip_list_maps_and_sets_match_openjdk() {
    assert_fixture_parity_all_modes("SkipListMethods", &[]);
}

/// A `compareTo`, a comparator, an `equals`, a `toString`, a function or an argument that
/// changes the map or set, or throws, while the collection calls it gets the JVM's outcome and
/// leaves the collection whole: in order, of the size it reports, with every key it shows
/// found. Every case makes a finite number of changes.
#[test]
fn skip_list_maps_and_sets_stay_whole_when_a_callback_changes_them() {
    assert_fixture_parity_all_modes("SkipListCallbacks", &[]);
}

/// Where the two classes differ from OpenJDK 25 on purpose. No public method of
/// `ConcurrentSkipListMap` or `ConcurrentSkipListSet` calls another one that a subclass can
/// override, apart from the set's `equals`, which does as on the JVM. A view works on the
/// mappings and not through the map. OpenJDK 25's reach an overridden method in 61 of the 182
/// calls the fixture makes. The spliterators of range and descending views report what the
/// documentation gives for the map's own views. A spliterator
/// looks for its first element at its first use. An iterator's `next` that a comparison ended
/// with an exception has passed nothing. `values().remove` does not report a mapping that the
/// `equals` it called removed, and `removeAll` and `retainAll` of the values and the entry set
/// leave a mapping whose value the collection replaced while it was asked. The fixture lists
/// what the JVM prints.
#[test]
fn skip_list_maps_and_sets_differ_from_openjdk_where_intended() {
    let expected = [
        "map clone called 1",
        "set equals called 10",
        "2 of 182 calls reached a method of the subclass they are not",
        "a range's key set: ORDERED DISTINCT SORTED NONNULL CONCURRENT",
        "a range's values: ORDERED NONNULL CONCURRENT",
        "a range's entry set: ORDERED DISTINCT SORTED NONNULL CONCURRENT",
        "the descending key set: ORDERED DISTINCT SORTED NONNULL CONCURRENT",
        "the descending map's values: ORDERED NONNULL CONCURRENT",
        "the descending map's entry set: ORDERED DISTINCT SORTED NONNULL CONCURRENT",
        "a set's range: ORDERED DISTINCT SORTED NONNULL CONCURRENT",
        "a set's descending set: ORDERED DISTINCT SORTED NONNULL CONCURRENT",
        "the descending entry set's order: 1",
        "a spliterator made before the elements gives [1, 2, 3]",
        "an iterator whose step met a comparison that throws throws, and then gives 30",
        "values().remove of a value whose mapping its equals removed: false {1=one, 3=three}",
        "values().removeAll when the collection gives the key another value: false {1=keep, 2=b}",
        "values().retainAll when the collection gives the key another value: false {1=keep, 2=b}",
        "entrySet().removeAll when the collection gives the key another value: false {1=keep, 2=b}",
        "entrySet().retainAll when the collection gives the key another value: false {1=keep, 2=b}",
    ];
    assert_eq!(
        run_fixture_natively("SkipListDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

#[test]
fn concurrent_map_defaults_match_openjdk() {
    assert_fixture_parity_all_modes("ConcurrentMapDefaults", &[]);
}

#[test]
fn copy_of_identity_matches_openjdk() {
    assert_fixture_parity_all_modes("CopyOfIdentity", &[]);
}

#[test]
fn unmodifiable_stream_results_match_openjdk() {
    assert_fixture_parity_all_modes("UnmodifiableStreamResults", &[]);
}

#[test]
fn stream_empty_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamEmpty", &[]);
}

#[test]
fn empty_sorted_collections_match_openjdk() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("CollectionsEmptySorted");
    assert!(
        optimized
            .java_ir()
            .contains("java/util/EmptySortedCollections"),
        "{}",
        optimized.java_ir()
    );
}

/// A program that uses `Collections` and sorted sets without asking for an empty sorted
/// collection links neither the two it would share nor the tree wrappers they are made from.
#[test]
fn only_a_program_that_uses_an_empty_sorted_collection_links_one() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("CollectionsWithoutSortedEmpties");
    let ir = optimized.jrt_ir();
    for class in [
        "java_util_EmptySortedCollections",
        "java_util_UnmodifiableNavigableSet",
        "java_util_UnmodifiableNavigableMap",
    ] {
        assert!(!ir.contains(class), "links {class}\n{ir}");
    }
}

#[test]
fn collections_empty_and_singleton_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsEmptyAndSingleton", &[]);
}

#[test]
fn collections_empty_traversals_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsEmptyIterators", &[]);
}

#[test]
fn enumeration_adapters_match_openjdk() {
    assert_fixture_parity_all_modes("EnumerationAdapters", &[]);
}

#[test]
fn tree_map_range_views_match_openjdk() {
    assert_fixture_parity_all_modes("TreeMapRangeViews", &[]);
}

/// A TreeMap or TreeSet view checks a key against its bounds with the same receivers, arguments
/// and number of calls as the JVM, for natural ordering and for a comparator.
#[test]
fn tree_map_range_checks_compare_as_openjdk() {
    assert_fixture_parity_all_modes("TreeMapRangeCompare", &[]);
}

/// Each default method of `Map`, `ConcurrentMap` and `NavigableMap` calls the map's own methods
/// in the JVM's order, for a present key, an absent key and a key mapped to null.
#[test]
fn map_default_methods_call_what_the_jvm_calls() {
    assert_fixture_parity_all_modes("MapDefaultCalls", &[]);
}

/// `SortedMap.reversed()` gives a map that is not navigable a view in the opposite order whose
/// writes reach the map, a synchronized sorted map's view locks as on the JVM, and each of the
/// three `reversed()` descriptors resolves as it does there.
#[test]
fn sorted_map_reversed_matches_openjdk() {
    assert_fixture_parity_all_modes("SortedMapReversed", &[]);
}

/// The view `SortedMap.reversed()` gives a map that is itself a range answers for a bound outside
/// that range, a range of the view refuses its own excluded bound as a bound, and the view's
/// iterator visits a key put ahead of it.
#[test]
fn sorted_map_reversed_meets_ranges_as_openjdk() {
    assert_fixture_parity_all_modes("SortedMapReversedRange", &[]);
}

/// A callback that adds or removes a key makes the operation throw as on the JVM, a null key on an
/// empty map reaches the callback, and the operations call the methods of a subclass the JVM calls.
#[test]
fn tree_map_callbacks_that_change_the_map_match_openjdk() {
    assert_fixture_parity_all_modes("TreeMapCallbackCompare", &[]);
}

#[test]
fn tree_map_navigation_matches_openjdk() {
    assert_fixture_parity_all_modes("TreeMapNavigation", &[]);
}

#[test]
fn most_used_collection_members_match_openjdk() {
    assert_fixture_parity_all_modes("MembersCollections", &[]);
}

#[test]
fn collection_and_map_contracts_match_openjdk() {
    assert_fixture_parity_all_modes("UtilContracts", &[]);
}

#[test]
fn collection_wrappers_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionWrappers", &[]);
}

/// `Hashtable`'s compute family, `forEach` and `replaceAll` throw when their function changes the
/// table, follow the JVM's null rules, and visit entries in the JVM's order.
#[test]
fn hashtable_defaults_match_openjdk() {
    assert_fixture_parity_all_modes("HashtableDefaults", &[]);
}

/// Every operation of `Hashtable` and `Properties` calls `hashCode` and `equals` on the program's
/// keys and values as on the JVM.
#[test]
fn hashtable_calls_match_openjdk() {
    assert_fixture_parity_all_modes("HashtableCalls", &[]);
}

/// A walk of a `Properties` that changes the table completes, and a `compute` method's function may
/// change it, where a `Hashtable` throws.
#[test]
fn properties_walks_survive_changes_as_on_openjdk() {
    assert_fixture_parity_all_modes("PropertiesWalk", &[]);
}

/// Every `Properties` method that writes refuses or accepts a null argument as the JVM does, also
/// during a computation.
#[test]
fn properties_writes_take_null_arguments_as_the_jvm_does() {
    assert_fixture_parity_all_modes("PropertiesComputeNulls", &[]);
}

/// A write during a computation is refused for the keys the JVM refuses it for, with the same
/// calls on them.
#[test]
fn properties_refuses_recursive_writes_like_the_jvm() {
    assert_fixture_parity_all_modes("PropertiesComputeGuard", &[]);
}

/// Two computations of a `Properties` that overlap on two threads each give up their own guard.
/// Keys apart answer as on the JVM. Keys of one hash code, and one key used twice, make the JVM
/// wait forever, so the fixture compares those with fixed answers.
#[test]
fn overlapping_properties_computations_keep_each_key_once() {
    assert_fixture_parity_all_modes("PropertiesComputeOverlap", &[]);
    let output = run_fixture_natively("PropertiesComputeOverlap", &[("OVERLAP", "1")], &[]);
    assert_eq!(
        output.trim_end(),
        "900 cases of one hash code\n900 cases of one key"
    );
}

/// A `Properties` that grows asks a new key for its hash code once, and a `Hashtable` twice, as on
/// the JVM, and each writing operation makes the JVM's calls of `hashCode` and `equals`.
#[test]
fn growth_asks_a_key_as_often_as_on_openjdk() {
    assert_fixture_parity_all_modes("PropertiesGrowthCalls", &[]);
}

/// A `Properties` write that waits while another thread computes keeps each key once. Where the JVM
/// does not wait forever it is compared with; the rest has fixed answers.
#[test]
fn a_write_that_waits_keeps_each_key_once() {
    assert_fixture_parity_all_modes("PropertiesWriteOverlap", &[]);
    let output = run_fixture_natively("PropertiesWriteOverlap", &[("OVERLAP", "1")], &[]);
    let expected = [
        "3168 cases, 2256 waited, 0 failures",
        "every search put: ConcurrentModificationException after 16, size 1",
        "ends during the check, put: IllegalStateException [k=c], ended first true",
        "put compared 2, size 10",
        "every search putIfAbsent: ConcurrentModificationException after 32, size 1",
        "ends during the check, putIfAbsent: IllegalStateException [k=c], ended first true",
        "putIfAbsent compared 3, size 10",
        "every search computeIfAbsent: ConcurrentModificationException after 32, size 1",
        "ends during the check, computeIfAbsent: IllegalStateException [k=c], ended first true",
        "computeIfAbsent compared 2, size 10",
        "every search compute: ConcurrentModificationException after 16, size 1",
        "ends during the check, compute: IllegalStateException [k=c], ended first true",
        "compute compared 2, size 10",
        "every search merge: ConcurrentModificationException after 16, size 1",
        "ends during the check, merge: IllegalStateException [k=c], ended first true",
        "merge compared 2, size 10",
        "every search putAll: ConcurrentModificationException after 16, size 1",
        "ends during the check, putAll: IllegalStateException [k=c], ended first true",
        "putAll compared 2, size 10",
    ];
    assert_eq!(output.lines().collect::<Vec<_>>(), expected);
}

#[test]
fn a_properties_key_is_free_however_its_calculation_ends() {
    assert_fixture_parity_all_modes("PropertiesGuardExits", &[]);
}

/// A write that compares a value acts on the mapping also when that `equals` put another value
/// there, as on the JVM.
#[test]
fn a_value_replaced_by_its_own_equals_is_written_over_as_on_openjdk() {
    assert_fixture_parity_all_modes("PropertiesValueReplaced", &[]);
}

/// The text of a `Properties` and of its views is whole when a `toString` changes the table.
#[test]
fn properties_text_survives_a_to_string_that_changes_the_table() {
    assert_fixture_parity_all_modes("PropertiesText", &[]);
}

/// A clone of a `Properties` or `Hashtable` holds the same mappings apart from the original.
#[test]
fn properties_and_hashtable_clones_are_apart() {
    assert_fixture_parity_all_modes("PropertiesClone", &[]);
}

/// An entry of `Properties` answers as before after its mapping was removed.
#[test]
fn a_removed_properties_entry_keeps_its_key_and_value() {
    assert_fixture_parity_all_modes("PropertiesEntryRemoved", &[]);
}

/// `removeAll` walks the set or its argument as the JVM does, so a `null` in either is refused or
/// passed over alike.
#[test]
fn remove_all_meets_a_null_where_openjdk_does() {
    assert_fixture_parity_all_modes("RemoveAllNull", &[]);
}

/// `Properties.load` reads backslashes, escapes and continuations as the JVM does, and refuses a
/// malformed escape with its message.
#[test]
fn properties_load_escapes_match_openjdk() {
    assert_fixture_parity_all_modes("PropertiesLoadEscapes", &[]);
}

/// An entry that has left a `Hashtable` answers as on the JVM.
#[test]
fn hashtable_removed_entry_matches_openjdk() {
    assert_fixture_parity_all_modes("HashtableRemovedEntry", &[]);
}

/// `Vector.removeRange` refuses and accepts the ranges the JVM does.
#[test]
fn vector_remove_range_matches_openjdk() {
    assert_fixture_parity_all_modes("VectorRemoveRange", &[]);
}

/// The calls of the small java.util set that part from OpenJDK 25, each by name: `copyOfRange` of a
/// null array, `unread` with a bad range, a closed subclass stream, short and long arrays for a
/// parallel `toArray`, and a closed standard input.
#[test]
fn small_java_util_calls_differ_from_openjdk_where_listed() {
    let expected = [
        "reader unread -1: ArrayIndexOutOfBoundsException",
        "reader rest -1: qpXYZ",
        "reader unread -5: ArrayIndexOutOfBoundsException",
        "reader rest -5: qpXYZ",
        "reader unread -2147483648: ArrayIndexOutOfBoundsException",
        "reader rest -2147483648: qpXYZ",
        "stream unread 0 -1: IndexOutOfBoundsException",
        "stream unread 0 -1 rest: qpXYZ",
        "stream unread -1 0: IndexOutOfBoundsException",
        "stream unread -1 0 rest: qpXYZ",
        "stream unread 3 0: IndexOutOfBoundsException",
        "stream unread 3 0 rest: qpXYZ",
        "stream unread -1 1: IndexOutOfBoundsException",
        "stream unread -1 1 rest: qpXYZ",
        "stream unread 0 9: IndexOutOfBoundsException",
        "stream unread 0 9 rest: qpXYZ",
        "stream unread 0 -2147483648: IndexOutOfBoundsException",
        "stream unread 0 -2147483648 rest: qpXYZ",
        "subclass closed: Bad file descriptor",
        "subclass closed: Bad file descriptor",
        "parallel list -3: IllegalStateException",
        "parallel list -1: IllegalStateException",
        "parallel list 2: 6",
        "parallel hash set -3: IllegalStateException",
        "parallel hash set -1: IllegalStateException",
        "parallel hash set 2: 6",
        "parallel linked set -3: IllegalStateException",
        "parallel linked set -1: IllegalStateException",
        "parallel linked set 2: 6",
        "parallel tree set limit -3: IllegalStateException",
        "parallel tree set limit -1: IllegalStateException",
        "parallel tree set limit 2: 5",
        "parallel distinct -3: IndexOutOfBoundsException",
        "parallel distinct -1: IndexOutOfBoundsException",
        "parallel distinct 2: 6",
        "parallel distinct map -3: IndexOutOfBoundsException",
        "parallel distinct map -1: IndexOutOfBoundsException",
        "parallel distinct map 2: 6",
        "parallel distinct sorted -3: IndexOutOfBoundsException",
        "parallel distinct sorted -1: IndexOutOfBoundsException",
        "parallel distinct sorted 2: 6",
        "closed descriptor System.in.available: 0",
        "closed descriptor System.in.read: Bad file descriptor",
    ];
    let (_workdir, program) = build_fixture_natively("SmallSetDifferences");
    let run = |args: &[&str]| {
        let out = Command::new(&program)
            .args(args)
            .test_output("SmallSetDifferences");
        assert!(out.status.success(), "SmallSetDifferences failed: {out:?}");
        String::from_utf8(out.stdout).expect("UTF-8 output")
    };
    assert_eq!(run(&[]).trim_end(), expected.join("\n"));
    assert_eq!(
        run(&["close"]).trim_end(),
        "after System.in.close valid: false"
    );
}

/// A null array is reported before the size of its copy.
#[test]
fn array_copy_of_null_matches_openjdk() {
    assert_fixture_parity_all_modes("ArrayCopyOfNull", &[]);
}

/// `Properties.equals` asks the argument, its entries, the keys and the values what the JVM asks,
/// and answers as the JVM does when a call throws or changes the table.
#[test]
fn properties_equals_matches_openjdk() {
    assert_fixture_parity_all_modes("PropertiesEquals", &[]);
}

/// A `Hashtable` whose keys' `hashCode` and `equals` change it keeps every key it holds findable,
/// once, and counted.
#[test]
fn hashtable_stays_consistent_when_a_callback_changes_it() {
    assert_eq!(
        run_fixture_natively("HashtableChanges", &[], &[]).trim_end(),
        "consistent, over 30 keys held: true, changed from inside: true"
    );
}

/// Every method of `Hashtable` and `Properties` that searches, while the `equals` of a key or value
/// changes the table, answers as a call made after mappings were added or removed does: `size()`
/// counts the mappings, and a call ends also when `equals` changes the table every time, after the
/// comparisons listed. The JVM's `Hashtable` breaks on this program, so the answers are fixed.
#[test]
fn a_search_survives_an_equals_that_changes_the_table() {
    let output = run_fixture_natively("HashtableEqualsChanges", &[], &[]);
    let expected = [
        "1456 cases",
        "Hashtable put back every time, refused: [compute d, compute null d, computeIfAbsent d, computeIfPresent d, computeIfPresent null d, containsKey d, entrySet contains b, entrySet contains d, entrySet remove b, entrySet remove d, get d, getOrDefault d, keySet contains d, keySet remove d, merge d, merge null d, put d, putIfAbsent d, remove d, remove other b, remove other d, remove value b, remove value d, replace d, replace other d, replace value d, values remove b, values remove d]",
        "Hashtable add every time, refused: [values remove b, values remove d]",
        "Hashtable grow every time, refused: [values remove b, values remove d]",
        "Hashtable remove every time, refused: [values remove b, values remove d]",
        "Hashtable clear and put every time, refused: [compute d, compute null d, computeIfAbsent d, computeIfPresent d, computeIfPresent null d, containsKey d, entrySet contains d, entrySet remove d, get d, getOrDefault d, keySet contains d, keySet remove d, merge d, merge null d, put d, putIfAbsent d, remove d, remove other b, remove other d, remove value d, replace d, replace other d, replace value d, values remove b, values remove d]",
        "Properties put back every time, refused: [compute b, compute d, compute null b, compute null d, computeIfAbsent b, computeIfAbsent d, computeIfPresent b, computeIfPresent d, computeIfPresent null b, computeIfPresent null d, containsKey b, containsKey d, entrySet contains b, entrySet contains d, entrySet remove b, entrySet remove d, get b, get d, getOrDefault b, getOrDefault d, keySet contains b, keySet contains d, keySet remove b, keySet remove d, merge b, merge d, merge null b, merge null d, put b, put d, putIfAbsent b, putIfAbsent d, remove b, remove d, remove other b, remove other d, remove value b, remove value d, replace b, replace d, replace other b, replace other d, replace value b, replace value d, values remove b]",
        "Properties add every time, refused: []",
        "Properties grow every time, refused: []",
        "Properties remove every time, refused: []",
        "Properties clear and put every time, refused: [compute b, compute d, compute null b, compute null d, computeIfAbsent b, computeIfAbsent d, computeIfPresent b, computeIfPresent d, computeIfPresent null b, computeIfPresent null d, containsKey b, containsKey d, entrySet contains b, entrySet contains d, entrySet remove b, entrySet remove d, get b, get d, getOrDefault b, getOrDefault d, keySet contains b, keySet contains d, keySet remove b, keySet remove d, merge b, merge d, merge null b, merge null d, put b, put d, putIfAbsent b, putIfAbsent d, remove b, remove d, remove other b, remove other d, remove value b, remove value d, replace b, replace d, replace other b, replace other d, replace value b, replace value d, values remove b]",
        "520 cases",
        "Hashtable b: 1 comparisons, answers: [get, getOrDefault, containsKey, put, putIfAbsent, replace, replace value, replace other, remove, computeIfAbsent, computeIfPresent, computeIfPresent null, compute, compute null, merge, merge null, keySet contains, keySet remove]",
        "Hashtable b: 16 comparisons, refused: [remove value, remove other, entrySet contains, entrySet remove]",
        "Hashtable d: 16 comparisons, refused: [get, getOrDefault, containsKey, put, putIfAbsent, replace, replace value, replace other, remove, remove value, remove other, computeIfAbsent, computeIfPresent, computeIfPresent null, compute, compute null, merge, merge null, keySet contains, keySet remove, entrySet contains, entrySet remove]",
        "Properties b: 16 comparisons, refused: [put, replace, replace value, replace other, remove, remove value, remove other, computeIfPresent, computeIfPresent null, compute, compute null, merge, merge null, keySet remove, entrySet contains, entrySet remove]",
        "Properties b: 17 comparisons, refused: [putIfAbsent, computeIfAbsent]",
        "Properties b: 32 comparisons, refused: [get, getOrDefault, containsKey, keySet contains]",
        "Properties d: 16 comparisons, refused: [put, replace, replace value, replace other, remove, remove value, remove other, computeIfPresent, computeIfPresent null, compute, compute null, merge, merge null, keySet remove, entrySet contains, entrySet remove]",
        "Properties d: 17 comparisons, refused: [putIfAbsent, computeIfAbsent]",
        "Properties d: 32 comparisons, refused: [get, getOrDefault, containsKey, keySet contains]",
    ];
    assert_eq!(output.lines().collect::<Vec<_>>(), expected);
}

/// The `hashCode` and the views' `toString` of a `Hashtable` or `Properties` that a key or value
/// changes, or that holds itself, and the calls made on a subclass and on keys, match the JVM's.
#[test]
fn hashtable_views_and_hash_code_survive_callbacks_as_on_openjdk() {
    assert_fixture_parity_all_modes("HashtableCallbackChanges", &[]);
}

/// `equals` and `hashCode` of every set, map and list against one with a null or an element of
/// another type answer or throw as on the JVM.
#[test]
fn collection_equals_takes_nulls_and_other_types_as_openjdk_does() {
    assert_fixture_parity_all_modes("CollectionEqualsForeign", &[]);
}

/// The text of a `Hashtable` that holds itself, and the set of `stringPropertyNames`, match the JVM's.
#[test]
fn a_hashtable_holds_itself_as_openjdks_does() {
    assert_fixture_parity_all_modes("HashtableHoldsItself", &[]);
}

/// A `Properties` search for a value answers as on the JVM when `equals` changes the table, with and
/// without threads.
#[test]
fn properties_contains_answers_alike_with_and_without_threads() {
    assert_fixture_parity_all_modes("PropertiesContainsChanges", &[]);
    assert_fixture_parity_all_modes("PropertiesContainsThreads", &[]);
}

/// A key that a subclass's `rehash()` puts while it is being added is held once.
#[test]
fn a_rehash_that_puts_the_added_key_leaves_it_once() {
    assert_eq!(
        run_fixture_natively("HashtableRehashPuts", &[], &[]).trim_end(),
        "48 cases"
    );
}

/// After a `hashCode` that threw or grew the table, `Hashtable.hashCode` still sums the mappings,
/// and `clone` compares no keys of a long chain.
#[test]
fn hashtable_callback_differences_are_as_recorded() {
    assert_eq!(
        run_fixture_natively("HashtableCallbackDifferences", &[], &[]).trim_end(),
        "threw\n\
         after the throw: 110\n\
         grown during: 110, after: true\n\
         cleared during, one place: true\n\
         clone of 8: 8 keys, 8 hashCode, 28 equals\n\
         clone of 9: 9 keys, 9 hashCode, 0 equals\n\
         clone of 20000: 20000 keys, 20000 hashCode, 0 equals"
    );
}

/// Which monitor each public method of `Vector`, `Stack`, `Hashtable`, `Properties`, the
/// synchronized wrappers and their views takes, and whether its callbacks run under it, row for
/// row against the JVM's lock map.
#[test]
fn synchronized_collections_lock_what_the_jvm_locks() {
    assert_fixture_parity_all_modes("LockMapCollections", &[]);
}

/// Every public method of the sorted and navigable synchronized wrappers and their views takes
/// the monitor the JVM's lock map shows.
#[test]
fn sorted_synchronized_wrappers_lock_what_the_jvm_locks() {
    assert_fixture_parity_all_modes("LockMapSorted", &[]);
}

/// A call through a `Collections.synchronized*` wrapper or one of its views is one step to another
/// thread even when its callback yields, and so is a walk made under the wrapper's lock.
#[test]
fn synchronized_wrappers_stay_atomic_when_a_callback_yields() {
    assert_fixture_parity_all_modes("SynchronizedWrappersYield", &[]);
}

/// A `Vector`, `Hashtable` or `Properties` call whose callback yields is one step to another
/// thread wherever the JVM holds the monitor across the callback, and a `Properties` read that
/// yields still finds its key while another thread grows the table.
#[test]
fn synchronized_collections_stay_atomic_when_a_callback_yields() {
    assert_fixture_parity_all_modes("CollectionCallbacksYield", &[]);
}

/// `Properties.store`, `save`, `storeToXML`, `loadFromXML` and `list(PrintWriter)` write and
/// read the JVM's text, refuse what the JVM refuses, and hold the table's monitor where the JVM
/// holds it for what the API documentation promises: every read of an XML document.
#[test]
fn properties_store_and_load_match_openjdk() {
    assert_fixture_parity_all_modes("PropertiesStoreLoad", &[]);
}

#[test]
fn properties_store_calls_match_openjdk() {
    assert_fixture_parity_all_modes("PropertiesStoreCalls", &[]);
}

/// Where `Properties` differs from the JVM on purpose (decision 0137): stream callbacks
/// of `store` and `storeToXML` run outside the monitor, malformed UTF-8 is refused with
/// `InvalidPropertiesFormatException`, a failed load keeps every entry before the failure, a raw
/// four-byte character is read, and the stream is closed once. The fixture notes the JVM's
/// output for each.
#[test]
fn properties_xml_differs_from_openjdk_where_intended() {
    let expected = concat!(
        "== stream callbacks run outside the monitor\n",
        "store(Writer) [-, -flush]\n",
        "store(OutputStream) [-, -flush]\n",
        "storeToXML [-, -flush]\n",
        "== malformed UTF-8 is refused\n",
        "trailing byte FF: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "trailing bytes F0 9F 98: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "byte FF in a value: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "bytes F0 9F 98 in a value: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "bytes F4 90 80 80 in a value: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "lone byte 80: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "overlong C0 AF: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "encoded surrogate ED A0 80: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "C3 before <: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "== a failed load keeps the entries before the failure\n",
        "byte F5 at 3000: java.util.InvalidPropertiesFormatException, kept 108\n",
        "byte F5 at 5000: java.util.InvalidPropertiesFormatException, kept 182\n",
        "byte F5 at 9000: java.util.InvalidPropertiesFormatException, kept 330\n",
        "== a raw four-byte character is read\n",
        "key k<d83d><de00> value v<d83d><de00>\n",
        "== the stream is closed once\n",
        "read: ok {a=1, pre=x} closed 1\n",
        "refused: java.util.InvalidPropertiesFormatException {a=1, pre=x} closed 1\n",
        "unsupported encoding: java.io.UnsupportedEncodingException: NOPE {pre=x} closed 1\n",
        "read, close throws: java.io.IOException: close 1 {a=1, pre=x} closed 1\n",
        "refused, close throws: java.util.InvalidPropertiesFormatException (suppressed close 1) {a=1, pre=x} closed 1\n",
        "read fails, close throws IllegalStateException: java.io.IOException: read (the read's) suppressed [java.lang.IllegalStateException: close] {a=1}\n",
    );
    assert_eq!(
        run_fixture_natively("PropertiesXmlDifferences", &[], &[]),
        expected
    );
}

#[test]
fn map_key_set_remove_matches_openjdk() {
    assert_fixture_parity_all_modes("MapKeySetRemove", &[]);
}

#[test]
fn collections_sort_matches_openjdk() {
    assert_fixture_parity_all_modes("CollectionsSort", &[]);
}

#[test]
fn checked_collections_match_openjdk() {
    assert_fixture_parity_all_modes("CheckedCollections", &[]);
}

#[test]
fn checked_map_methods_match_openjdk() {
    assert_fixture_parity_all_modes("CheckedMapMethods", &[]);
    assert_fixture_parity_all_modes("CheckedMapPutAll", &[]);
}

#[test]
fn equals_receiver_matches_openjdk() {
    assert_fixture_parity_all_modes("EqualsReceiver", &[]);
}

#[test]
fn collections_rotate_matches_openjdk() {
    assert_fixture_parity_all_modes("CollectionsRotate", &[]);
}

/// On the JVM a long `LinkedList` rotated by `Integer.MIN_VALUE` is in another order.
#[test]
fn a_rotation_by_any_distance_follows_the_documented_formula() {
    assert_native_output_all_modes("RotateByExtremes", "0 wrong\n");
}

#[test]
fn array_deque_iterator_remove_matches_openjdk() {
    assert_fixture_parity_all_modes("ArrayDequeIteratorRemove", &[]);
}

#[test]
fn library_array_copies_match_openjdk_at_every_position() {
    assert_fixture_parity_all_modes("ArrayCopies", &[]);
}

#[test]
fn iterator_fail_fast_matches_openjdk() {
    assert_fixture_parity_all_modes("IteratorFailFast", &[]);
}

#[test]
fn collections_long_lists_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsLongLists", &[]);
}

#[test]
fn linked_list_iterators_match_openjdk() {
    assert_fixture_parity_all_modes("LinkedListIterators", &[]);
}

#[test]
fn optional_or_else_throw_matches_openjdk() {
    assert_fixture_parity_all_modes("OptionalOrElseThrow", &[]);
}

#[test]
fn optional_members_match_openjdk() {
    assert_fixture_parity_all_modes("OptionalMembers", &[]);
}

#[test]
fn collections_binary_search_matches_openjdk() {
    assert_fixture_parity_all_modes("CollectionsBinarySearch", &[]);
}

#[test]
fn maps_and_lists_that_grow_or_change_under_a_call_match_openjdk() {
    assert_fixture_parity_all_modes("MapListChangeEdges", &[]);
}

#[test]
fn collections_reverse_and_rotate_match_openjdk() {
    assert_fixture_parity_all_modes("CollectionsReverseRotate", &[]);
}

#[test]
fn abstract_collection_to_array_matches_openjdk() {
    assert_fixture_parity_all_modes("AbstractCollectionToArray", &[]);
}

#[test]
fn tree_map_null_keys_match_openjdk() {
    assert_fixture_parity_all_modes("TreeMapNullKeys", &[]);
}

#[test]
fn stream_source_modification_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamSourceModification", &[]);
}

#[test]
fn linked_hash_map_access_order_matches_openjdk() {
    assert_fixture_parity_all_modes("LinkedHashMapAccessOrder", &[]);
}

#[test]
fn random_sequences_match_openjdk() {
    assert_fixture_parity_all_modes("RandomSequences", &[]);
}

/// Factories, combining methods and stream operations refuse a null argument when the JVM does.
#[test]
fn null_arguments_are_refused_where_openjdk_refuses_them() {
    assert_fixture_parity_all_modes("NullArguments", &[]);
}

/// A stream accepts one operation: a second one, or any after `close`, throws.
#[test]
fn stream_state_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamState", &[]);
}

/// `Stream.toArray` refuses a generator's array of another length only where the JVM does.
#[test]
fn stream_to_array_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamToArray", &[]);
}

/// Each element passes through the stages in turn, short-circuits stop reading the source,
/// and `sorted` waits for all of its input.
#[test]
fn stream_laziness_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamLaziness", &[]);
}

/// A program's gatherers: when each function runs, what ends the source early, and the
/// stream's use, close and argument rules.
#[test]
fn a_programs_gatherers_match_openjdk() {
    assert_fixture_parity_all_modes("StreamGather", &[]);
}

/// Composed gatherers: what a push returns once a later stage has stopped, whose `andThen` two
/// gathers in a row call, and when the functions of the two are read.
#[test]
fn composed_gatherers_match_openjdk() {
    assert_fixture_parity_all_modes("StreamGatherChains", &[]);
}

/// What `mapMulti` passes on once the end has enough, and what each stage does with it.
#[test]
fn map_multi_passes_on_all_of_one_call_as_on_openjdk() {
    assert_fixture_parity_all_modes("StreamMapMulti", &[]);
}

/// When stages, actions and finishers run, and when a second natural `sorted()` is left out.
#[test]
fn stream_stages_run_in_the_order_openjdk_runs_them() {
    assert_fixture_parity_all_modes("StreamStageOrder", &[]);
}

/// Which finishers run when a gathered stream is a half of `concat` or inside `flatMap`.
#[test]
fn gatherer_finishers_under_concat_and_flat_map_match_openjdk() {
    assert_fixture_parity_all_modes("StreamGatherEnds", &[]);
}

/// A pulled `concat` gives all of its first half before it reads the second.
#[test]
fn a_pulled_concat_reads_its_second_half_after_the_first_as_on_openjdk() {
    assert_fixture_parity_all_modes("StreamConcatPulled", &[]);
}

/// The windows, fold, scan, `Gatherer`'s factories and defaults, and `andThen`.
#[test]
fn the_built_in_gatherers_match_openjdk() {
    assert_fixture_parity_all_modes("StreamGatherersBuiltIn", &[]);
}

#[test]
fn stream_operations_match_openjdk() {
    assert_fixture_parity_all_modes("StreamOperations", &[]);
}

/// An `ArrayList` changed during a stream throws where and when the JVM throws.
#[test]
fn stream_modification_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamModification", &[]);
}

/// `count()` on a sized stream skips `map`.
#[test]
fn stream_map_count_matches_openjdk() {
    assert_fixture_parity_all_modes("StreamMapCount", &[]);
}

#[test]
fn optional_and_statistics_text_matches_openjdk() {
    assert_fixture_parity_all_modes("OptionalAndStatisticsText", &[]);
}

#[test]
fn collector_characteristics_match_openjdk() {
    assert_fixture_parity_all_modes("CollectorCharacteristics", &[]);
}

#[test]
fn collector_results_match_openjdk() {
    assert_fixture_parity_all_modes("CollectorResults", &[]);
}

#[test]
fn collectors_grouping_match_openjdk() {
    assert_fixture_parity_all_modes("CollectorsGrouping", &[]);
}

#[test]
fn stream_list_sources_match_openjdk() {
    assert_fixture_parity_all_modes("StreamListSources", &[]);
}

/// LongStream's sources, stages and terminal operations, including ranges past the int range,
/// a count that traverses when the range's size does not fit in a long, and average over an
/// overflowed sum.
#[test]
fn long_stream_operations_match_openjdk() {
    assert_fixture_parity_all_modes("LongStreamOperations", &[]);
}

/// DoubleStream's ordering and equality for NaN and negative zero, its compensated sums, and
/// the statistics text.
#[test]
fn double_stream_operations_match_openjdk() {
    assert_fixture_parity_all_modes("DoubleStreamOperations", &[]);
}

/// The conversions between object, int, long and double streams.
#[test]
fn primitive_stream_bridges_match_openjdk() {
    assert_fixture_parity_all_modes("PrimitiveStreamBridges", &[]);
}

/// Which summation scheme DoubleStream.sum and DoubleSummaryStatistics follow, and which merge
/// rule combine follows, against candidates the fixture computes itself.
#[test]
fn double_stream_sum_matches_openjdk() {
    assert_fixture_parity_all_modes("DoubleStreamSum", &[]);
}

#[test]
fn stream_interface_defaults_match_openjdk() {
    assert_fixture_parity_all_modes("StreamInterfaceDefaults", &[]);
}

#[test]
fn arrays_fill_writes_its_range_as_openjdk_does() {
    assert_fixture_parity_all_modes("ArraysFill", &[]);
}

/// What a PriorityQueue holds after its comparator threw halfway through a sift, and which
/// element remove() still takes after next() has thrown.
#[test]
fn priority_queue_state_after_a_throw_matches_openjdk() {
    assert_fixture_parity_all_modes("PriorityQueueAfterThrow", &[]);
}

/// LinkedList's iterators, after modCount fell as well as after it rose.
#[test]
fn linked_list_iterators_fail_on_any_change_of_mod_count() {
    assert_fixture_parity_all_modes("LinkedListVersionChecks", &[]);
}

/// Removal from a HashMap, a LinkedHashMap and their views when equals() changes the map during
/// the call.
#[test]
fn map_removal_during_equals_matches_openjdk() {
    assert_fixture_parity_all_modes("MapRemoveDuringEquals", &[]);
}

/// Where the same removals part from OpenJDK 25 on purpose: the entry that matched leaves the map
/// if it is still there, no other does, and the size stays the number of entries. The JVM reports a
/// size of -1 after `clear`, counts an entry out twice, keeps the entry of a map that grew or that
/// lost the one ahead of it, and drops the mapping that replaced the matched one.
#[test]
fn map_removal_during_equals_differs_from_openjdk_where_intended() {
    let mut expected = Vec::new();
    for kind in ["hash", "linked"] {
        expected.push(format!("{kind} clear, remove: B size 0 {{}}"));
        expected.push(format!("{kind} then put:  size 1 {{x=X}}"));
        expected.push(format!("{kind} clear, remove pair: true size 0 {{}}"));
        expected.push(format!(
            "{kind} remove it, keySet: true size 2 {{a=A, c=C}}"
        ));
        expected.push(format!(
            "{kind} remove the one ahead, remove: B size 1 {{c=C}}"
        ));
        expected.push(format!(
            "{kind} replace it, remove: C size 3 {{a=A, b=B, c=new}}"
        ));
        expected.push(format!("{kind} grow, remove: B size 2 {{a=A, c=C}}"));
    }
    assert_eq!(
        run_fixture_natively("MapRemoveDuringEqualsDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// Hash maps and sets whose buckets are long enough to be indexed, in every result the JVM's map
/// gives too.
#[test]
fn long_hash_buckets_match_openjdk() {
    assert_fixture_parity_all_modes("MapSameHash", &[]);
}

/// Random operations on maps whose keys have few hash codes, each compared with a list of pairs,
/// while the keys' compareTo answers at random and throws.
#[test]
fn long_hash_buckets_match_a_list_of_pairs() {
    assert_eq!(
        run_fixture_natively("MapSameHashModel", &[], &[]).trim_end(),
        "144000 operations match, one hash code held over 80 keys: true"
    );
}

/// Where a long bucket parts from OpenJDK 25 on purpose: no key is lost or doubled when compareTo
/// disagrees with equals or throws, which the map never calls, and the iteration order stays the
/// chain's.
#[test]
fn long_hash_buckets_differ_from_openjdk_where_intended() {
    let mut expected: Vec<String> = [4, 12, 100, 1000]
        .iter()
        .map(|n| format!("lying {n}: found {n} size {n}"))
        .collect();
    expected.push("throwing: 50 100".to_owned());
    expected.push("compareTo calls: 0".to_owned());
    let listed = |values: &[u32]| {
        let values: Vec<String> = values.iter().map(u32::to_string).collect();
        format!("[{}]", values.join(", "))
    };
    for n in [12, 100] {
        let all: Vec<u32> = (0..n).collect();
        // A third is removed; computeIfAbsent() links at the head and put() at the end.
        let mut changed = vec![0];
        changed.extend((0..n).filter(|i| i % 3 != 0));
        changed.push(3);
        expected.push(format!("strings {n}: {}", listed(&all)));
        expected.push(format!("plain {n}: {}", listed(&all)));
        expected.push(format!("strings {n} changed: {}", listed(&changed)));
    }
    // The i-th key put is 64 times i * 37 % 60: even multiples stay, in the order they were put,
    // and odd ones follow in theirs.
    let (stayed, moved): (Vec<u32>, Vec<u32>) = (0..60).partition(|i| i * 37 % 60 % 2 == 0);
    let split: Vec<u32> = stayed.into_iter().chain(moved).collect();
    expected.push(format!("split: {}", listed(&split)));
    expected.push("split found 60".to_owned());
    assert_eq!(
        run_fixture_natively("MapSameHashDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// hashCode() and equals() that change the map during a call on it, where the change makes the
/// first index of a long bucket, drops the last one or empties the map.
#[test]
fn map_changes_from_hash_code_and_equals_match_openjdk() {
    assert_fixture_parity_all_modes("MapHashChanges", &[]);
}

/// Where the same calls part from OpenJDK 25 on purpose: a read during whose hashCode() the table
/// grows finds the key the map holds, and a map whose equals() removes the entry it then matches
/// keeps every other mapping.
#[test]
fn map_changes_from_hash_code_and_equals_differ_from_openjdk_where_intended() {
    const MAPS: [&str; 3] = ["HashMap", "LinkedHashMap", "LinkedHashMap"];
    let mut expected = Vec::new();
    for (op, result, sum) in [
        ("get", "77", 677),
        ("getOrDefault", "77", 677),
        ("containsKey", "true", 677),
        ("entryContains", "true", 677),
        ("replace", "77", 605),
        ("replaceMatch", "true", 605),
        ("computeIfPresent", "78", 678),
    ] {
        for map in MAPS {
            expected.push(format!(
                "hashCode split {op} {map}: {result} calls 1 has true size 50 walked 50 sum {sum} found 49"
            ));
        }
    }
    // Each call with the maps, from this one of MAPS on, for which it differs.
    for (op, result, first) in [
        ("get", "77", 2),
        ("getOrDefault", "77", 2),
        ("remove", "77", 0),
        ("removeMatch", "true", 0),
        ("keyRemove", "true", 0),
        ("entryRemove", "true", 0),
        ("replace", "77", 2),
        ("replaceMatch", "true", 2),
        ("computeIfPresent", "78", 2),
        ("compute", "78", 2),
        ("computeIfAbsent", "77", 2),
        ("merge", "81", 2),
        ("put", "77", 2),
        ("putIfAbsent", "77", 2),
        ("putLast", "77", 1),
        ("putFirst", "77", 1),
    ] {
        for map in &MAPS[first..] {
            expected.push(format!(
                "equals {op} {map}: {result} has false size 31 walked 31 sum 466 found 31"
            ));
        }
    }
    assert_eq!(
        run_fixture_natively("MapHashChanges", &[("PART", "differences")], &[]).trim_end(),
        expected.join("\n")
    );
}

/// The tree beside a long bucket stays balanced through insertions and removals, holds a node for
/// each entry, and is what a lookup searches. No program can see that, so the fixture is compiled
/// into java.base.
#[test]
fn a_long_hash_bucket_is_searched_through_a_balanced_tree() {
    let sources = workspace_root().join("tests/fixtures").join("library");
    let workdir = TempDir::new().expect("failed to create temp dir");
    // Not cached: the run reads the built library, which the cache's key does not cover.
    let javac = javac_command()
        .args(["-proc:none", "--patch-module"])
        .arg(format!(
            "java.base={}:{}",
            sources.display(),
            stdlib_dir().display()
        ))
        .args(["-implicit:none", "-d"])
        .arg(workdir.path())
        .arg(sources.join("java").join("util/BucketIndexShape.java"))
        .output()
        .expect("failed to invoke javac");
    assert!(
        javac.status.success(),
        "{}",
        String::from_utf8_lossy(&javac.stderr)
    );
    let mut class_paths = Vec::new();
    collect_files_with_ext(workdir.path(), "class", &mut class_paths);
    let mut classes = stdlib_classes().to_vec();
    for path in &class_paths {
        classes.push(fs::read(path).expect("read fixture class"));
    }
    let executable = workdir.path().join("shape");
    compile_program_to_executable_with_opts(
        &classes,
        "java/util/BucketIndexShape",
        runtime_staticlib(),
        &executable,
        OptConfig::all_enabled(),
    )
    .unwrap_or_else(|e| panic!("BucketIndexShape compilation failed: {e}"));
    let out = Command::new(&executable).test_output("BucketIndexShape");
    assert!(out.status.success(), "BucketIndexShape failed: {out:?}");
    let expected: String = ["strings", "longs", "doubles", "uuids", "integers"]
        .iter()
        .map(|name| format!("{name} ok, dropped true\n"))
        .collect();
    assert_eq!(String::from_utf8_lossy(&out.stdout), expected);
}

/// The calls that add a key, when equals() changes the map while the key is looked for.
#[test]
fn map_insertion_during_equals_matches_openjdk() {
    assert_fixture_parity_all_modes("MapPutDuringEquals", &[]);
}

/// The same for `ConcurrentHashMap`, which never lists a key twice, and for `Hashtable` after the
/// changes that add no key.
#[test]
fn concurrent_map_and_hashtable_insertion_during_equals_matches_openjdk() {
    assert_fixture_parity_all_modes("MapPutDuringEqualsTables", &[]);
}

/// Where a `Hashtable` parts from OpenJDK 25 on purpose: a key that equals() adds during a call is
/// in the table once, and the size counts it once. The JVM's table can hold it twice.
#[test]
fn a_hashtable_holds_a_key_that_equals_adds_once() {
    assert_eq!(
        run_fixture_natively(
            "MapPutDuringEqualsTables",
            &[("COUNT_BROKEN_TABLES", "1")],
            &[]
        )
        .trim_end(),
        "0 of 780 calls left the table broken"
    );
}

/// Where the same calls part from OpenJDK 25 on purpose: each key ends in the map once, where the
/// JVM counts a mapping it does not have or lists a key twice. When equals() adds to the bucket
/// during a search that misses, the bucket is searched again, so the calls find a key that equals()
/// brought, and give up when it adds on every search.
#[test]
fn map_insertion_during_equals_differs_from_openjdk_where_intended() {
    // The result and the map for each call of CALLS, in a LinkedHashMap that held a and c.
    let calls = [
        "put",
        "putIfAbsent",
        "computeIfAbsent",
        "compute",
        "merge",
        "putFirst",
        "putLast",
    ];
    // The key the call brings is there already, under the value 2.
    let found = [
        "2 {b=3}",
        "2 {b=2}",
        "2 {b=2}",
        "12 {b=12}",
        "5 {b=5}",
        "2 {b=3}",
        "2 {b=3}",
    ];
    let found_after_a = [
        "2 {a=1, b=3}",
        "2 {a=1, b=2}",
        "2 {a=1, b=2}",
        "12 {a=1, b=12}",
        "5 {a=1, b=5}",
        "2 {b=3, a=1}",
        "2 {a=1, b=3}",
    ];
    // An equal key is there, under the value 7.
    let found_equal = [
        "7 {b=3}",
        "7 {b=7}",
        "7 {b=7}",
        "17 {b=17}",
        "10 {b=10}",
        "7 {b=3}",
        "7 {b=3}",
    ];
    let found_in_front = [
        "7 {a=1, c=4, b=3}",
        "7 {a=1, c=4, b=7}",
        "7 {a=1, c=4, b=7}",
        "17 {a=1, c=4, b=17}",
        "10 {a=1, c=4, b=10}",
        "7 {b=3, a=1, c=4}",
        "7 {a=1, c=4, b=3}",
    ];
    let found_for_last = [
        "7 {a=1, b=3}",
        "7 {a=1, b=7}",
        "7 {a=1, b=7}",
        "17 {a=1, b=17}",
        "10 {a=1, b=10}",
        "7 {b=3, a=1}",
        "7 {a=1, b=3}",
    ];
    let into_empty = [
        "null {b=3}",
        "null {b=3}",
        "3 {b=3}",
        "3 {b=3}",
        "3 {b=3}",
        "null {b=3}",
        "null {b=3}",
    ];
    let beside_c = [
        "null {c=4, b=3}",
        "null {c=4, b=3}",
        "3 {c=4, b=3}",
        "3 {c=4, b=3}",
        "3 {c=4, b=3}",
        "null {b=3, c=4}",
        "null {c=4, b=3}",
    ];
    let mut gave_up = ["gave up {a=1, c=4}"; 7];
    // What is put while putFirst runs goes to the front.
    gave_up[5] = "gave up {c=4, a=1}";
    let mut expected = vec!["0 of 171 calls left the map broken".to_owned()];
    for (change, results) in [
        ("clear and put it", found),
        ("clear", into_empty),
        ("clear and refill", found_after_a),
        ("remove one", beside_c),
        ("clear and put its equal", found_equal),
        ("put its equal during the second search", found_equal),
        ("clear and refill every time", gave_up),
        ("compute its equal in front", found_in_front),
        ("swap the last for its equal", found_for_last),
    ] {
        for (call, result) in calls.iter().zip(results) {
            expected.push(format!("{change}, {call}: {result}"));
        }
    }
    expected.push("set add: false 1 [b]".to_owned());
    assert_eq!(
        run_fixture_natively("MapPutDuringEqualsDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// The calls that move an entry of a LinkedHashMap, when equals(), hashCode() or the function
/// changes the map during them, and what removeEldestEntry is offered then.
#[test]
fn linked_hash_map_moves_during_changes_match_openjdk() {
    assert_fixture_parity_all_modes("LinkedHashMapMoves", &[]);
}

/// Where the same calls part from OpenJDK 25 on purpose: an entry taken out of the map during the
/// call is not linked back into the order, and the JVM leaves its map broken in all 192 such cases.
/// A `get` whose `hashCode` grows the table finds its key, where the JVM does not.
#[test]
fn linked_hash_map_moves_differ_from_openjdk_where_intended() {
    let expected = [
        "0 of 192 calls left the map broken",
        "get, clear: B size 0 [] backward []",
        "get, remove it: B size 2 [a=A, c=C] backward [c=C, a=A]",
        "put, replace it: B size 3 [a=A, c=C, b=again] backward [b=again, c=C, a=A]",
        "compute, remove it: new size 2 [a=A, c=C] backward [c=C, a=A]",
        "putFirst, remove it: B size 2 [a=A, c=C] backward [c=C, a=A]",
        "putLast, clear and put: B size 1 [x=X] backward [x=X]",
        "set addLast, remove it: 1 [a] [a]",
        "putFirst, put: B [b=new, x=X, a=A, c=C]",
        "get, hashCode grows: found",
    ];
    assert_eq!(
        run_fixture_natively("LinkedHashMapMovesDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// LinkedList removal when equals() changes the list, the calls between its removal methods,
/// what add() calls in a subclass, and clone() of a list, a subclass and a reversed view.
#[test]
fn linked_list_removal_and_clone_match_openjdk() {
    assert_fixture_parity_all_modes("LinkedListRemovalAndClone", &[]);
}

/// The streams of a RandomAccess AbstractList and of its sublists: changes during the traversal,
/// the positions read, and the calls to size().
#[test]
fn random_access_list_streams_match_openjdk_under_changes() {
    assert_fixture_parity_all_modes("ListStreamChanges", &[]);
}

/// Random PriorityQueue iteration and removal, and random ArrayList and Vector bulk edits.
#[test]
fn random_queue_and_list_edits_match_openjdk() {
    assert_fixture_parity_all_modes("ListQueueRandomRounds", &[]);
}

/// ArrayList's and Vector's bulk edits when the callback changes the list, and that their own
/// edits call no overridden ensureCapacity.
#[test]
fn array_backed_list_edits_match_openjdk_on_capacity_and_replacement() {
    assert_fixture_parity_all_modes("ListCapacityAndReplace", &[]);
}

/// The calls maps make on keys, values, entries and source maps, when a walk fails, and the
/// iteration order after a map grows.
#[test]
fn map_calls_and_order_match_openjdk() {
    assert_fixture_parity_all_modes("MapUserCalls", &[]);
}

/// The messages of the exceptions that maps, sets and collection factories throw.
#[test]
fn map_exception_messages_match_openjdk() {
    assert_fixture_parity_all_modes("MapMessages", &[]);
}

#[test]
fn for_each_stops_after_a_change_like_openjdk() {
    assert_fixture_parity_all_modes("ForEachChanges", &[]);
}

#[test]
fn bit_set_ranges_and_searches_match_openjdk() {
    assert_fixture_parity_all_modes("BitSetRanges", &[]);
}

#[test]
fn resource_bundle_search_calls_match_openjdk() {
    assert_fixture_parity_all_modes("BundleSearch", &[]);
}

#[test]
fn bounded_random_draws_match_openjdk() {
    assert_fixture_parity_all_modes("BoundedRandomDraws", &[]);
}

#[test]
fn checked_wrappers_forward_and_properties_refuse_null() {
    for fixture in ["CheckedForwarding", "PropertiesNullArguments"] {
        assert_fixture_parity_all_modes(fixture, &[]);
    }
}

#[test]
fn random_calls_the_overridable_methods_openjdk_calls() {
    assert_fixture_parity_all_modes("RandomCalls", &[]);
}

#[test]
fn copied_arrays_and_strings_match_the_jvm() {
    assert_fixture_parity_all_modes("FreshCopies", &[]);
}

/// A collection at every allocation, in a debug build, which also fills the memory a copy is
/// handed with a pattern.
#[test]
fn copies_show_no_old_memory_when_every_allocation_collects() {
    assert_fixture_parity_all_modes("FreshCopies", &[("JRT_GC_STRESS", "1")]);
}

#[test]
fn the_views_of_an_identity_map_go_by_identity_as_on_openjdk() {
    assert_fixture_parity_all_modes("IdentityViews", &[]);
}

#[test]
fn a_set_made_from_a_map_calls_the_map_as_on_openjdk() {
    assert_fixture_parity_all_modes("SetFromMapCalls", &[]);
}

#[test]
fn add_all_of_the_collection_itself_matches_openjdk() {
    assert_fixture_parity_all_modes("AddAllItself", &[]);
}

#[test]
fn sorted_map_views_have_the_collection_interfaces_of_openjdk() {
    assert_fixture_parity_all_modes("SortedMapViewKinds", &[]);
}

/// Every bulk method with the collection itself or a view of it, for one group of families.
fn bulk_self(group: &str) {
    assert_fixture_parity_all_modes("BulkSelf", &[("FAMILIES", group)]);
}

#[test]
fn bulk_methods_of_lists_given_their_own_views_match_openjdk() {
    bulk_self("lists");
}

#[test]
fn bulk_methods_of_queues_given_their_own_views_match_openjdk() {
    bulk_self("deques");
}

#[test]
fn bulk_methods_of_sets_given_their_own_views_match_openjdk() {
    bulk_self("sets");
}

#[test]
fn bulk_methods_of_maps_given_their_own_views_match_openjdk() {
    bulk_self("maps");
}

#[test]
fn reversed_lists_asked_to_change_nothing_match_openjdk() {
    bulk_self("empty");
}

/// Where the JVM's walk of the source never ends.
#[test]
fn a_linked_deque_given_a_view_of_itself_stays_bounded() {
    let out = run_fixture_natively("DequeViewsBounded", &[], &[]);
    assert_eq!(
        out,
        "ConcurrentLinkedDeque 10 of 10\nLinkedBlockingDeque 10 of 10\n"
    );
}

#[test]
fn concat_binds_its_halves_when_openjdk_does() {
    assert_fixture_parity_all_modes("ConcatBinding", &[]);
}

#[test]
fn list_cursors_over_a_changed_list_match_openjdk() {
    assert_fixture_parity_all_modes("ListCursorEdges", &[]);
}

#[test]
fn an_array_list_compares_and_searches_as_openjdk_does() {
    assert_fixture_parity_all_modes("ArrayListSearches", &[]);
}

#[test]
fn a_list_changed_by_a_callback_answers_as_on_openjdk() {
    assert_fixture_parity_all_modes("ListCallbackChanges", &[]);
}
