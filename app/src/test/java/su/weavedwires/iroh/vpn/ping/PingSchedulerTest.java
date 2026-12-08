package su.weavedwires.iroh.vpn.ping;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import su.weavedwires.iroh.vpn.model.Connection;

public class PingSchedulerTest {
    private static final int TAPS = 10;
    private static final long TIMEOUT_SECONDS = 5;

    @Test
    public void runsEveryCallWhilePreviousRunIsInFlight() throws Exception {
        assertEveryTapRuns(true);
    }

    @Test
    public void runsEveryCallInSequentialMode() throws Exception {
        assertEveryTapRuns(false);
    }

    @Test
    public void emptyListStartsNothing() {
        BlockingProbe probe = new BlockingProbe(new CountDownLatch(0));
        PingScheduler scheduler = new PingScheduler(probe, () -> true, Runnable::run);

        scheduler.measureAll(Collections.emptyList(), (connection, result) -> {
        });

        assertEquals(0, probe.calls.get());
    }

    private void assertEveryTapRuns(boolean parallel) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        BlockingProbe probe = new BlockingProbe(release);
        PingScheduler scheduler = new PingScheduler(probe, () -> parallel, Runnable::run);

        List<Connection> connections = Collections.singletonList(
                new Connection("test", "user", "pass", "ticket"));
        List<Integer> results = new CopyOnWriteArrayList<>();
        PingScheduler.Listener listener = (connection, result) -> results.add(result.getMillis());

        for (int tap = 0; tap < TAPS; tap++) {
            scheduler.measureAll(connections, listener);
        }

        awaitUntil(() -> probe.calls.get() == TAPS);
        assertEquals("every tap must start a measurement", TAPS, probe.calls.get());

        release.countDown();

        awaitUntil(() -> results.size() == TAPS);
        assertEquals("every measurement must reach the listener", TAPS, results.size());
    }

    private static void awaitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }

    private static class BlockingProbe extends PingProbe {
        private final CountDownLatch release;
        private final AtomicInteger calls = new AtomicInteger();

        BlockingProbe(CountDownLatch release) {
            super(new File("ping-test"), new File("ping-test/dumbpipe.so"), null);
            this.release = release;
        }

        @Override
        public PingResult measure(Connection connection) {
            int index = calls.incrementAndGet();
            try {
                release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return PingResult.of(index);
        }
    }
}
