package su.weavedwires.iroh.vpn.ping;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.HashSet;
import java.util.Set;

import su.weavedwires.iroh.vpn.constant.Constant;

public class PingProbePortTest {
    private static final InetAddress LOOPBACK = Constant.LOCAL_HOST_ADDRESS;
    private static final int RESERVED_PORTS = 500;

    @Test
    public void reservesUniquePortsOutsideTheEphemeralRange() throws IOException {
        Set<Integer> seen = new HashSet<>();
        for (int index = 0; index < RESERVED_PORTS; index++) {
            int port = PingProbe.reservePort(-1);
            assertTrue("port " + port + " is outside the range",
                    port >= PingProbe.PORT_RANGE_START
                            && port < PingProbe.PORT_RANGE_START + PingProbe.PORT_RANGE_SIZE);
            assertTrue("port " + port + " was reserved twice", seen.add(port));
        }
    }

    @Test
    public void marksPortBusyWhenTcpIsBound() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, LOOPBACK)) {
            port = socket.getLocalPort();
            assertFalse(PingProbe.isFree(port));
        }
        assertTrue(PingProbe.isFree(port));
    }

    @Test
    public void marksPortBusyWhenOnlyUdpIsBound() throws IOException {
        int port;
        try (DatagramSocket socket = new DatagramSocket(0, LOOPBACK)) {
            port = socket.getLocalPort();
            assertFalse("a free TCP port must not hide a busy UDP port", PingProbe.isFree(port));
        }
        assertTrue(PingProbe.isFree(port));
    }
}
