package su.weavedwires.iroh.vpn.nativ;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BinaryVersionTest {

    @Test
    public void parse_releaseOutput() {
        assertEquals("0.41.1", BinaryVersion.parse("dumbpipe 0.41.1\n").getValue());
    }

    @Test
    public void parse_ignoresBlankLines() {
        assertEquals("0.41.1", BinaryVersion.parse("\n \t\ndumbpipe v0.41.1\n").getValue());
    }

    @Test
    public void parse_emptyOutputIsUnknown() {
        BinaryVersion version = BinaryVersion.parse("\n\n");
        assertFalse(version.isKnown());
        assertNull(version.getValue());
    }

    @Test
    public void parse_lineWithoutVersionKeepsIt() {
        BinaryVersion version = BinaryVersion.parse("error: unexpected argument\n");
        assertTrue(version.isKnown());
        assertEquals("error: unexpected argument", version.getValue());
    }
}
