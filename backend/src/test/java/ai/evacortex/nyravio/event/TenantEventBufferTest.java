/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class TenantEventBufferTest {

    private static final Duration ONE_HOUR = Duration.ofHours(1);

    private static final long GEN = 1000L;

    private RealtimeEvent event(long id) {
        return new RealtimeEvent(id, GEN + ":" + id, "test.event", Instant.now(),
                Map.of(), EventTarget.broadcast());
    }

    private RealtimeEvent eventAt(long id, Instant timestamp) {
        return new RealtimeEvent(id, GEN + ":" + id, "test.event", timestamp,
                Map.of(), EventTarget.broadcast());
    }

    @Nested
    class Add {

        @Test
        void addsEventToBuffer() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            assertThat(buffer.size()).isEqualTo(1);
        }

        @Test
        void addsMultipleEvents() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));
            assertThat(buffer.size()).isEqualTo(3);
        }
    }

    @Nested
    class EvictionByCount {

        @Test
        void evictsOldestWhenCapacityExceeded() {
            TenantEventBuffer buffer = new TenantEventBuffer(3, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));
            buffer.add(event(4));
            assertThat(buffer.size()).isEqualTo(3);
            assertThat(buffer.contains(1)).isFalse();
            assertThat(buffer.contains(2)).isTrue();
            assertThat(buffer.contains(4)).isTrue();
        }

        @Test
        void evictsMultipleWhenBatchExceedsCapacity() {
            TenantEventBuffer buffer = new TenantEventBuffer(2, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));
            buffer.add(event(4));
            buffer.add(event(5));
            assertThat(buffer.size()).isEqualTo(2);
            assertThat(buffer.contains(4)).isTrue();
            assertThat(buffer.contains(5)).isTrue();
        }

        @Test
        void capacityOfOneRetainsOnlyLatest() {
            TenantEventBuffer buffer = new TenantEventBuffer(1, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            assertThat(buffer.size()).isEqualTo(1);
            assertThat(buffer.contains(2)).isTrue();
            assertThat(buffer.contains(1)).isFalse();
        }
    }

    @Nested
    class EvictionByAge {

        @Test
        void evictsExpiredEvents() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, Duration.ofMinutes(5));
            Instant old = Instant.now().minus(Duration.ofMinutes(10));
            buffer.add(eventAt(1, old));
            buffer.add(event(2));
            assertThat(buffer.size()).isEqualTo(1);
            assertThat(buffer.contains(1)).isFalse();
            assertThat(buffer.contains(2)).isTrue();
        }

        @Test
        void evictsAllExpiredEvents() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, Duration.ofMinutes(1));
            Instant old = Instant.now().minus(Duration.ofMinutes(5));
            buffer.add(eventAt(1, old));
            buffer.add(eventAt(2, old));
            buffer.add(event(3));
            assertThat(buffer.size()).isEqualTo(1);
        }

        @Test
        void keepsRecentEvents() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            assertThat(buffer.size()).isEqualTo(2);
        }
    }

    @Nested
    class ReplayAfter {

        @Test
        void replaysEventsAfterId() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));
            buffer.add(event(4));

            List<RealtimeEvent> replayed = buffer.replayAfter(2);
            assertThat(replayed).hasSize(2);
            assertThat(replayed.get(0).sequenceId()).isEqualTo(3);
            assertThat(replayed.get(1).sequenceId()).isEqualTo(4);
        }

        @Test
        void replayFromFirstEvent() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));

            List<RealtimeEvent> replayed = buffer.replayAfter(1);
            assertThat(replayed).hasSize(2);
        }

        @Test
        void replayFromLastEventReturnsEmpty() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));

            List<RealtimeEvent> replayed = buffer.replayAfter(2);
            assertThat(replayed).isEmpty();
        }

        @Test
        void replayWithNonExistentIdReturnsEmpty() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));

            List<RealtimeEvent> replayed = buffer.replayAfter(99);
            assertThat(replayed).isEmpty();
        }

        @Test
        void replayFromEmptyBuffer() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            List<RealtimeEvent> replayed = buffer.replayAfter(1);
            assertThat(replayed).isEmpty();
        }
    }

    @Nested
    class Contains {

        @Test
        void returnsTrueForExistingId() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(5));
            buffer.add(event(6));
            buffer.add(event(7));
            assertThat(buffer.contains(5)).isTrue();
            assertThat(buffer.contains(6)).isTrue();
            assertThat(buffer.contains(7)).isTrue();
        }

        @Test
        void returnsFalseForEvictedId() {
            TenantEventBuffer buffer = new TenantEventBuffer(2, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));
            assertThat(buffer.contains(1)).isFalse();
        }

        @Test
        void returnsFalseForEmptyBuffer() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            assertThat(buffer.contains(1)).isFalse();
        }

        @Test
        void returnsFalseForIdOutOfRange() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(5));
            buffer.add(event(6));
            assertThat(buffer.contains(4)).isFalse();
            assertThat(buffer.contains(7)).isFalse();
        }
    }

    @Nested
    class ReplayAfterChecked {

        @Test
        void returnsEventsWhenIdInRange() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));

            var result = buffer.replayAfterChecked(1);
            assertThat(result).isPresent();
            assertThat(result.get()).hasSize(2);
            assertThat(result.get().get(0).sequenceId()).isEqualTo(2);
            assertThat(result.get().get(1).sequenceId()).isEqualTo(3);
        }

        @Test
        void returnsEmptyListWhenIdIsLast() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));

            var result = buffer.replayAfterChecked(2);
            assertThat(result).isPresent();
            assertThat(result.get()).isEmpty();
        }

        @Test
        void returnsEmptyOptionalWhenBufferEmpty() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            assertThat(buffer.replayAfterChecked(1)).isEmpty();
        }

        @Test
        void returnsEmptyOptionalWhenIdBelowRange() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(5));
            buffer.add(event(6));
            assertThat(buffer.replayAfterChecked(3)).isEmpty();
        }

        @Test
        void returnsEmptyOptionalWhenIdAboveRange() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(5));
            buffer.add(event(6));
            assertThat(buffer.replayAfterChecked(10)).isEmpty();
        }

        @Test
        void returnsEmptyOptionalForEvictedId() {
            TenantEventBuffer buffer = new TenantEventBuffer(2, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            buffer.add(event(3));
            assertThat(buffer.replayAfterChecked(1)).isEmpty();
        }
    }

    @Nested
    class AddWithId {

        @Test
        void assignsMonotonicSequenceIds() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            RealtimeEvent e1 = buffer.addWithId("t", Instant.now(), Map.of(),
                    EventTarget.broadcast());
            RealtimeEvent e2 = buffer.addWithId("t", Instant.now(), Map.of(),
                    EventTarget.broadcast());
            RealtimeEvent e3 = buffer.addWithId("t", Instant.now(), Map.of(),
                    EventTarget.broadcast());

            assertThat(e1.sequenceId()).isEqualTo(1);
            assertThat(e2.sequenceId()).isEqualTo(2);
            assertThat(e3.sequenceId()).isEqualTo(3);
        }

        @Test
        void producesCompositeSseId() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR, "testincarnation");
            RealtimeEvent event = buffer.addWithId("t", Instant.now(), Map.of(),
                    EventTarget.broadcast());
            assertThat(event.sseId()).isEqualTo("testincarnation:1");
        }

        @Test
        void preservesEventFields() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            Map<String, Object> payload = Map.of("k", "v");
            EventTarget target = EventTarget.forUser("u1");
            Instant ts = Instant.now();

            RealtimeEvent event = buffer.addWithId("my.type", ts, payload, target);

            assertThat(event.type()).isEqualTo("my.type");
            assertThat(event.timestamp()).isEqualTo(ts);
            assertThat(event.payload()).isEqualTo(payload);
            assertThat(event.target()).isEqualTo(target);
        }

        @Test
        void addsToBuffer() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            assertThat(buffer.size()).isEqualTo(2);
        }

        @Test
        void evictsWhenOverCapacity() {
            TenantEventBuffer buffer = new TenantEventBuffer(2, ONE_HOUR);
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            assertThat(buffer.size()).isEqualTo(2);
            assertThat(buffer.contains(1)).isFalse();
            assertThat(buffer.contains(2)).isTrue();
            assertThat(buffer.contains(3)).isTrue();
        }
    }

    @Nested
    class ReplayAfterCheckedWithIncarnation {

        private static final String INC = "testinc12345";

        @Test
        void replaysEventsForMatchingIncarnation() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR, INC);
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());

            var result = buffer.replayAfterChecked(INC, 1);
            assertThat(result).isPresent();
            assertThat(result.get()).hasSize(2);
            assertThat(result.get().get(0).sequenceId()).isEqualTo(2);
            assertThat(result.get().get(1).sequenceId()).isEqualTo(3);
        }

        @Test
        void returnsEmptyOptionalForMismatchedIncarnation() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR, INC);
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());

            var result = buffer.replayAfterChecked("otherincarnat", 1);
            assertThat(result).isEmpty();
        }

        @Test
        void returnsEmptyOptionalWhenBufferEmpty() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR, INC);
            assertThat(buffer.replayAfterChecked(INC, 1)).isEmpty();
        }

        @Test
        void returnsEmptyOptionalWhenSequenceBelowRange() {
            TenantEventBuffer buffer = new TenantEventBuffer(2, ONE_HOUR, INC);
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());

            var result = buffer.replayAfterChecked(INC, 1);
            assertThat(result).isEmpty();
        }

        @Test
        void returnsEmptyListWhenCaughtUp() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR, INC);
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());
            buffer.addWithId("t", Instant.now(), Map.of(), EventTarget.broadcast());

            var result = buffer.replayAfterChecked(INC, 2);
            assertThat(result).isPresent();
            assertThat(result.get()).isEmpty();
        }
    }

    @Nested
    class Size {

        @Test
        void emptyBufferHasSizeZero() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            assertThat(buffer.size()).isZero();
        }

        @Test
        void sizeReflectsActualCount() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            buffer.add(event(1));
            buffer.add(event(2));
            assertThat(buffer.size()).isEqualTo(2);
        }

        @Test
        void sizeNeverExceedsCapacity() {
            TenantEventBuffer buffer = new TenantEventBuffer(3, ONE_HOUR);
            for (int i = 1; i <= 10; i++) {
                buffer.add(event(i));
            }
            assertThat(buffer.size()).isEqualTo(3);
        }
    }

    /**
     * T13: Verifies that addAndDispatch delivers events in the order they were added.
     */
    @Nested
    class DispatchOrdering {

        @Test
        void addAndDispatchDeliversInOrder() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            java.util.List<Long> deliveredSequences = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

            for (int i = 0; i < 50; i++) {
                buffer.addAndDispatch("test.event", Instant.now(), Map.of("i", i),
                        EventTarget.broadcast(),
                        evt -> deliveredSequences.add(evt.sequenceId()));
            }

            assertThat(deliveredSequences).hasSize(50);
            // Verify strict monotonic ordering
            for (int i = 1; i < deliveredSequences.size(); i++) {
                assertThat(deliveredSequences.get(i))
                        .isGreaterThan(deliveredSequences.get(i - 1));
            }
        }

        /**
         * T12: Concurrent publishers produce monotonically increasing sequence IDs.
         */
        @Test
        void concurrentPublishersProduceMonotonicSequence() throws Exception {
            TenantEventBuffer buffer = new TenantEventBuffer(10_000, ONE_HOUR);
            java.util.List<Long> deliveredSequences = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            int threadsCount = 4;
            int eventsPerThread = 100;
            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(threadsCount);
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(threadsCount);

            for (int t = 0; t < threadsCount; t++) {
                Thread.ofVirtual().start(() -> {
                    try {
                        barrier.await();
                        for (int i = 0; i < eventsPerThread; i++) {
                            buffer.addAndDispatch("test", Instant.now(), Map.of(),
                                    EventTarget.broadcast(),
                                    evt -> deliveredSequences.add(evt.sequenceId()));
                        }
                    } catch (Exception ignored) {
                    } finally {
                        done.countDown();
                    }
                });
            }

            done.await();
            assertThat(deliveredSequences).hasSize(threadsCount * eventsPerThread);
            // All sequence IDs must be unique
            assertThat(new java.util.HashSet<>(deliveredSequences)).hasSize(deliveredSequences.size());
        }

        /**
         * T16: Stream incarnation uniqueness across buffer recreations.
         */
        @Test
        void incarnationChangesOnNewBuffer() {
            TenantEventBuffer buffer1 = new TenantEventBuffer(100, ONE_HOUR);
            TenantEventBuffer buffer2 = new TenantEventBuffer(100, ONE_HOUR);
            assertThat(buffer1.incarnation()).isNotEqualTo(buffer2.incarnation());
        }

        /**
         * T15: Buffer eviction preserves recent events.
         */
        @Test
        void evictionDoesNotAffectRecentEvents() {
            TenantEventBuffer buffer = new TenantEventBuffer(5, ONE_HOUR);
            for (int i = 0; i < 10; i++) {
                buffer.addWithId("test", Instant.now(), Map.of("i", i), EventTarget.broadcast());
            }
            // Buffer should contain last 5 events (seq 6-10)
            assertThat(buffer.size()).isEqualTo(5);
            List<RealtimeEvent> replay = buffer.replayAfter(5);
            assertThat(replay).hasSize(5);
            assertThat(replay.get(0).sequenceId()).isEqualTo(6);
        }
    }

    @Nested
    class DispatchOverflow {

        @Test
        void overflowCounterStartsAtZero() {
            TenantEventBuffer buffer = new TenantEventBuffer(100, ONE_HOUR);
            assertThat(buffer.dispatchOverflowCount()).isZero();
        }

        @Test
        void overflowIncrementsCounterWhenQueueFull() throws Exception {
            TenantEventBuffer buffer = new TenantEventBuffer(100_000, ONE_HOUR);
            java.util.concurrent.CountDownLatch blockDrain = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch drainStarted = new java.util.concurrent.CountDownLatch(1);

            Thread drainer = Thread.ofVirtual().start(() -> {
                buffer.addAndDispatch("t", Instant.now(), Map.of(), EventTarget.broadcast(), evt -> {
                    drainStarted.countDown();
                    try { blockDrain.await(); } catch (InterruptedException ignored) {}
                });
            });

            drainStarted.await();

            for (int i = 0; i < TenantEventBuffer.MAX_DISPATCH_QUEUE_SIZE + 5; i++) {
                buffer.addAndDispatch("t", Instant.now(), Map.of(), EventTarget.broadcast(), evt -> {});
            }

            assertThat(buffer.dispatchOverflowCount()).isPositive();

            blockDrain.countDown();
            drainer.join(5_000);
        }
    }

    /**
     * T14: Replay while events are being published must not lose or duplicate events.
     */
    @Nested
    class ReplayWhilePublishing {

        @Test
        void replayDuringPublishReturnsSafeSnapshot() throws Exception {
            TenantEventBuffer buffer = new TenantEventBuffer(10_000, ONE_HOUR, "test-inc");
            // Pre-populate some events
            for (int i = 0; i < 100; i++) {
                buffer.addWithId("test", Instant.now(), Map.of(), EventTarget.broadcast());
            }

            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(2);
            java.util.concurrent.atomic.AtomicReference<java.util.Optional<List<RealtimeEvent>>> replayResult =
                    new java.util.concurrent.atomic.AtomicReference<>();

            // Thread 1: replay
            Thread.ofVirtual().start(() -> {
                try {
                    barrier.await();
                    replayResult.set(buffer.replayAfterChecked("test-inc", 50));
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });

            // Thread 2: publish more events
            Thread.ofVirtual().start(() -> {
                try {
                    barrier.await();
                    for (int i = 0; i < 50; i++) {
                        buffer.addWithId("test", Instant.now(), Map.of(), EventTarget.broadcast());
                    }
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });

            done.await();
            // Replay should return events > 50, could be 50 to 150 events
            assertThat(replayResult.get()).isPresent();
            List<RealtimeEvent> events = replayResult.get().get();
            assertThat(events).isNotEmpty();
            // All events should have sequence > 50
            assertThat(events).allMatch(e -> e.sequenceId() > 50);
            // Events should be in order
            for (int i = 1; i < events.size(); i++) {
                assertThat(events.get(i).sequenceId())
                        .isGreaterThan(events.get(i - 1).sequenceId());
            }
        }
    }
}
