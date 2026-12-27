//! The calls that can switch tasks in the library methods that must hold a read and the write
//! depending on it together.
//!
//! A method listed with no call cannot switch. A method that calls back into a program, or waits,
//! lists each such call, so one more of them fails the test. A check of the new call against the
//! method's reads and writes is then due before the row changes.
//!
//! The list says how many calls there are, not where they stand, and it covers no class whose
//! sections a monitor protects.

use std::collections::BTreeSet;

use brolgac::{OptConfig, ProofChecks};

use super::tasks::{TaskProgram, task_binaries};
use crate::common::test_build;

const MAP: &str = "java/util/concurrent/ConcurrentHashMap";
const HASH_CODE: &str = "java/lang/Object.hashCode";
const EQUALS: &str = "java/lang/Object.equals";
const FIND_FOR_WRITE: &str = "java/util/concurrent/ConcurrentHashMap.findForWrite";
const COMPUTING: &str = "java/util/concurrent/ConcurrentHashMap.computing";
const HOLDS: &str = "java/util/concurrent/ConcurrentHashMap.holds";
const END: &str = "java/util/concurrent/ConcurrentHashMap.end";
const PARK: &str = "java/util/concurrent/locks/LockSupport.park";
const PARK_NANOS: &str = "java/util/concurrent/locks/LockSupport.parkNanos";
const AWAIT: &str = "brolga/internal/WaitQueue.await";
const AWAIT_UNINTERRUPTIBLY: &str = "brolga/internal/WaitQueue.awaitUninterruptibly";
const AWAIT_SERVICE: &str = "java/util/concurrent/BlockingElements.awaitService";

