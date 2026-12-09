package su.weavedwires.iroh.vpn.ping;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.proxy.ProxyNativeTool;
import su.weavedwires.iroh.vpn.repository.SettingsRepository;

public class PingProbe {
    private static final String TAG = "PingProbe";

    // A dedicated range outside the OS ephemeral range. The tunnel's own QUIC endpoint binds
    // an ephemeral UDP socket, and letting it pick from the same pool made it steal the port
    // we had just probed ("bind udp socket: Address already in use").
    static final int PORT_RANGE_START = 20000;
    static final int PORT_RANGE_SIZE = 5000;

    static final int LISTEN_WAIT_MILLIS = 5000;
    private static final int LISTEN_POLL_MILLIS = 50;

    private static int nextPort = PORT_RANGE_START;

    private final File workDir;
    private final File binary;
    private final SettingsRepository settings;
    private final Socks5Probe probe = new Socks5Probe();
    private final Map<String, PingTunnel> tunnels = new ConcurrentHashMap<>();
    private final ScheduledExecutorService idleExecutor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "ping idle");
        thread.setDaemon(true);
        return thread;
    });

    public PingProbe(File workDir, File binary, SettingsRepository settings) {
        this.workDir = workDir;
        this.binary = binary;
        this.settings = settings;
    }

    public PingResult measure(Connection connection) {
        if (connection == null || connection.getTicket() == null || connection.getTicket().isEmpty()) {
            return error(connection, "no ticket");
        }
        return tunnel(connection.getTicket()).measure(connection);
    }

    /**
     * Stops every tunnel: measurements in flight will fail, nothing is left running.
     * Stops happen off the caller's thread because closing a process can block.
     */
    public void shutdown() {
        idleExecutor.shutdownNow();
        List<PingTunnel> stopped = new ArrayList<>(tunnels.values());
        tunnels.clear();
        Thread thread = new Thread(() -> {
            for (PingTunnel tunnel : stopped) {
                tunnel.stop();
            }
        }, "ping stop");
        thread.setDaemon(true);
        thread.start();
    }

    private PingTunnel tunnel(String ticket) {
        PingTunnel existing = tunnels.get(ticket);
        if (existing != null) {
            return existing;
        }
        PingTunnel created = new PingTunnel(this, ticket);
        PingTunnel raced = tunnels.putIfAbsent(ticket, created);
        return raced == null ? created : raced;
    }

    PingResult measureThrough(int port, Connection connection) {
        try {
            int millis = probe.measure(
                    new InetSocketAddress(Constant.LOCAL_HOST_ADDRESS, port),
                    connection.getUser(),
                    connection.getPassword(),
                    Constant.PING_HOST,
                    Constant.PING_PORT,
                    Constant.PING_TIMEOUT_MS);
            return PingResult.of(millis);
        } catch (IOException e) {
            return error(connection, reason(e));
        }
    }

    ProxyNativeTool newTool() {
        return new ProxyNativeTool(workDir, binary);
    }

    List<InetAddress> dnsServers() {
        return settings.getDnsServers();
    }

    boolean relayOnly() {
        return settings.isRelayOnly();
    }

    ScheduledFuture<?> schedule(Runnable task, long delayMillis) {
        return idleExecutor.schedule(task, delayMillis, TimeUnit.MILLISECONDS);
    }

    static PingResult error(Connection connection, String reason) {
        String name = connection == null ? null : connection.getName();
        Log.w(TAG, name == null ? "Ping error: " + reason : "Ping error: " + reason + " [" + name + "]");
        return PingResult.error(reason);
    }

    static String reason(IOException e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }

    /**
     * The tunnel prints its failure to stdout/stderr; the secret key line is noise, not a reason.
     */
    static String tunnelDetail(ProxyNativeTool tunnel) {
        String output = tunnel.getLastOutput();
        if (output == null || output.isEmpty() || output.startsWith("using secret key")) {
            return "";
        }
        return ": " + output;
    }

    /**
     * Picks the next port in {@link #PORT_RANGE_START}..{@code +PORT_RANGE_SIZE} that is free for both TCP and UDP.
     * The scan continues after {@code previous} when it points inside the range, so a tunnel that failed to bind is
     * not retried on the same port.
     */
    static synchronized int reservePort(int previous) {
        int start = previous >= PORT_RANGE_START && previous < PORT_RANGE_START + PORT_RANGE_SIZE
                ? previous + 1
                : nextPort;
        for (int step = 0; step < PORT_RANGE_SIZE; step++) {
            int port = PORT_RANGE_START + Math.floorMod(start - PORT_RANGE_START + step, PORT_RANGE_SIZE);
            if (isFree(port)) {
                nextPort = PORT_RANGE_START + Math.floorMod(port - PORT_RANGE_START + 1, PORT_RANGE_SIZE);
                return port;
            }
        }
        return -1;
    }

    static boolean isFree(int port) {
        try (ServerSocket tcp = new ServerSocket(port, 1, Constant.LOCAL_HOST_ADDRESS)) {
            tcp.getLocalPort();
        } catch (IOException e) {
            return false;
        }
        try (DatagramSocket udp = new DatagramSocket(port, Constant.LOCAL_HOST_ADDRESS)) {
            udp.getLocalPort();
        } catch (IOException e) {
            return false;
        }
        return true;
    }

    static boolean awaitListen(ProxyNativeTool tunnel, int port) {
        long deadline = System.currentTimeMillis() + LISTEN_WAIT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            if (!tunnel.isRunning()) {
                return false;
            }
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(Constant.LOCAL_HOST_ADDRESS, port), LISTEN_POLL_MILLIS);
                return true;
            } catch (IOException ignored) {
                try {
                    Thread.sleep(LISTEN_POLL_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }
}
