/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.*;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ExecutionControlTest {
    @Test
    void explicitCancellationStopsUpstreamBeforePropagatingFailure() {
        var stopped = new AtomicBoolean();
        var signal = reactor.core.publisher.Sinks.<Void>empty();
        reactor.test.StepVerifier.create(ExecutionControl.untilCancelled(
                        reactor.core.publisher.Flux.never().doOnCancel(() -> stopped.set(true)), signal.asMono()))
                .then(() -> signal.tryEmitError(new java.util.concurrent.CancellationException()))
                .expectError(java.util.concurrent.CancellationException.class).verify();
        assertThat(stopped).isTrue();
    }

    @Test
    void cancellationIsScopedAndObservesAlreadyCancelledDurableState() {
        ai.evacortex.nyravio.tenant.TenantContext.set("tenant");
        try {
            var signals = new ExecutionControl.Cancellations();
            reactor.test.StepVerifier.create(signals.watch("tenant", "user", "request", () -> true,
                            java.time.Duration.ofSeconds(30)))
                    .then(() -> signals.afterCommit("other", "user", "request"))
                    .then(() -> signals.afterCommit("tenant", "other", "request"))
                    .then(() -> signals.afterCommit("tenant", "user", "request"))
                    .expectError(java.util.concurrent.CancellationException.class).verify();
            reactor.test.StepVerifier.create(signals.watch("tenant", "user", "request", () -> false,
                            java.time.Duration.ofSeconds(30)))
                    .expectError(java.util.concurrent.CancellationException.class).verify();
            var started = new AtomicBoolean();
            reactor.test.StepVerifier.create(ExecutionControl.untilCancelled(
                            reactor.core.publisher.Mono.fromCallable(() -> { started.set(true); return "started"; }).flux(),
                            signals.watch("tenant", "user", "request", () -> false, java.time.Duration.ofSeconds(30))))
                    .expectError(java.util.concurrent.CancellationException.class).verify();
            assertThat(started).isFalse();
            var subscribed = new AtomicBoolean();
            reactor.test.StepVerifier.create(ExecutionControl.untilCancelled(
                            reactor.core.publisher.Flux.defer(() -> {
                                subscribed.set(true);
                                return reactor.core.publisher.Flux.just("provider dispatch");
                            }),
                            signals.watch("tenant", "user", "request", () -> false, java.time.Duration.ofSeconds(30))))
                    .expectError(java.util.concurrent.CancellationException.class).verify();
            assertThat(subscribed).isFalse();
        } finally {
            ai.evacortex.nyravio.tenant.TenantContext.clear();
        }
    }

    @Test
    void cancelledOperationCanNeverBeStarted() {
        ExecutionControl control = new ExecutionControl(
                Instant.now().plusSeconds(120), 2, 1024, 5);
        AtomicBoolean entered = new AtomicBoolean();
        AtomicInteger cancellations = new AtomicInteger();
        control.onCancel(cancellations::incrementAndGet);
        control.cancel();
        control.cancel();

        assertThat(cancellations.get()).isEqualTo(1);
        assertThatThrownBy(() -> control.startIfActive(() -> {
            entered.set(true);
            return null;
        })).isInstanceOf(IllegalStateException.class);
        assertThat(entered.get()).isFalse();
    }

    @Test
    void expiredDeadlineCannotReserveOrStartExternalAction() {
        ExecutionControl control = new ExecutionControl(
                Instant.now().minusSeconds(1), 1, 512, 2);
        assertThat(control.isActive()).isFalse();
        assertThatThrownBy(() -> control.reserveOperation(1))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> control.startIfActive(() -> 1))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void concurrentPermitsAndAggregateCostAreStrictlyBounded() {
        ExecutionControl control = new ExecutionControl(
                Instant.now().plusSeconds(120), 2, 1024, 3);
        var p1 = control.reserveOperation(1);
        var p2 = control.reserveOperation(1);
        assertThatThrownBy(() -> control.reserveOperation(1))
                .isInstanceOf(IllegalStateException.class);
        p1.close();
        p1.close(); // double close must not increase the semaphore count
        var p3 = control.reserveOperation(1);
        assertThatThrownBy(() -> control.reserveOperation(1))
                .isInstanceOf(IllegalStateException.class);
        p2.close();
        p3.close();
        assertThatThrownBy(() -> control.reserveOperation(1))
                .isInstanceOf(IllegalStateException.class); // cumulative cost exhausted
    }

    @Test
    void outputBytesCannotExceedRequestWideBudget() {
        ExecutionControl control = new ExecutionControl(
                Instant.now().plusSeconds(120), 1, 50, 5);
        assertThat(control.reserveResultBytes(30)).isTrue();
        assertThat(control.reserveResultBytes(21)).isFalse();
        assertThat(control.reserveResultBytes(20)).isTrue();
        assertThat(control.reserveResultBytes(1)).isFalse();
        assertThat(control.reserveResultBytes(-1)).isFalse();
    }
}
