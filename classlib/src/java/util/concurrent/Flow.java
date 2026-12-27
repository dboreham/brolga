/*
 *  Copyright 2020 by Joerg Hohwiller
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TFlow to java.util.concurrent.Flow,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.concurrent;

// https://www.reactive-streams.org/
public final class Flow {
    private Flow() {}

    /** 256 is what the method's page gives as the current value. */
    public static int defaultBufferSize() {
        return 256;
    }

    public interface Processor<T, R> extends Subscriber<T>, Publisher<R> {

    }

    @FunctionalInterface
    public interface Publisher<T> {
        void subscribe(Subscriber<? super T> s);
    }

    public interface Subscriber<T> {
        void onComplete();

        void onError(Throwable t);

        void onNext(T t);

        void onSubscribe(Subscription s);
    }

    public interface Subscription {
        void cancel();

        void request(long n);
    }

}