/// A method's name, and what it calls that can switch.
type Row = (&'static str, &'static [&'static str]);

#[rustfmt::skip]
const SECTIONS: &[(&str, &[Row])] = &[
    // A search answers from what the map holds after its callbacks, and a write follows the
    // answer of `findForWrite` with no switch between.
    (MAP, &[
        ("find", &[EQUALS, "java/util/concurrent/ConcurrentHashMap.findChanged"]),
        ("findChanged", &[EQUALS]),
        ("unasked", &[]),
        ("unaskedComputation", &[]),
        ("read", &[HASH_CODE, "java/util/concurrent/ConcurrentHashMap.find"]),
        ("findForWrite", &[
            EQUALS,
            "java/util/concurrent/ConcurrentHashMap.findUncomputed",
            "java/util/concurrent/ConcurrentHashMap.findUncomputed",
        ]),
        ("findUncomputed", &[EQUALS, EQUALS, "java/util/concurrent/ConcurrentHashMap.waitFor"]),
        ("waitFor", &[PARK]),
        ("put", &[HASH_CODE, FIND_FOR_WRITE]),
        ("putIfAbsent", &["java/util/concurrent/ConcurrentHashMap.putAbsent"]),
        ("putAbsent", &[HASH_CODE, FIND_FOR_WRITE]),
        // The source's calls that can switch come before the entry's search.
        ("putEach", &[
            "java/util/Map.entrySet", "java/util/Iterator.next", HASH_CODE, FIND_FOR_WRITE,
        ]),
        ("remove", &["java/util/concurrent/ConcurrentHashMap.removeKey", HASH_CODE, FIND_FOR_WRITE, HOLDS]),
        ("removeKey", &[HASH_CODE, FIND_FOR_WRITE]),
        ("replace", &["java/util/concurrent/ConcurrentHashMap.replaceHeld", HASH_CODE, FIND_FOR_WRITE]),
        ("replaceHeld", &[HASH_CODE, FIND_FOR_WRITE, HOLDS]),
        ("computeIfAbsent", &[
            HASH_CODE, COMPUTING, FIND_FOR_WRITE,
            "java/util/concurrent/ConcurrentHashMap.lambda$computeIfAbsent$0",
        ]),
        ("computeIfPresent", &[
            HASH_CODE, COMPUTING, FIND_FOR_WRITE,
            "java/util/concurrent/ConcurrentHashMap.lambda$computeIfPresent$0",
        ]),
        ("compute", &[
            HASH_CODE, COMPUTING, FIND_FOR_WRITE,
            "java/util/concurrent/ConcurrentHashMap.lambda$compute$0",
        ]),
        ("merge", &[
            HASH_CODE, COMPUTING, FIND_FOR_WRITE,
            "java/util/concurrent/ConcurrentHashMap.lambda$merge$0",
        ]),
        ("computing", &["java/util/concurrent/ConcurrentHashMap$Mapping.compute", END, END]),
        ("holds", &[EQUALS, END, END]),
        ("clear", &[
            "java/util/concurrent/ConcurrentHashMap.find",
            "java/util/concurrent/ConcurrentHashMap.waitFor",
        ]),
        ("begin", &[]),
        // The waiters' iterator cannot switch. The compiler counts every iterator in the
        // program as a target, and the map's own calls a function.
        ("end", &["java/util/Iterator.next"]),
        ("insert", &[]),
        ("store", &[]),
        ("unlink", &[]),
        ("unlinkOrder", &[]),
        ("rehash", &[]),
    ]),
    ("java/util/concurrent/atomic/AtomicInteger", &[
        ("weakCompareAndSet", &[]),
        ("weakCompareAndSetPlain", &[]),
        ("weakCompareAndSetVolatile", &[]),
        ("weakCompareAndSetAcquire", &[]),
        ("weakCompareAndSetRelease", &[]),
        ("compareAndExchangeAcquire", &[]),
        ("compareAndExchangeRelease", &[]),
        ("compareAndSet", &[]),
        ("compareAndExchange", &[]),
        ("getAndSet", &[]),
        ("getAndIncrement", &[]),
        ("getAndDecrement", &[]),
        ("getAndAdd", &[]),
        ("incrementAndGet", &[]),
        ("decrementAndGet", &[]),
        ("addAndGet", &[]),
        ("getAndUpdate", &["java/util/function/IntUnaryOperator.applyAsInt"]),
        ("updateAndGet", &["java/util/function/IntUnaryOperator.applyAsInt"]),
        ("getAndAccumulate", &["java/util/function/IntBinaryOperator.applyAsInt"]),
        ("accumulateAndGet", &["java/util/function/IntBinaryOperator.applyAsInt"]),
    ]),
    ("java/util/concurrent/atomic/AtomicLong", &[
        ("weakCompareAndSet", &[]),
        ("weakCompareAndSetPlain", &[]),
        ("weakCompareAndSetVolatile", &[]),
        ("weakCompareAndSetAcquire", &[]),
        ("weakCompareAndSetRelease", &[]),
        ("compareAndExchangeAcquire", &[]),
        ("compareAndExchangeRelease", &[]),
        ("compareAndSet", &[]),
        ("compareAndExchange", &[]),
        ("getAndSet", &[]),
        ("getAndIncrement", &[]),
        ("getAndDecrement", &[]),
        ("getAndAdd", &[]),
        ("incrementAndGet", &[]),
        ("decrementAndGet", &[]),
        ("addAndGet", &[]),
        ("getAndUpdate", &["java/util/function/LongUnaryOperator.applyAsLong"]),
        ("updateAndGet", &["java/util/function/LongUnaryOperator.applyAsLong"]),
        ("getAndAccumulate", &["java/util/function/LongBinaryOperator.applyAsLong"]),
        ("accumulateAndGet", &["java/util/function/LongBinaryOperator.applyAsLong"]),
    ]),
    ("java/util/concurrent/atomic/AtomicBoolean", &[
        ("weakCompareAndSet", &[]),
        ("weakCompareAndSetPlain", &[]),
        ("weakCompareAndSetVolatile", &[]),
        ("weakCompareAndSetAcquire", &[]),
        ("weakCompareAndSetRelease", &[]),
        ("compareAndExchangeAcquire", &[]),
        ("compareAndExchangeRelease", &[]),
        ("compareAndSet", &[]),
        ("compareAndExchange", &[]),
        ("getAndSet", &[]),
    ]),
    ("java/util/concurrent/atomic/AtomicReference", &[
        ("weakCompareAndSet", &[]),
        ("weakCompareAndSetPlain", &[]),
        ("weakCompareAndSetVolatile", &[]),
        ("weakCompareAndSetAcquire", &[]),
        ("weakCompareAndSetRelease", &[]),
        ("compareAndExchangeAcquire", &[]),
        ("compareAndExchangeRelease", &[]),
        ("compareAndSet", &[]),
        ("compareAndExchange", &[]),
        ("getAndSet", &[]),
        ("getAndUpdate", &["java/util/function/UnaryOperator.apply"]),
        ("updateAndGet", &["java/util/function/UnaryOperator.apply"]),
        ("getAndAccumulate", &["java/util/function/BinaryOperator.apply"]),
        ("accumulateAndGet", &["java/util/function/BinaryOperator.apply"]),
    ]),
    ("java/util/concurrent/atomic/AtomicReferenceArray", &[
        ("weakCompareAndSet", &[]),
        ("weakCompareAndSetPlain", &[]),
        ("weakCompareAndSetVolatile", &[]),
        ("weakCompareAndSetAcquire", &[]),
        ("weakCompareAndSetRelease", &[]),
        ("compareAndExchangeAcquire", &[]),
        ("compareAndExchangeRelease", &[]),
        ("compareAndSet", &[]),
        ("compareAndExchange", &[]),
        ("getAndSet", &[]),
        ("getAndUpdate", &["java/util/function/UnaryOperator.apply"]),
        ("updateAndGet", &["java/util/function/UnaryOperator.apply"]),
        ("getAndAccumulate", &["java/util/function/BinaryOperator.apply"]),
        ("accumulateAndGet", &["java/util/function/BinaryOperator.apply"]),
    ]),
    ("java/util/concurrent/atomic/LongAdder", &[
        ("add", &[]),
        ("increment", &[]),
        ("decrement", &[]),
        ("reset", &[]),
        ("sumThenReset", &[]),
    ]),
    ("brolga/internal/WaitQueue", &[
        ("add", &[]),
        ("remove", &[]),
        ("leave", &[]),
        ("wakeFirst", &[]),
        ("isEmpty", &[]),
        ("hasExclusive", &[]),
        ("take", &[]),
        ("parkForPool", &[PARK, "java/util/function/Consumer.accept"]),
        ("await", &[AWAIT, PARK, PARK_NANOS]),
        ("awaitUninterruptibly", &[AWAIT, AWAIT_UNINTERRUPTIBLY]),
    ]),
    ("java/util/concurrent/locks/LockSupport", &[("unpark", &[])]),
    ("java/util/concurrent/locks/ReentrantLock", &[
        ("enter", &[]),
        ("acquire", &[]),
        ("takeFree", &[]),
        ("unlock", &[]),
        ("wakeFirst", &[]),
        ("queue", &[]),
        ("lock", &[AWAIT_UNINTERRUPTIBLY]),
        ("lockInterruptibly", &[AWAIT]),
        ("tryLock", &[AWAIT]),
    ]),
    ("java/util/concurrent/locks/ReentrantLock$1", &[
        ("releaseAll", &[]),
        ("transfer", &[]),
        ("reacquire", &[AWAIT_UNINTERRUPTIBLY, AWAIT_UNINTERRUPTIBLY]),
    ]),
    ("java/util/concurrent/locks/ReentrantReadWriteLock", &[
        ("acquireRead", &[]),
        ("acquireWrite", &[]),
        ("enterRead", &[]),
        ("enterWrite", &[]),
        ("released", &[]),
        ("queue", &[]),
    ]),
    ("java/util/concurrent/locks/ReentrantReadWriteLock$ReadLock", &[
        ("lock", &[AWAIT_UNINTERRUPTIBLY]),
        ("lockInterruptibly", &[AWAIT]),
        ("tryLock", &[AWAIT]),
        ("unlock", &[]),
    ]),
    ("java/util/concurrent/locks/ReentrantReadWriteLock$WriteLock", &[
        ("lock", &[AWAIT_UNINTERRUPTIBLY]),
        ("lockInterruptibly", &[AWAIT]),
        ("tryLock", &[AWAIT]),
        ("unlock", &[]),
    ]),
    ("java/util/concurrent/locks/ReentrantReadWriteLock$WriteLock$1", &[
        ("releaseAll", &[]),
        ("transfer", &[]),
        ("reacquire", &[AWAIT_UNINTERRUPTIBLY, AWAIT_UNINTERRUPTIBLY]),
    ]),
    ("java/util/concurrent/locks/LockCondition", &[
        ("signal", &[]),
        ("signalAll", &[]),
        ("transfer", &[]),
        // `remove` compares waiters by identity. The compiler counts every `equals` in the
        // program as a target.
        ("block", &[
            "java/util/ArrayDeque.remove",
            "java/util/ArrayDeque.remove",
            "java/util/concurrent/locks/LockCondition$Holder.reacquire",
            PARK_NANOS,
            "brolga/internal/WaitQueue.parkForPool",
        ]),
    ]),
    // A count or a permit is taken in the step that finds it, after the last park.
    ("java/util/concurrent/CountDownLatch", &[
        ("open", &[]),
        ("countDown", &[]),
        ("await", &[AWAIT, AWAIT]),
    ]),
    ("java/util/concurrent/Semaphore", &[
        ("take", &[]),
        ("enter", &[]),
        ("give", &[]),
        ("drainPermits", &[]),
        ("acquireInterruptibly", &[AWAIT]),
        ("acquireAlways", &[AWAIT_UNINTERRUPTIBLY]),
        ("acquireWithin", &[AWAIT]),
    ]),
    // An element is handed over, or its room given to a waiting adder, in the step that takes
    // or adds it; only `awaitService` parks, and what follows a callback goes by element numbers.
    ("java/util/concurrent/BlockingElements", &[
        ("makeRoom", &[]),
        ("insertFirst", &[]),
        ("insertLast", &[]),
        ("removeAt", &[]),
        ("above", &[]),
        ("below", &[]),
        ("find", &[]),
        ("serve", &[]),
        ("insert", &[]),
        ("admit", &[]),
        ("release", &[]),
        ("extract", &[]),
        ("giveBack", &[]),
        ("insertAt", &[]),
        ("grown", &[]),
        ("removeNumbered", &[]),
        ("clear", &[]),
        ("offer", &[]),
        ("poll", &[]),
        ("peek", &[]),
        ("add", &[]),
        ("awaitService", &["java/util/concurrent/Completions.park", PARK_NANOS]),
        ("put", &[AWAIT_SERVICE]),
        ("take", &[AWAIT_SERVICE]),
        ("offerWithin", &[AWAIT_SERVICE]),
        ("pollWithin", &[AWAIT_SERVICE]),
        ("contains", &[EQUALS]),
        ("remove", &[EQUALS]),
        ("removeIf", &["java/util/function/Predicate.test"]),
        ("forEach", &["java/util/function/Consumer.accept"]),
        ("drainTo", &["java/util/Collection.add", "java/util/Collection.add"]),
        ("addAll", &["java/util/Iterator.next"]),
        ("describe", &["java/lang/String.valueOf"]),
    ]),
    // A completion is unlinked before it fires, and a settled future takes no new one, so two
    // drivers of one list never run one completion twice. Waiters are readied before any stage.
    ("java/util/concurrent/Completions", &[
        ("add", &[]),
        ("remove", &[]),
        ("size", &[]),
        ("fireAll", &[
            "java/util/concurrent/Completion.fire",
            "java/util/concurrent/Completions.wakeWaiters",
            "java/util/concurrent/Completions.wakeWaiters",
        ]),
        ("wakeWaiters", &[
            "java/util/concurrent/Completion.fire",
        ]),
        ("takeOver", &[]),
        ("await", &[
            "java/util/concurrent/Completions.park",
        ]),
        ("awaitUninterruptibly", &[
            "java/util/concurrent/Completions.await",
        ]),
        ("park", &[
            "java/util/concurrent/locks/LockSupport.park",
            "java/util/concurrent/locks/LockSupport.parkNanos",
        ]),
    ]),
    // The outcome is set by `settle`, which looks again after every call that can switch.
    ("java/util/concurrent/CompletableFuture", &[
        ("settle", &[]),
        ("fire", &[
            "java/util/concurrent/Completions.fireAll",
        ]),
        ("then", &[
            "java/util/concurrent/CompletableFuture$Stage.fire",
            "java/util/concurrent/CompletableFuture.fire",
        ]),
        ("submit", &[
            "java/util/concurrent/CompletableFuture.lambda$submit$0",
            "java/util/concurrent/Executor.execute",
        ]),
        ("complete", &[
            "java/util/concurrent/CompletableFuture.completeWith",
        ]),
        ("completeExceptionally", &[
            "java/util/concurrent/CompletableFuture.completeWith",
        ]),
        ("cancel", &[
            "java/util/concurrent/CompletableFuture.completeWith",
        ]),
        ("completeWith", &[
            "java/util/concurrent/CompletableFuture.fire",
        ]),
        ("awaitAll", &[
            "java/util/concurrent/CompletableFuture.fire",
            "java/util/concurrent/CompletableFuture.then",
        ]),
        ("get", &[
            "java/util/concurrent/Completions.await",
            "java/util/concurrent/Completions.await",
        ]),
        ("join", &[
            "java/util/concurrent/Completions.awaitUninterruptibly",
        ]),
        ("orTimeout", &[
            "java/util/concurrent/CompletableFuture.lambda$orTimeout$0",
            "java/util/concurrent/CompletableFuture.timeOut",
        ]),
        ("completeOnTimeout", &[
            "java/util/concurrent/CompletableFuture.lambda$completeOnTimeout$0",
            "java/util/concurrent/CompletableFuture.timeOut",
        ]),
        ("obtrudeValue", &[
            "java/util/concurrent/CompletableFuture.fire",
        ]),
    ]),
    // `set` and `setException` look at the status again after the task's own code. `get` ends in
    // `outcome`, whose exception asks the task's failure for its text.
    ("java/util/concurrent/FutureTask", &[
        ("get", &[
            "java/util/concurrent/Completions.await",
            "java/util/concurrent/Completions.await",
            "java/util/concurrent/FutureTask.outcome",
            "java/util/concurrent/FutureTask.outcome",
        ]),
        ("set", &[
            "java/util/concurrent/FutureTask.finish",
        ]),
        ("setException", &[
            "java/util/concurrent/FutureTask.finish",
        ]),
        ("cancel", &[
            "java/util/concurrent/FutureTask.finish",
            "java/util/concurrent/FutureTask.finish",
        ]),
        ("run", &[
            "java/util/concurrent/FutureTask.execute",
        ]),
        ("runAndReset", &[
            "java/util/concurrent/FutureTask.execute",
        ]),
        ("execute", &[
            "java/util/concurrent/Callable.call",
            "java/util/concurrent/FutureTask.setException",
            "java/util/concurrent/FutureTask.set",
        ]),
        ("finish", &[
            "java/util/concurrent/Completions.fireAll",
            "java/util/concurrent/FutureTask.done",
        ]),
    ]),
    // The fields are what the getters report before each call into the queue, the factory, the
    // handler, a thread or a task, and the pool's state is read again after it. A thread being
    // made counts against the sizes, and a worker is listed before its thread starts. A size is
    // compared after the queue was asked, and a task is taken back out of the queue by identity.
    ("java/util/concurrent/ThreadPoolExecutor", &[
        ("execute", &[
            "java/util/concurrent/RejectedExecutionHandler.rejectedExecution",
            "java/util/concurrent/RejectedExecutionHandler.rejectedExecution",
            "java/util/concurrent/ThreadPoolExecutor.start",
            "java/util/concurrent/ThreadPoolExecutor.start",
            "java/util/concurrent/ThreadPoolExecutor.start",
            "java/util/concurrent/ThreadPoolExecutor.takeBack",
            "java/util/concurrent/ThreadPoolExecutor.leaveIfDrained",
        ]),
        ("takeBack", &[
            "java/util/Iterator.next",
            "java/util/Iterator.remove",
        ]),
        ("mayStart", &[]),
        ("start", &[
            "java/util/concurrent/ThreadFactory.newThread",
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
        ]),
        ("work", &[
            "java/util/concurrent/ThreadPoolExecutor.left",
            "java/util/concurrent/ThreadPoolExecutor.left",
            "java/util/concurrent/ThreadPoolExecutor.run",
            "java/util/concurrent/ThreadPoolExecutor.take",
        ]),
        ("run", &[
            "java/lang/Runnable.run",
            "java/lang/Runnable.run",
        ]),
        // The yield follows a wait that gave no task, or one left out because the pool changed
        // while the queue was asked, with `waiting` false. The pool is looked at afresh after it.
        ("take", &[
            "java/lang/Thread.yield",
            "java/util/concurrent/ThreadPoolExecutor.nextQueued",
        ]),
        // `waiting` is set with no switch between the last look at the pool and the wait.
        ("nextQueued", &[
            "java/util/concurrent/BlockingQueue.poll",
            "java/util/concurrent/BlockingQueue.take",
        ]),
        // No queue here switches in `isEmpty`. With one that does, `take` compares the state
        // and `drained` after the question before a wait, and asks that question again after a
        // wait that ran out. A `true` only ends the thread, which `left` makes good.
        ("endsInsteadOfWaiting", &[]),
        ("canDoWithoutAfterRunOut", &[]),
        ("left", &[
            "java/util/concurrent/ThreadPoolExecutor.start",
            "java/util/concurrent/ThreadPoolExecutor.start",
            "java/util/concurrent/ThreadPoolExecutor.start",
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
        ]),
        ("wake", &[]),
        // A thread woken for nothing asks the queue again.
        ("leaveIfDrained", &[
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
        ]),
        ("tryTerminate", &[
            "java/util/concurrent/Completions.fireAll",
            "java/util/concurrent/Completions.fireAll",
        ]),
        ("shutdown", &[
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
        ]),
        ("shutdownNow", &[
            "java/util/Iterator.next",
            "java/util/Iterator.remove",
            "java/util/concurrent/BlockingQueue.drainTo",
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
            "java/util/concurrent/ThreadPoolExecutor.tryTerminate",
        ]),
        ("awaitTermination", &[
            "java/util/concurrent/Completions.await",
        ]),
        ("close", &[
            "java/util/concurrent/Completions.await",
            "java/util/concurrent/Completions.awaitUninterruptibly",
            "java/util/concurrent/ThreadPoolExecutor.shutdown",
            "java/util/concurrent/ThreadPoolExecutor.shutdownNow",
        ]),
        ("setCorePoolSize", &[
            "java/util/concurrent/ThreadPoolExecutor.startForQueued",
        ]),
        ("startForQueued", &[
            "java/util/concurrent/ThreadPoolExecutor.start",
        ]),
        ("remove", &[
            "java/util/concurrent/BlockingQueue.remove",
            "java/util/concurrent/ThreadPoolExecutor.leaveIfDrained",
        ]),
        ("purge", &[
            "java/util/concurrent/BlockingQueue.removeIf",
            "java/util/concurrent/ThreadPoolExecutor.leaveIfDrained",
        ]),
    ]),
    // The shutdown flag is looked at again after the factory.
    ("java/util/concurrent/ThreadPerTaskExecutor", &[
        ("execute", &[
            "java/util/LinkedHashSet.add",
            "java/util/LinkedHashSet.remove",
            "java/util/concurrent/ThreadFactory.newThread",
            "java/util/concurrent/ThreadPerTaskExecutor.terminationChanged",
        ]),
        ("shutdown", &[
            "java/util/concurrent/ThreadPerTaskExecutor.terminationChanged",
        ]),
        ("shutdownNow", &[
            "java/util/ArrayList.<init>",
            "java/util/Iterator.next",
            "java/util/concurrent/ThreadPerTaskExecutor.terminationChanged",
        ]),
    ]),
    ("java/util/concurrent/ThreadPerTaskExecutor$Task", &[
        ("run", &[
            "java/lang/Runnable.run",
            "java/util/LinkedHashSet.remove",
            "java/util/LinkedHashSet.remove",
            "java/util/concurrent/ThreadPerTaskExecutor.terminationChanged",
            "java/util/concurrent/ThreadPerTaskExecutor.terminationChanged",
        ]),
    ]),
    // Termination does not reverse, and a wait looks at it again when it wakes.
    ("java/util/concurrent/TerminatingExecutorService", &[
        ("awaitTermination", &[
            "java/util/concurrent/Completions.await",
        ]),
        ("close", &[
            "java/util/concurrent/Completions.await",
            "java/util/concurrent/Completions.awaitUninterruptibly",
            "java/util/concurrent/TerminatingExecutorService.shutdown",
            "java/util/concurrent/TerminatingExecutorService.shutdownNow",
        ]),
        ("terminationChanged", &[
            "java/util/concurrent/Completions.fireAll",
        ]),
    ]),
    // A worker looks at the queue and the counts again after each task and park.
    ("java/util/concurrent/CommonPool", &[
        ("execute", &[]),
        ("signal", &[]),
        ("park", &["java/util/concurrent/Completions.park"]),
    ]),
    ("java/util/concurrent/CommonPool$Worker", &[
        ("run", &[
            "java/lang/Runnable.run",
            "java/util/concurrent/CommonPool.idleCommonPoolWorker",
        ]),
        ("parking", &[]),
        ("parked", &[]),
    ]),
    // The first time-out is read again after each park.
    ("java/util/concurrent/Delayer", &[
        ("after", &[]),
        ("cancel", &[]),
        ("run", &[
            "java/lang/Runnable.run",
            "java/util/concurrent/locks/LockSupport.park",
            "java/util/concurrent/locks/LockSupport.parkNanos",
        ]),
    ]),
    // A stage looks at its future's outcome again after its function.
    ("java/util/concurrent/CompletableFuture$Stage", &[
        ("fire", &[
            "java/util/concurrent/CompletableFuture$Stage.lambda$fire$0",
            "java/util/concurrent/CompletableFuture$Stage.run",
            "java/util/concurrent/Executor.execute",
        ]),
        ("run", &[
            "java/util/concurrent/CompletableFuture$Step.run",
        ]),
    ]),
];

/// The library's sections call nothing that can switch beyond what `SECTIONS` lists, and a run
/// with the proof checks switches in no method proved unable to.
#[test]
fn library_sections_gain_no_call_that_can_switch() {
    let (_classes, binaries) = task_binaries("LibraryNoSwitch");
    let calls = brolgac::testing::switching_calls(&binaries, "LibraryNoSwitch")
        .expect("the fixture compiles");
    let mut seen = BTreeSet::new();
    let mut changed = Vec::new();
    for &(class, rows) in SECTIONS {
        for &(method, listed) in rows {
            assert!(seen.insert((class, method)), "one row a method");
            let mut listed = listed.to_vec();
            listed.sort_unstable();
            let actual = calls
                .get(&(class.to_owned(), method.to_owned()))
                .unwrap_or_else(|| panic!("`{class}.{method}` is compiled"));
            if *actual != listed {
                changed.push(format!(
                    "{class}.{method}: listed {listed:?}, calls {actual:?}"
                ));
            }
        }
    }
    assert!(
        changed.is_empty(),
        "these sections call something else than listed:\n{}",
        changed.join("\n")
    );
    for inline in [true, false] {
        let opt = OptConfig {
            inline,
            proof_checks: ProofChecks::Trap,
            ..test_build(OptConfig::all_enabled())
        };
        TaskProgram::build_with("LibraryNoSwitch", opt).assert_parity(&[]);
    }
}

/// The executor classes' calls to a `Thread` method that a program may override, one for each
/// call. Each such class holds together across its own, so one more fails the test.
#[test]
fn executor_calls_into_a_programs_thread_are_listed() {
    const OVERRIDABLE: &[&str] = &[
        "java/lang/Thread.interrupt",
        "java/lang/Thread.isInterrupted",
        "java/lang/Thread.start",
    ];
    let (_classes, binaries) = task_binaries("ThreadOverrides");
    let calls = brolgac::testing::switching_calls(&binaries, "ThreadOverrides")
        .expect("the fixture compiles");
    let mut actual = Vec::new();
    for ((class, method), called) in &calls {
        let library = class.starts_with("java/util/concurrent/")
            && !class.starts_with("java/util/concurrent/locks/");
        for call in called {
            if library && OVERRIDABLE.contains(&call.as_str()) {
                actual.push(format!("{class}.{method} {call}"));
            }
        }
    }
    let listed = [
        "java/util/concurrent/CommonPool.signal java/lang/Thread.start",
        "java/util/concurrent/Completions.await java/lang/Thread.interrupt",
        "java/util/concurrent/Completions.awaitUninterruptibly java/lang/Thread.interrupt",
        "java/util/concurrent/Future.completedResult java/lang/Thread.interrupt",
        "java/util/concurrent/Future.completedResult java/lang/Thread.interrupt",
        "java/util/concurrent/FutureTask.cancel java/lang/Thread.interrupt",
        "java/util/concurrent/TerminatingExecutorService.close java/lang/Thread.interrupt",
        "java/util/concurrent/ThreadPerTaskExecutor.execute java/lang/Thread.start",
        "java/util/concurrent/ThreadPerTaskExecutor.shutdownNow java/lang/Thread.interrupt",
        "java/util/concurrent/ThreadPoolExecutor.close java/lang/Thread.interrupt",
        "java/util/concurrent/ThreadPoolExecutor.run java/lang/Thread.interrupt",
        "java/util/concurrent/ThreadPoolExecutor.run java/lang/Thread.isInterrupted",
        "java/util/concurrent/ThreadPoolExecutor.shutdownNow java/lang/Thread.interrupt",
        "java/util/concurrent/ThreadPoolExecutor.start java/lang/Thread.start",
        "java/util/concurrent/ThreadPoolExecutor.wake java/lang/Thread.interrupt",
    ];
    assert_eq!(actual, listed);
}
