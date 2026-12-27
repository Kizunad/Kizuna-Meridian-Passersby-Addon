package dev.kizuna.meridian.passersby.rules;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.passersby.rules.PasserRules.Hour;
import dev.kizuna.meridian.passersby.rules.PasserRules.Way;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.Test;

public final class PasserRulesTest {
    private static final PasserSettings DEFAULTS = PasserSettings.defaults();
    private static final int DRAWS = 10_000;

    @Test
    public void gapStaysBetweenTheTwoBoundsAndDoublesInTheWild() {
        assertEquals(12_000, PasserRules.gap(DEFAULTS, Way.HIGHWAY, 0));
        assertEquals(24_000, PasserRules.gap(DEFAULTS, Way.FOOTPATH, 1));
        assertEquals(24_000, PasserRules.gap(DEFAULTS, Way.WILD, 0));
    }

    @Test
    public void newcomersAndRecentVictimsAreLeftAlone() {
        long day = PasserRules.DAY;
        assertFalse(PasserRules.dangerAllowed(DEFAULTS, 2 * day - 1, Optional.empty()));
        assertTrue(PasserRules.dangerAllowed(DEFAULTS, 2 * day, Optional.empty()));
        assertFalse(PasserRules.dangerAllowed(DEFAULTS, 10 * day, Optional.of(7 * day + 1)));
        assertTrue(PasserRules.dangerAllowed(DEFAULTS, 10 * day, Optional.of(7 * day)));
    }

    @Test
    public void halfTheDaytimePassersHaveNoBusiness() {
        var weights = PasserRules.weights(DEFAULTS, Hour.DAY, Way.WILD, true);
        Map<PasserKind, Integer> seen = new EnumMap<>(PasserKind.class);
        for (int i = 0; i < DRAWS; i++) {
            seen.merge(PasserRules.draw(weights, (i + 0.5) / DRAWS).orElseThrow(), 1, Integer::sum);
        }
        assertEquals(DRAWS / 2, (int) seen.get(PasserKind.STROLLER));
        assertEquals(DRAWS / 10, seen.get(PasserKind.ROBBERS) + seen.get(PasserKind.CHASE));
    }

    @Test
    public void nightLeavesOnlyTrouble() {
        assertEquals(Set.of(PasserKind.ROBBERS, PasserKind.CHASE),
                PasserRules.weights(DEFAULTS, Hour.NIGHT, Way.HIGHWAY, true).keySet());
        var quiet = PasserRules.weights(DEFAULTS, Hour.NIGHT, Way.HIGHWAY, false);
        assertTrue(quiet.isEmpty());
        assertTrue(PasserRules.draw(quiet, 0.5).isEmpty());
    }

    @Test
    public void highwaysTradeAndFootpathsRob() {
        var highway = PasserRules.weights(DEFAULTS, Hour.DAY, Way.HIGHWAY, true);
        var footpath = PasserRules.weights(DEFAULTS, Hour.DAY, Way.FOOTPATH, true);
        assertTrue(highway.get(PasserKind.SCRAP_BUYER) > footpath.get(PasserKind.SCRAP_BUYER));
        assertTrue(highway.get(PasserKind.ROBBERS) < footpath.get(PasserKind.ROBBERS));
    }

    @Test
    public void convoysKeepToTheRoads() {
        assertTrue(PasserRules.weights(DEFAULTS, Hour.DAY, Way.HIGHWAY, true).get(PasserKind.CONVOY)
                > PasserRules.weights(DEFAULTS, Hour.DAY, Way.FOOTPATH, true).get(PasserKind.CONVOY));
        assertFalse(PasserRules.weights(DEFAULTS, Hour.DAY, Way.WILD, true).containsKey(PasserKind.CONVOY));
        assertFalse(PasserRules.weights(DEFAULTS, Hour.NIGHT, Way.HIGHWAY, true).containsKey(PasserKind.CONVOY));
    }

    @Test
    public void aQuietRoadHasNoRobbersAndMoreTraffic() {
        var usual = PasserRules.weights(DEFAULTS, Hour.DAY, Way.HIGHWAY, true);
        var quiet = PasserRules.quietened(usual);
        assertFalse(quiet.containsKey(PasserKind.ROBBERS));
        assertTrue(quiet.get(PasserKind.STROLLER) > usual.get(PasserKind.STROLLER));
        assertTrue(quiet.get(PasserKind.CONVOY) > usual.get(PasserKind.CONVOY));
        assertEquals(usual.get(PasserKind.CHASE), quiet.get(PasserKind.CHASE));
    }

    @Test
    public void clockSplitsIntoDayDuskNight() {
        assertEquals(Hour.DAY, PasserRules.hour(0));
        assertEquals(Hour.DUSK, PasserRules.hour(12_500));
        assertEquals(Hour.NIGHT, PasserRules.hour(24_000 + 18_000));
        assertEquals(Hour.DAY, PasserRules.hour(23_500));
    }

    @Test
    public void chaseScoresFollowWhoIsInTheRight() {
        assertEquals(8, ChaseRules.Act.DROVE_OFF.delta(true));
        assertEquals(-6, ChaseRules.Act.DROVE_OFF.delta(false));
        assertEquals(-8, ChaseRules.Act.HANDED_OVER.delta(true));
        assertEquals(6, ChaseRules.Act.HANDED_OVER.delta(false));
        assertTrue(ChaseRules.innocent(DEFAULTS, 0.59));
        assertFalse(ChaseRules.innocent(DEFAULTS, 0.6));
    }

    @Test
    public void badSettingsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> PasserSettings.parse(text().replace("= 0.5", "= 5.0")));
        assertThrows(IllegalArgumentException.class, () -> PasserSettings.parse(text().replace("max_groups = 3", "max_groups = 0")));
        assertThrows(IllegalArgumentException.class, () -> PasserSettings.parse(text().replace("chase =", "chese =")));
        assertThrows(IllegalArgumentException.class, () -> PasserSettings.parse("surprise = 1\n" + text()));
    }

    private static String text() {
        return dev.kizuna.meridian.config.TomlFile.resource(PasserSettings.class, PasserSettings.DEFAULT_RESOURCE);
    }
}
