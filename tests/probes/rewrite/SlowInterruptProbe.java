import java.util.concurrent.*;

/** Whether run returns while a cancel(true) is still inside the runner's interrupt. */
public class SlowInterruptProbe {
    static final class Task extends FutureTask<String> {
        Task(Callable<String> c) {
            super(c);
        }

        boolean again() {
            return runAndReset();
        }
    }

    public static void main(String[] args) throws Exception {
        for (boolean reset : new boolean[] {false, true}) {
            for (boolean late : new boolean[] {false, true}) {
                CountDownLatch in = new CountDownLatch(1), interrupting = new CountDownLatch(1);
                CountDownLatch returned = new CountDownLatch(1);
                Task task = new Task(() -> {
                    in.countDown();
                    while (interrupting.getCount() > 0) {
                        Thread.onSpinWait();
                    }
                    return "v";
                });
                Thread runner = new Thread(() -> {
                    if (reset) {
                        task.again();
                    } else {
                        task.run();
                    }
                    System.out.println("  returned, interrupted " + Thread.currentThread().isInterrupted());
                    returned.countDown();
                }) {
                    @Override
                    public void interrupt() {
                        interrupting.countDown();
                        try {
                            System.out.println("  run returned during interrupt() "
                                    + returned.await(500, TimeUnit.MILLISECONDS));
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        }
                        if (late) {
                            super.interrupt();
                        }
                    }
                };
                System.out.println((reset ? "runAndReset" : "run") + ", interrupt() sets the status " + late);
                runner.start();
                in.await();
                task.cancel(true);
                runner.join();
            }
        }
    }
}
