package su.weavedwires.iroh.vpn.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ConnectionMerge {
    private ConnectionMerge() {
    }

    public static List<Connection> merge(List<Connection> existing, List<Connection> incoming) {
        Map<String, Connection> known = new HashMap<>();
        for (Connection connection : existing) {
            known.put(key(connection), connection);
        }

        List<Connection> merged = new ArrayList<>(incoming.size());
        for (Connection connection : incoming) {
            Connection previous = known.get(key(connection));
            merged.add(previous == null ? connection : connection.withId(previous.getId()));
        }
        return merged;
    }

    private static String key(Connection connection) {
        String ticket = connection.getTicket() == null ? "" : connection.getTicket();
        String user = connection.getUser() == null ? "" : connection.getUser();
        return ticket + '\n' + user;
    }
}
