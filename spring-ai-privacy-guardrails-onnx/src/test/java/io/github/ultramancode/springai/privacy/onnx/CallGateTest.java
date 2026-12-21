package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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
        CountDownLatch releaseCall = new CountDownLatch(1);
        Future<String> running = this.executor.submit(() -> gate.run(Long.MAX_VALUE, () -> {
            started.countDown();
            await(releaseCall);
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
            releaseCall.countDown();
        }
        assertThat(running.get(10, TimeUnit.SECONDS)).isEqualTo("first");
        assertThat(gate.run(gate.newDeadline(), () -> "after timeout")).isEqualTo("after timeout");
    }

    @Test
    void aCallerInterruptedWhileWaitingStopsAndKeepsTheInterruptFlag() throws Exception {
        CallGate gate = new CallGate(Duration.ofSeconds(30), System::nanoTime);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch releaseCall = new CountDownLatch(1);
        this.executor.submit(() -> gate.run(Long.MAX_VALUE, () -> {
            started.countDown();
            await(releaseCall);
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
            // The waiter has a deadline, so its thread is TIMED_WAITING while the first call holds the gate.
            awaitThreadState(waiter, Thread.State.TIMED_WAITING);
            waiter.get().interrupt();
            assertThat(result.get(10, TimeUnit.SECONDS))
                    .containsExactly(PrivacyFailureCode.ANALYSIS_INTERRUPTED, true);
        } finally {
            releaseCall.countDown();
        }
    }

    @Test
    void closeWaitsForTheRunningCallAndReleasesResourcesOnce() throws Exception {
        CallGate gate = new CallGate(Duration.ofSeconds(30), System::nanoTime);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch releaseCall = new CountDownLatch(1);
        List<String> events = new CopyOnWriteArrayList<>();
        Runnable releaseResources = () -> events.add("resources released");
        this.executor.submit(() -> gate.run(Long.MAX_VALUE, () -> {
            started.countDown();
            await(releaseCall);
            events.add("call finished");
            return null;
        }));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        AtomicReference<Thread> closer = new AtomicReference<>();
        Future<?> closing = this.executor.submit(() -> {
            closer.set(Thread.currentThread());
            gate.close(releaseResources);
        });
        // close has no deadline, so its thread is WAITING until the running call leaves the gate.
        awaitThreadState(closer, Thread.State.WAITING);
        assertThat(events).isEmpty();
        releaseCall.countDown();
        closing.get(10, TimeUnit.SECONDS);
        gate.close(releaseResources);

        assertThat(events).containsExactly("call finished", "resources released");
        assertThatThrownBy(() -> gate.run(gate.newDeadline(), () -> "after close"))
                .isInstanceOfSatisfying(PrivacyGuardrailException.class, failure ->
                        assertThat(failure.code()).isEqualTo(PrivacyFailureCode.ANALYZER_EXECUTION_FAILED));
    }

    @Test
    void aTimeoutTooLargeForTheClockNeverExpires() {
        // Converting the timeout to nanoseconds overflows a long, and so does adding it to the clock.
        // When that happens, CallGate uses Long.MAX_VALUE instead.
        long now = Long.MAX_VALUE - 10;
        CallGate gate = new CallGate(Duration.ofSeconds(Long.MAX_VALUE), () -> now);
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
