//! What a program that starts tasks needs from the compiler: the Java method the runtime calls
//! to run each task, registered at startup with the program's stack bound (see
//! `brolga_rt::tasks`). The closed world shows which programs those are; the others link none of
//! the scheduler.

use std::sync::LazyLock;

use brolga_frontend::mangle_method_symbol;

/// The runtime entries only the tests call.
pub(crate) const TEST_HOOKS_CLASS: &str = "brolga/internal/TestHooks";

/// The scheduler's entries that `Thread` calls.
pub(crate) const SCHEDULER_CLASS: &str = "brolga/internal/Scheduler";

/// The method every start goes through: `Thread.start0`.
pub(crate) static START_SYMBOL: LazyLock<String> =
    LazyLock::new(|| mangle_method_symbol("java/lang/Thread", "start0", "()V"));

/// The library class behind `Object.wait`, `notify`, `notifyAll` and `Thread.holdsLock`.
pub(crate) const MONITORS_CLASS: &str = "brolga/internal/Monitors";

/// The class whose `parkFor` every park goes through.
const LOCK_SUPPORT_CLASS: &str = "java/util/concurrent/locks/LockSupport";

/// The methods that reach the task runner: every start, every park and unpark, every way to
/// observe who holds a monitor, which only a program that tracks monitors can answer as the JVM
/// does, and every registration of a shutdown hook, logging's included. A program with a hook runs its hooks as tasks
/// beside its threads, so its monitors must be real even when it starts no thread.
pub(crate) static RUNNER_CALLERS: LazyLock<[String; 11]> = LazyLock::new(|| {
    [
        crate::shutdown::ADD_SYMBOL.clone(),
        crate::shutdown::AT_END_SYMBOL.clone(),
        START_SYMBOL.clone(),
        mangle_method_symbol(LOCK_SUPPORT_CLASS, "parkFor", "(Ljava/lang/Object;J)V"),
        mangle_method_symbol(LOCK_SUPPORT_CLASS, "unpark", "(Ljava/lang/Thread;)V"),
        mangle_method_symbol(MONITORS_CLASS, "wait", "(Ljava/lang/Object;)V"),
        mangle_method_symbol(MONITORS_CLASS, "wait", "(Ljava/lang/Object;J)V"),
        mangle_method_symbol(MONITORS_CLASS, "wait", "(Ljava/lang/Object;JI)V"),
        mangle_method_symbol(MONITORS_CLASS, "notify", "(Ljava/lang/Object;)V"),
        mangle_method_symbol(MONITORS_CLASS, "notifyAll", "(Ljava/lang/Object;)V"),
        mangle_method_symbol(MONITORS_CLASS, "holdsLock", "(Ljava/lang/Object;)Z"),
    ]
});

/// The method `main` calls as it ends in a program with tasks, before the runtime waits for the
/// other threads: it ends `main`'s `Thread` and wakes those that join it.
pub(crate) static MAIN_ENDED_SYMBOL: LazyLock<String> =
    LazyLock::new(|| mangle_method_symbol("java/lang/Thread", "__jrtMainEnded", "()V"));

/// The method the runtime calls on a new task's stack, with the task's `Thread`.
pub(crate) static RUNNER_SYMBOL: LazyLock<String> =
    LazyLock::new(|| mangle_method_symbol("java/lang/Thread", "__jrtRun", "(Ljava/lang/Thread;)V"));
