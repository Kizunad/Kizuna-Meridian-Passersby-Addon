package dev.kizuna.meridian.passersby.rules;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class RobberRulesTest {
    @Test
    public void leaderIsStrongOnlyAgainstTrueQi() {
        assertFalse(RobberRules.strong(false, 0));
        assertTrue(RobberRules.strong(true, 0));
        assertFalse(RobberRules.strong(true, 0.99));
    }

    @Test
    public void leaderGivesUpSoonerWhenAlone() {
        assertFalse(RobberRules.broken(0.5, 2));
        assertTrue(RobberRules.broken(0.5, 0));
        assertTrue(RobberRules.broken(0.3, 2));
    }
}
