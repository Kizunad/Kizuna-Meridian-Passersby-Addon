package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;

import dev.kizuna.meridian.passersby.scene.Scrolls;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.util.HashSet;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

/** 路人给的卷挑这个人学得了的：测试数据往 {@code road_scrolls} 里塞了一卷要肝、胆经的《疾息吐纳》，抽多少回都不该抽中它。 */
public final class ScrollsGameTest {
    private static final TagKey<Item> ROAD_SCROLLS = TagKey.create(Registries.ITEM,
            Identifier.parse("meridian_passersby:road_scrolls"));
    private static final Identifier USELESS = Identifier.parse("meridian_story:swift_one_scroll");
    /** 名单里不到十卷，抽这么多回还没中，漏抽的机会可以不计。 */
    private static final int DRAWS = 400;
    private static final int LANE = 40;

    @GameTest(maxTicks = TIMEOUT)
    public void nobodyIsHandedAScrollTheyCannotUse(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, LANE);
        var player = place.player();
        waitUntil(test, () -> TechniqueFabric.service().observe(player.getUUID()).isPresent(), () -> {
            var server = test.getLevel().getServer();
            for (String meridian : new String[] {"lung", "large_intestine", "stomach", "spleen", "heart",
                    "small_intestine", "bladder", "kidney"}) {
                for (String side : new String[] {"left_", "right_"}) {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                            "meridian opening complete " + player.getScoreboardName() + " " + side + meridian + "_meridian");
                }
            }
            Item useless = BuiltInRegistries.ITEM.getOptional(USELESS).orElseThrow();
            test.assertTrue(useless.getDefaultInstance().is(ROAD_SCROLLS), "测试数据没把那一卷塞进名单");
            var drawn = new HashSet<Item>();
            for (int draw = 0; draw < DRAWS; draw++) {
                Scrolls.unlearned(player, test.getLevel().getRandom()).ifPresent(stack -> drawn.add(stack.getItem()));
            }
            test.assertTrue(drawn.size() > 1, "学得了的卷也不给了：" + drawn);
            test.assertFalse(drawn.contains(useless), "给了一卷他开不了经脉的");
            place.close();
        });
    }
}
