package su.weavedwires.iroh.vpn.net;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import su.weavedwires.iroh.vpn.model.Connection;

public class FetchedSubscription {
    private final URL url;
    private final String title;
    private final int skipped;
    private final List<Connection> connections;

    private FetchedSubscription(URL url, String title, int skipped, List<Connection> connections) {
        this.url = url;
        this.title = title;
        this.skipped = skipped;
        this.connections = Collections.unmodifiableList(new ArrayList<>(connections));
    }

    public static FetchedSubscription single(Connection connection) {
        List<Connection> single = new ArrayList<>(1);
        single.add(connection);
        return new FetchedSubscription(null, null, 0, single);
    }

    public static FetchedSubscription subscription(URL url, String title, int skipped, List<Connection> connections) {
        return new FetchedSubscription(url, title, skipped, connections);
    }

    public boolean isSingle() {
        return url == null;
    }

    public Connection getSingle() {
        return connections.get(0);
    }

    public URL getUrl() {
        return url;
    }

    public String getTitle() {
        return title;
    }

    public int getSkipped() {
        return skipped;
    }

    public List<Connection> getConnections() {
        return connections;
    }
}
