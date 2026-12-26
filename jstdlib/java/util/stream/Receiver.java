package java.util.stream;

/** The receiving end of one stage of an object pipeline, built when the terminal operation starts. */
interface Receiver<T> {
    /** Takes the next element. False means this stage and everything after it want no more. */
    boolean take(T item);

    /**
     * take for a caller that goes on after a false, as mapMulti does until its mapper returns. A
     * receiver that has stopped has to see to that here, and one in front of another passes the
     * element on by offer.
     */
    default boolean offer(T item) {
        return take(item);
    }

    /** Called once when no element will follow, whether the source ran out or a take said stop. */
    void done();
}
