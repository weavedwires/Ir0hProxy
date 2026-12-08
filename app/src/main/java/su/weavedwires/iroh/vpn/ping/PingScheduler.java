package su.weavedwires.iroh.vpn.ping;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import su.weavedwires.iroh.vpn.model.Connection;

public class PingScheduler {
    private static final Executor NEW_THREAD = task -> {
        Thread thread = new Thread(task, "ping " + UUID.randomUUID());
        thread.setDaemon(true);
        thread.start();
    };

    public interface Listener {
        void onPing(Connection connection, PingResult result);
    }

    private final PingProbe probe;
    private final BooleanSupplier pingParallel;
    private final Executor mainExecutor;

    public PingScheduler(PingProbe probe, BooleanSupplier pingParallel, Executor mainExecutor) {
        this.probe = probe;
        this.pingParallel = pingParallel;
        this.mainExecutor = mainExecutor;
    }

    public void measureAll(List<Connection> connections, Listener listener) {
        if (connections.isEmpty()) {
            return;
        }

        if (pingParallel.getAsBoolean()) {
            measure(connections, listener, NEW_THREAD);
        } else {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            measure(connections, listener, executor);
            executor.shutdown();
        }
    }

    public void shutdown() {
        probe.shutdown();
    }

    private void measure(List<Connection> connections, Listener listener, Executor executor) {
        for (Connection connection : connections) {
            executor.execute(() -> {
                PingResult result = probe.measure(connection);
                mainExecutor.execute(() -> listener.onPing(connection, result));
            });
        }
    }
}
