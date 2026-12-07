package su.weavedwires.iroh.vpn.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public abstract class Subscription {
    private final long id;
    private final List<Connection> connections;

    protected Subscription(long id, List<Connection> connections) {
        this.id = id;
        this.connections = Collections.unmodifiableList(new ArrayList<>(connections));
    }

    public long getId() {
        return id;
    }

    public List<Connection> getConnections() {
        return connections;
    }

    public int size() {
        return connections.size();
    }

    public abstract String getName();

    public abstract boolean isRemote();

    public Connection findConnection(long connectionId) {
        for (Connection connection : connections) {
            if (connection.getId() == connectionId) {
                return connection;
            }
        }
        return null;
    }
}
