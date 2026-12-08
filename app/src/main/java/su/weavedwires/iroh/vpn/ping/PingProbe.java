package su.weavedwires.iroh.vpn.ping;

import java.io.File;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.proxy.ProxyNativeTool;
import su.weavedwires.iroh.vpn.repository.SettingsRepository;

public class PingProbe {
    // A dedicated range outside the OS ephemeral range. The tunnel's own QUIC endpoint binds
    // an ephemeral UDP socket, and letting it pick from the same pool made it steal the port
    // we had just probed ("bind udp socket: Address already in use").
    static final int PORT_RANGE_START = 20000;
    static final int PORT_RANGE_SIZE = 5000;

    private static final int LISTEN_WAIT_MILLIS = 5000;
    private static final int LISTEN_POLL_MILLIS = 50;
    private static final int START_ATTEMPTS = 3;
    private static final String START_FAILED = "tunnel did not start";

    private static int nextPort = PORT_RANGE_START;

    private final File workDir;
    private final File binary;
    private final SettingsRepository settings;
    private final Socks5Probe probe = new Socks5Probe();

    public PingProbe(File workDir, File binary, SettingsRepository settings) {
        this.workDir = workDir;
        this.binary = binary;
        this.settings = settings;
    }

    public PingResult measure(Connection connection) {
        if (connection == null || connection.getTicket() == null || connection.getTicket().isEmpty()) {
            return PingResult.error("no ticket");
        }

        int port = -1;
        for (int attempt = 0; attempt < START_ATTEMPTS; attempt++) {
            port = reservePort(port);
            if (port < 0) {
                return PingResult.error("no free port");
            }

            ProxyNativeTool tunnel = new ProxyNativeTool(workDir, binary);
            try {
                tunnel.start(new InetSocketAddress(Constant.LOCAL_HOST_ADDRESS, port), settings.getDnsServers(),
                        connection.getTicket());
            } catch (IOException e) {
                tunnel.stop();
                return PingResult.error(e.getMessage());
            }

            try {
                if (awaitListen(tunnel, port)) {
                    return measureThrough(port, connection);
                }
                if (tunnel.isRunning()) {
                    // Still starting after the wait: a retry would only wait again.
                    return PingResult.error(START_FAILED);
                }
            } finally {
                tunnel.stop();
            }
        }
        return PingResult.error(START_FAILED);
    }

    private PingResult measureThrough(int port, Connection connection) {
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
            return PingResult.error(e.getMessage());
        }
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

    private static boolean awaitListen(ProxyNativeTool tunnel, int port) {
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
