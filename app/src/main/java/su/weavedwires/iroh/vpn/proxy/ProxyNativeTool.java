package su.weavedwires.iroh.vpn.proxy;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

import su.weavedwires.iroh.vpn.nativ.BinaryNativeTool;
import su.weavedwires.iroh.vpn.nativ.CmdBuilder;

public class ProxyNativeTool extends BinaryNativeTool {
    private final File binary;

    public ProxyNativeTool(File workDir, File binary) {
        super(workDir, binary);
        this.binary = binary;
    }

    public void start(InetSocketAddress address, List<InetAddress> dnsServers, String ticket, boolean relayOnly) throws IOException {
        runProcess(command("connect-net", address, dnsServers, ticket, null, relayOnly));
    }

    /**
     * TCP-only tunnel: no UDP listener and no datagram link, which keeps throwaway
     * probes cheap (the ping package uses this). One warm QUIC connection is enough
     * for a probe, while the default warms four.
     */
    public void startTcp(InetSocketAddress address, List<InetAddress> dnsServers, String ticket, boolean relayOnly) throws IOException {
        runProcess(command("connect-tcp", address, dnsServers, ticket, 1, relayOnly));
    }

    private CmdBuilder command(String subcommand, InetSocketAddress address, List<InetAddress> dnsServers,
                               String ticket, Integer muxConnections, boolean relayOnly) {
        CmdBuilder cmd = new CmdBuilder()
                .add(binary.getAbsolutePath())
                .add(subcommand)
                .add("--addr")
                .add(hostPort(address));

        if (muxConnections != null) {
            cmd.add("--mux").add(muxConnections.toString());
        }

        if (relayOnly) {
            cmd.add("--no-direct");
        }

        if (dnsServers != null && !dnsServers.isEmpty()) {
            cmd.add("--dns-server")
                    .add(joinHosts(dnsServers));
        }

        cmd.add(ticket);
        return cmd;
    }

    private static String hostPort(InetSocketAddress address) {
        return address.getAddress().getHostAddress() + ":" + address.getPort();
    }

    private static String joinHosts(List<InetAddress> dnsServers) {
        List<String> hosts = new ArrayList<>(dnsServers.size());
        for (InetAddress address : dnsServers) {
            hosts.add(address.getHostAddress());
        }
        return String.join(",", hosts);
    }
}
