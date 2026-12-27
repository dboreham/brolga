import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;

/** Every interface of {@link Flow}, a publisher written as a lambda, a processor and the constant. */
public class FlowInterfaces {
    static final List<String> LOG = new ArrayList<>();

    /** Passes on what it is sent, doubled, to one subscriber. */
    static final class Doubler implements Flow.Processor<Integer, String> {
        private Flow.Subscriber<? super String> down;

        @Override
        public void subscribe(Flow.Subscriber<? super String> subscriber) {
            down = subscriber;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            down.onSubscribe(subscription);
        }

        @Override
        public void onNext(Integer item) {
            down.onNext("n" + 2 * item);
        }

        @Override
        public void onError(Throwable thrown) {
            down.onError(thrown);
        }

        @Override
        public void onComplete() {
            down.onComplete();
        }
    }

    static Flow.Subscriber<String> logger(long demand) {
        return new Flow.Subscriber<String>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                LOG.add("subscribed");
                subscription.request(demand);
            }

            @Override
            public void onNext(String item) {
                LOG.add(item);
            }

            @Override
            public void onError(Throwable thrown) {
                LOG.add("error " + thrown.getMessage());
            }

            @Override
            public void onComplete() {
                LOG.add("complete");
            }
        };
    }

    static Flow.Publisher<Integer> numbers(boolean fail) {
        return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
            private int next;

            @Override
            public void request(long n) {
                for (long i = 0; i < n && next < 3; i++) {
                    subscriber.onNext(++next);
                }
                if (next == 3 && fail) {
                    subscriber.onError(new IllegalStateException("over"));
                } else if (next == 3) {
                    subscriber.onComplete();
                }
            }

            @Override
            public void cancel() {
                LOG.add("cancelled");
            }
        });
    }

    public static void main(String[] args) {
        System.out.println(Flow.defaultBufferSize());
        for (boolean fail : new boolean[] {false, true}) {
            Doubler doubler = new Doubler();
            doubler.subscribe(logger(Flow.defaultBufferSize()));
            numbers(fail).subscribe(doubler);
            Object processor = doubler;
            System.out.println((processor instanceof Flow.Publisher<?>) + " "
                    + (processor instanceof Flow.Subscriber<?>) + " " + LOG);
            LOG.clear();
        }
        numbers(false).subscribe(new Flow.Subscriber<Integer>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(1);
                subscription.cancel();
            }

            @Override
            public void onNext(Integer item) {
                LOG.add("got " + item);
            }

            @Override
            public void onError(Throwable thrown) {}

            @Override
            public void onComplete() {}
        });
        System.out.println(LOG);
    }
}
