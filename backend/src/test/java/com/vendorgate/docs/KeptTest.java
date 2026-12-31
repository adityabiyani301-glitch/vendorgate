package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class KeptTest {
    private static final int MB = 1 << 20;
    private final AtomicInteger works = new AtomicInteger();
    private final UUID file = UUID.randomUUID();

    private byte[] ask(int page, int size) throws IOException {
        return Kept.of(file, page, "test", b -> b.length, () -> {
            works.incrementAndGet();
            return new byte[size];
        });
    }

    /** Forty people open the same page at the same moment. */
    @Test
    void theWorkIsDoneOnceForEverybody() throws Exception {
        CountDownLatch begun = new CountDownLatch(1), go = new CountDownLatch(1);
        try (ExecutorService people = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<byte[]> look = () -> Kept.of(file, 1, "slow", b -> b.length, () -> {
                works.incrementAndGet();
                begun.countDown();
                await(go);
                return new byte[] {1, 2, 3};
            });
            List<Future<byte[]>> all = new ArrayList<>(List.of(people.submit(look)));
            await(begun);
            for (int i = 0; i < 39; i++) all.add(people.submit(look));
            Thread.sleep(100);
            assertThat(all).noneMatch(Future::isDone);
            go.countDown();
            for (Future<byte[]> f : all) assertThat(f.get(10, TimeUnit.SECONDS)).isSameAs(all.getFirst().get());
        }
        assertThat(works).hasValue(1);
        // Another page, and other work on the same page, are not mixed up with it.
        assertThat(ask(1, 5)).hasSize(5);
        assertThat(ask(2, 6)).hasSize(6);
        assertThat(Kept.<byte[]>known(file, 1, "slow")).hasSize(3);
        assertThat(Kept.<byte[]>known(file, 3, "slow")).isNull();
    }

    @Test
    void whatFailedIsTriedAgain() throws Exception {
        CountDownLatch begun = new CountDownLatch(1), go = new CountDownLatch(1);
        try (ExecutorService people = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<String> look = () -> Kept.of(file, 1, "broken", s -> 0, () -> {
                works.incrementAndGet();
                begun.countDown();
                await(go);
                throw new IOException("damaged");
            });
            Future<String> first = people.submit(look);
            await(begun);
            Future<String> second = people.submit(look);
            Thread.sleep(100);
            go.countDown();
            for (Future<String> f : List.of(first, second)) assertThatThrownBy(() -> f.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class).cause().isInstanceOf(IOException.class).hasMessage("damaged");
        }
        assertThat(works).hasValue(1);
        assertThat(Kept.of(file, 1, "broken", String::length, () -> "good")).isEqualTo("good");
        assertThat(Kept.of(file, 1, "broken", String::length, () -> "not asked any more")).isEqualTo("good");
    }

    /** A person at a screen is told that the server is busy. A case that has to be checked does not fail because of that. */
    @Test
    void thePatienceOfOneDoesNotStopTheWorkOfAnother() throws Exception {
        CountDownLatch begun = new CountDownLatch(1), go = new CountDownLatch(1);
        try (ExecutorService both = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<String> person = both.submit(() -> ScopedValue.where(Limits.PATIENCE, 1).call(() -> Kept.of(file, 1, "busy", s -> 0, () -> {
                begun.countDown();
                await(go);
                throw new Limits.Busy();
            })));
            await(begun);
            Future<String> check = both.submit(() -> Kept.of(file, 1, "busy", s -> 0, () -> "checked"));
            Future<String> other = both.submit(() -> ScopedValue.where(Limits.PATIENCE, 1).call(() -> Kept.of(file, 1, "busy", s -> 0, () -> "checked")));
            Thread.sleep(100);
            go.countDown();
            assertThatThrownBy(() -> person.get(10, TimeUnit.SECONDS)).cause().isInstanceOf(Limits.Busy.class);
            assertThat(check.get(10, TimeUnit.SECONDS)).isEqualTo("checked");
            assertThatThrownBy(() -> other.get(10, TimeUnit.SECONDS)).cause().isInstanceOf(Limits.Busy.class);
        }
    }

    @Test
    void theOldestIsForgottenWhenThereIsTooMuch() throws IOException {
        ask(0, MB);
        int most = (int) Math.clamp(Runtime.getRuntime().maxMemory() / 16 / MB, 8, 100);
        for (int page = 1; page < most * 2; page++) {
            ask(page, MB);
            ask(0, MB); // somebody looks at this one all the time
        }
        assertThat(works).hasValue(most * 2);
        assertThat(Kept.<byte[]>known(file, 0, "test")).isNotNull();
        assertThat(Kept.<byte[]>known(file, most * 2 - 1, "test")).isNotNull();
        assertThat(Kept.<byte[]>known(file, 1, "test")).isNull();
        long there = java.util.stream.IntStream.range(0, most * 2).filter(p -> Kept.known(file, p, "test") != null).count();
        assertThat(there).isBetween(most - 2L, (long) most);
        // One that is very large would push out all the others, so it is not kept.
        ask(1000, most / 2 * MB);
        assertThat(Kept.<byte[]>known(file, 1000, "test")).isNull();
        assertThat(Kept.<byte[]>known(file, 0, "test")).isNotNull();
        Kept.forget();
        assertThat(Kept.<byte[]>known(file, 0, "test")).isNull();
    }

    /** A page without any text is an answer as well. */
    @Test
    void nothingIsAlsoAnAnswer() throws IOException {
        for (int i = 0; i < 3; i++) assertThat(Kept.<String>of(file, 1, "nothing", String::length, () -> works.incrementAndGet() > 0 ? null : "")).isNull();
        assertThat(works).hasValue(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
