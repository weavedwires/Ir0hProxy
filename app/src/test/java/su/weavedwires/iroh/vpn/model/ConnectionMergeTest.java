package su.weavedwires.iroh.vpn.model;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ConnectionMergeTest {

    @Test
    public void keepsIdentifierOfKnownTicket() {
        List<Connection> existing = new ArrayList<>();
        existing.add(new Connection(41L, "Old name", "user", "pass", "ticket-alpha"));

        List<Connection> incoming = new ArrayList<>();
        incoming.add(new Connection("New name", "user", "pass", "ticket-alpha"));

        List<Connection> merged = ConnectionMerge.merge(existing, incoming);

        assertEquals(1, merged.size());
        assertEquals(41L, merged.get(0).getId());
        assertEquals("New name", merged.get(0).getName());
    }

    @Test
    public void differentUserIsDifferentConnection() {
        List<Connection> existing = new ArrayList<>();
        existing.add(new Connection(41L, "Old", "user-a", "pass", "ticket-alpha"));

        List<Connection> incoming = new ArrayList<>();
        incoming.add(new Connection("Fresh", "user-b", "pass", "ticket-alpha"));

        List<Connection> merged = ConnectionMerge.merge(existing, incoming);

        assertEquals(1, merged.size());
        assertEquals("user-b", merged.get(0).getUser());
        org.junit.Assert.assertNotEquals(41L, merged.get(0).getId());
    }

    @Test
    public void droppedConnectionsDisappear() {
        List<Connection> existing = new ArrayList<>();
        existing.add(new Connection(41L, "Old", "user", "pass", "ticket-alpha"));

        List<Connection> merged = ConnectionMerge.merge(existing, new ArrayList<>());

        assertEquals(0, merged.size());
    }

    @Test
    public void orderFollowsIncomingList() {
        List<Connection> existing = new ArrayList<>();
        existing.add(new Connection(41L, "A", "user", "pass", "ticket-a"));
        existing.add(new Connection(42L, "B", "user", "pass", "ticket-b"));

        List<Connection> incoming = new ArrayList<>();
        incoming.add(new Connection("B", "user", "pass", "ticket-b"));
        incoming.add(new Connection("A", "user", "pass", "ticket-a"));

        List<Connection> merged = ConnectionMerge.merge(existing, incoming);

        assertEquals("ticket-b", merged.get(0).getTicket());
        assertEquals(42L, merged.get(0).getId());
        assertEquals(41L, merged.get(1).getId());
    }
}
