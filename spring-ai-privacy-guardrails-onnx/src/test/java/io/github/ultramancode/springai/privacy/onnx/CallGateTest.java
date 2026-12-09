package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CallGateTest {

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @AfterEach
    void stopExecutor() {
        this.executor.shutdownNow();
    }

    @Test
    void aCallerThatWaitsPastItsDeadlineTimesOut() throws Exception {
        CallGate gate = new CallGate(Duration.ofMillis(50), System::nanoTime);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<String> running = this.executor.submit(() -> gate.run(Long.MAX_VALUE, () -> {
            started.countDown();
            await(release);
            return "first";
        }));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        try {
            AtomicInteger calls = new AtomicInteger();
            assertThatThrownBy(() -> gate.run(gate.newDeadline(), calls::incrementAndGet))
                    .isInstanceOfSatisfying(PrivacyGuardrailException.class, failure ->
                            assertThat(failure.code()).isEqualTo(PrivacyFailureCode.ANALYZER_TIMEOUT));
            assertThat(calls).hasValue(0);
        } finally {
            release.countDown();
        }
        assertThat(running.get(10, TimeUnit.SECONDS)).isEqualTo("first");
        assertThat(gate.run(gate.newDeadline(), () -> "second")).isEqualTo("second");
    }

    @Test
    void aCallerInterruptedWhileWaitingStopsAndKeepsTheInterruptFlag() throws Exception {
        CallGate gate = new CallGate(Duration.ofSeconds(30), System::nanoTime);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        this.executor.submit(() -> gate.run(Long.MAX_VALUE, () -> {
            started.countDown();
            await(release);
            return null;
        }));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        AtomicReference<Thread> waiter = new AtomicReference<>();
        Future<Object[]> result = this.executor.submit(() -> {
            waiter.set(Thread.currentThread());
            try {
                gate.run(gate.newDeadline(), () -> "unexpected");
                return new Object[] {null, false};
            } catch (PrivacyGuardrailException failure) {
                return new Object[] {failure.code(), Thread.currentThread().isInterrupted()};
            }
        });
        try {
            // The waiter has a deadline, so it parks with a timeout while the first call holds the gate.
            awaitThreadState(waiter, Thread.State.TIMED_WAITING);
            waiter.get().interrupt();
            assertThat(result.get(10, TimeUnit.SECONDS))
                    .containsExactly(PrivacyFailureCode.ANALYSIS_INTERRUPTED, true);
        } finally {
            release.countDown();
        }
    }

    @Test
    void closeWaitsForTheRunningCallAndReleasesResourcesOnce() throws Exception {
        CallGate gate = new CallGate(Duration.ofSeconds(30), System::nanoTime);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger order = new AtomicInteger();
        AtomicInteger callFinishedAt = new AtomicInteger();
        AtomicInteger releasedAt = new AtomicInteger();
        AtomicInteger releases = new AtomicInteger();
        this.executor.submit(() -> gate.run(Long.MAX_VALUE, () -> {
            started.countDown();
            await(release);
            callFinishedAt.set(order.incrementAndGet());
            return null;
        }));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        AtomicReference<Thread> closer = new AtomicReference<>();
        Future<?> closing = this.executor.submit(() -> {
            closer.set(Thread.currentThread());
            gate.close(() -> {
                releasedAt.set(order.incrementAndGet());
                releases.incrementAndGet();
            });
        });
        // close has no deadline, so it parks without a timeout until the running call leaves the gate.
        awaitThreadState(closer, Thread.State.WAITING);
        assertThat(releases).hasValue(0);
        release.countDown();
        closing.get(10, TimeUnit.SECONDS);
        gate.close(releases::incrementAndGet);

        assertThat(callFinishedAt).hasValue(1);
        assertThat(releasedAt).hasValue(2);
        assertThat(releases).hasValue(1);
        assertThatThrownBy(() -> gate.run(gate.newDeadline(), () -> "after close"))
                .isInstanceOfSatisfying(PrivacyGuardrailException.class, failure ->
                        assertThat(failure.code()).isEqualTo(PrivacyFailureCode.ANALYZER_EXECUTION_FAILED));
    }

    @Test
    void aTimeoutTooLargeForTheClockNeverExpires() {
        CallGate gate = new CallGate(Duration.ofSeconds(Long.MAX_VALUE), () -> Long.MAX_VALUE - 10);
        assertThat(gate.newDeadline()).isEqualTo(Long.MAX_VALUE);
        assertThat(gate.run(gate.newDeadline(), () -> "done")).isEqualTo("done");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException interruption) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits until the thread is blocked in the given state, which shows that it reached the gate. */
    private static void awaitThreadState(AtomicReference<Thread> thread, Thread.State state)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.get() == null || thread.get().getState() != state) {
            assertThat(System.nanoTime() - deadline).as("thread reaches %s", state).isNegative();
            Thread.sleep(1);
        }
    }
}
