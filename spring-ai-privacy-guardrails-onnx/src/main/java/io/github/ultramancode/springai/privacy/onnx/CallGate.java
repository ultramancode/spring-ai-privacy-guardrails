package io.github.ultramancode.springai.privacy.onnx;

import io.github.ultramancode.springai.privacy.core.PrivacyFailureCode;
import io.github.ultramancode.springai.privacy.core.PrivacyGuardrailException;
import io.github.ultramancode.springai.privacy.core.PrivacyPhase;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Lets one tokenizer or model call run at a time and stops new calls after a deadline,
 * an interruption or {@link #close(Runnable)}. Callers are served in arrival order.
 * A call that has already started is not cancelled.
 */
final class CallGate {

    private final long timeoutNanos;
    private final LongSupplier nanoClock;
    private final ReentrantLock lock = new ReentrantLock(true);
    private boolean closed;

    CallGate(Duration timeout, LongSupplier nanoClock) {
        long nanos;
        try {
            nanos = timeout.toNanos();
        } catch (ArithmeticException overflow) {
            nanos = Long.MAX_VALUE;
        }
        this.timeoutNanos = nanos;
        this.nanoClock = nanoClock;
    }

    /** Returns the clock value after which an analysis that starts now cannot start another call. */
    long newDeadline() {
        long now = this.nanoClock.getAsLong();
        long deadline = now + this.timeoutNanos;
        // A sum past Long.MAX_VALUE wraps to a negative number.
        return deadline < now ? Long.MAX_VALUE : deadline;
    }

    /**
     * Runs one call while no other call is running. Waiting for another call counts against the deadline.
     *
     * @throws PrivacyGuardrailException if the thread is interrupted, the deadline passes before
     *                                   the call can start, or the gate is closed
     */
    <T> T run(long deadline, Supplier<T> call) {
        if (Thread.currentThread().isInterrupted()) {
            throw interrupted();
        }
        long remainingNanos = deadline - this.nanoClock.getAsLong();
        boolean acquired;
        try {
            acquired = remainingNanos > 0 && this.lock.tryLock(remainingNanos, TimeUnit.NANOSECONDS);
        } catch (InterruptedException interruption) {
            Thread.currentThread().interrupt();
            throw interrupted();
        }
        if (!acquired) {
            throw new PrivacyGuardrailException(
                    PrivacyFailureCode.ANALYZER_TIMEOUT,
                    PrivacyPhase.ANALYSIS,
                    "ONNX analyzer did not complete within its timeout"
            );
        }
        try {
            if (this.closed) {
                throw new PrivacyGuardrailException(
                        PrivacyFailureCode.ANALYZER_EXECUTION_FAILED,
                        PrivacyPhase.ANALYSIS,
                        "ONNX analyzer is closed"
                );
            }
            return call.get();
        } finally {
            this.lock.unlock();
        }
    }

    /** Waits for the running call, then releases the resources once. Later calls to {@link #run} fail. */
    void close(Runnable releaseResources) {
        this.lock.lock();
        try {
            if (this.closed) {
                return;
            }
            this.closed = true;
            releaseResources.run();
        } finally {
            this.lock.unlock();
        }
    }

    private static PrivacyGuardrailException interrupted() {
        return new PrivacyGuardrailException(
                PrivacyFailureCode.ANALYSIS_INTERRUPTED,
                PrivacyPhase.ANALYSIS,
                "PII analysis interrupted"
        );
    }
}
