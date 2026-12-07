package su.weavedwires.iroh.vpn.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SubscriptionParserTest {
    private final SubscriptionParser parser = new SubscriptionParser();

    @Test
    public void parsesTitleAndConnections() {
        String body = "#profile-title: NoNameVPN\n"
                + "irohsocks://user:pass@ticket-alpha#Alpha\n"
                + "\n"
                + "irohsocks://user:pass@ticket-beta#Beta\n";

        SubscriptionParser.Result result = parser.parse(body);

        assertEquals("NoNameVPN", result.getTitle());
        assertTrue(result.hasTitle());
        assertEquals(2, result.getConnections().size());
        assertEquals("Alpha", result.getConnections().get(0).getName());
        assertEquals("ticket-alpha", result.getConnections().get(0).getTicket());
        assertEquals("user", result.getConnections().get(0).getUser());
        assertEquals("pass", result.getConnections().get(0).getPassword());
        assertEquals("ticket-beta", result.getConnections().get(1).getTicket());
        assertEquals(0, result.getSkipped());
    }

    @Test
    public void keepsWindowsLineEndings() {
        String body = "#profile-title: Windows\r\n"
                + "irohsocks://a:b@ticket#One\r\n";

        SubscriptionParser.Result result = parser.parse(body);

        assertEquals("Windows", result.getTitle());
        assertEquals(1, result.getConnections().size());
        assertEquals("One", result.getConnections().get(0).getName());
    }

    @Test
    public void stripsByteOrderMark() {
        String body = "\uFEFF#profile-title: BOM\n"
                + "irohsocks://a:b@ticket#One\n";

        SubscriptionParser.Result result = parser.parse(body);

        assertEquals("BOM", result.getTitle());
        assertEquals(1, result.getConnections().size());
    }

    @Test
    public void ignoresUnknownLines() {
        String body = "#profile-title: Mixed\n"
                + "#profile-update-interval: 12\n"
                + "garbage line\n"
                + "irohsocks://a:b@ticket#One\n"
                + "https://example.com/subscription\n";

        SubscriptionParser.Result result = parser.parse(body);

        assertEquals(1, result.getConnections().size());
        assertEquals(2, result.getSkipped());
    }

    @Test
    public void emptyBodyHasNoConnections() {
        SubscriptionParser.Result result = parser.parse("");

        assertTrue(result.isEmpty());
        assertFalse(result.hasTitle());
        assertNull(result.getTitle());
    }

    @Test
    public void titleIsCaseInsensitive() {
        SubscriptionParser.Result result = parser.parse("#PROFILE-TITLE: Upper\n");

        assertTrue(result.hasTitle());
        assertEquals("Upper", result.getTitle());
    }
}
