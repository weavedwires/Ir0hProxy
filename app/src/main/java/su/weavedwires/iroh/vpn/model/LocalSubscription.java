package su.weavedwires.iroh.vpn.model;

import java.util.List;

public class LocalSubscription extends Subscription {
    public static final long ID = 0;

    private final String name;

    public LocalSubscription(String name, List<Connection> connections) {
        super(ID, connections);
        this.name = name;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public boolean isRemote() {
        return false;
    }
}
