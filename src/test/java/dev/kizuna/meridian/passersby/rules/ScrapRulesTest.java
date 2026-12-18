package dev.kizuna.meridian.passersby.rules;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.kizuna.meridian.passersby.rules.ScrapRules.Grade;
import java.util.List;
import org.junit.Test;

public final class ScrapRulesTest {
    @Test
    public void wornGoodsAreCheaperButNeverFree() {
        assertEquals(10, ScrapRules.worth(Grade.PLAIN, 1));
        assertEquals(7, ScrapRules.worth(Grade.PLAIN, 0.5));
        assertEquals(4, ScrapRules.worth(Grade.PLAIN, 0));
        assertTrue(ScrapRules.worth(Grade.POOR, 0) >= 1);
    }

    @Test
    public void barterTakesNoMoreThanNeeded() {
        assertEquals(List.of(1), ScrapRules.barter(List.of(10L, 160L, 40L), 90));
        // 四十、四十不够，再添一件十文的就够。
        assertEquals(List.of(0, 1, 2), ScrapRules.barter(List.of(40L, 40L, 10L, 3L), 90));
    }

    @Test
    public void tooLittleBuysNoScroll() {
        assertTrue(ScrapRules.barter(List.of(40L, 40L), 90).isEmpty());
        assertTrue(ScrapRules.barter(List.of(), 90).isEmpty());
    }
}
