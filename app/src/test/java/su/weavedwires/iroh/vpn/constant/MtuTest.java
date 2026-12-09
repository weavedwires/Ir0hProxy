package su.weavedwires.iroh.vpn.constant;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MtuTest {

    @Test
    public void default_isUnderDatagramCeiling() {
        assertEquals(1200, Constant.DEFAULT_MTU);
    }

    @Test
    public void normalize_keepsValuesInsideRange() {
        assertEquals(Constant.MIN_MTU, Constant.normalizeMtu(Constant.MIN_MTU));
        assertEquals(1400, Constant.normalizeMtu(1400));
        assertEquals(Constant.MAX_MTU, Constant.normalizeMtu(Constant.MAX_MTU));
    }

    @Test
    public void normalize_fallsBackToDefaultOutsideRange() {
        assertEquals(Constant.DEFAULT_MTU, Constant.normalizeMtu(0));
        assertEquals(Constant.DEFAULT_MTU, Constant.normalizeMtu(Constant.MIN_MTU - 1));
        assertEquals(Constant.DEFAULT_MTU, Constant.normalizeMtu(Constant.MAX_MTU + 1));
    }
}
