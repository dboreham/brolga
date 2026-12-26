# ConcurrencyExtras

This library lacks `Phaser`, `CyclicBarrier`, `StampedLock` and several queues.

For held read and write locks, use `ReentrantReadWriteLock`. It does not offer `StampedLock` optimistic reads. For a one-shot rendezvous, `CountDownLatch` may suffice; it cannot be reused like `CyclicBarrier`. The other missing contracts need a JVM.

```java
static void exampleConcurrencyExtras() throws Exception {
    CountDownLatch latch = new CountDownLatch(1); latch.countDown(); latch.await();
    System.out.println("latch");
    ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    lock.readLock().lock();
    try { System.out.println("read"); }
    finally { lock.readLock().unlock(); }
}
```
