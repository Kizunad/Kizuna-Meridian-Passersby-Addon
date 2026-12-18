package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.LonePasserGameTest.cash;
import static dev.kizuna.meridian.passersby.LonePasserGameTest.click;
import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.everySecond;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;
import static dev.kizuna.meridian.passersby.PasserPlace.wear;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import dev.kizuna.meridian.story.api.StoryEncounters;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;

/** 被追杀的：他跑到玩家跟前求救，追的人随后赶到；护着、交人、指错路、不管，各有各的收场。 */
public final class ChaseGameTest {
    private static final String KEY = "passer.meridian_passersby.chase.";

    /** 有理没理由配置里的比例定死。 */
    private static PasserSchedule schedule(boolean innocent) {
        return new PasserSchedule(PasserSettings.parse(dev.kizuna.meridian.config.TomlFile.resource(PasserSettings.class,
                PasserSettings.DEFAULT_RESOURCE).replaceFirst("(?m)^innocent_share = .*$",
                        "innocent_share = " + (innocent ? "1.0" : "0.0"))));
    }

    private record Scene(GameTestHelper test, PasserPlace place, PasserGroup group, Mob fugitive, Mob chief) {
        ServerPlayer player() {
            return place.player();
        }

        boolean heard(String line) {
            return place.heard().contains(KEY + line);
        }

        void close() {
            group.dismiss();
            place.close();
        }
    }

    private static void pleading(GameTestHelper test, int lane, boolean innocent, Consumer<Scene> then) {
        PasserPlace place = PasserPlace.open(test, lane);
        place.player().getInventory().clearContent();
        place.send(schedule(innocent), PasserKind.CHASE, group -> {
            test.assertTrue(group.members().size() == 3, "来了 " + group.members().size() + " 个");
            Scene scene = new Scene(test, place, group, group.members().getFirst(), group.members().get(1));
            test.assertTrue(scene.fugitive().getItemBySlot(EquipmentSlot.OFFHAND).is(PasserItems.SEALED_BUNDLE) != innocent,
                    "包袱和有理没理对不上");
            everySecond(test, group);
            waitUntil(test, () -> scene.heard("plea." + (innocent ? "innocent" : "guilty")), () -> then.accept(scene));
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void shieldedPorterOwesAFavor(GameTestHelper test) {
        pleading(test, 11, true, scene -> {
            ServerPlayer player = scene.player();
            int morality = StoryEncounters.morality(player);
            click(test, scene.place(), KEY + "option.protect");
            waitUntil(test, () -> scene.heard("demand.innocent"), () -> {
                click(test, scene.place(), KEY + "option.fight");
                waitUntil(test, () -> CrisisEncounters.current(player).filter(record -> record.hasPending()).isPresent(),
                        () -> {
                            wear(test, scene.chief());
                            waitUntil(test, () -> scene.heard("saved.innocent"), () -> {
                                test.assertTrue(StoryEncounters.favors(player, "passersby/fugitive") == 1, "人情没记");
                                test.assertTrue(StoryEncounters.morality(player) > morality, "救了人品德没涨");
                                scene.close();
                            });
                        });
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void thiefHandedOverBringsAReward(GameTestHelper test) {
        pleading(test, 12, false, scene -> {
            int morality = StoryEncounters.morality(scene.player());
            click(test, scene.place(), KEY + "option.hand");
            waitUntil(test, () -> scene.heard("handed.guilty"), () -> {
                test.assertTrue(cash(scene.player()) > 0, "没给赏钱");
                test.assertTrue(StoryEncounters.morality(scene.player()) > morality, "拿贼品德没涨");
                test.assertFalse(scene.group().engages(scene.player()), "人交了还占着玩家");
                test.assertTrue(scene.chief().distanceTo(scene.fugitive()) < 5, "隔着老远就算接了人");
                waitUntil(test, () -> scene.chief().getItemBySlot(EquipmentSlot.OFFHAND).is(PasserItems.SEALED_BUNDLE), () -> {
                    test.assertTrue(scene.fugitive().getItemBySlot(EquipmentSlot.OFFHAND).isEmpty(), "包袱成了两个");
                    scene.close();
                });
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void pursuersFollowTheWrongDirection(GameTestHelper test) {
        pleading(test, 13, true, scene -> {
            click(test, scene.place(), KEY + "option.mislead");
            waitUntil(test, () -> scene.heard("misled.innocent"), () -> {
                double apart = scene.chief().distanceTo(scene.fugitive());
                waitUntil(test, () -> scene.chief().isRemoved() || scene.fugitive().isRemoved()
                        || scene.chief().distanceTo(scene.fugitive()) > apart + 12, () -> {
                            test.assertFalse(scene.heard("demand.innocent"), "指了路还来要人");
                            scene.close();
                        });
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void beatenRunawayCanBeSearchedOnce(GameTestHelper test) {
        pleading(test, 14, true, scene -> {
            ServerPlayer player = scene.player();
            click(test, scene.place(), KEY + "option.protect");
            waitUntil(test, () -> scene.heard("demand.innocent"), () -> {
                click(test, scene.place(), KEY + "option.aside");
                // 追的人走到他跟前拿完东西，他才坐在地上；没坐下以前搭话不理。
                waitUntil(test, () -> {
                    scene.group().talk(player, scene.fugitive());
                    return scene.heard("sprawled.innocent");
                }, () -> {
                    int morality = StoryEncounters.morality(player);
                    click(test, scene.place(), KEY + "option.search");
                    int taken = cash(player);
                    test.assertTrue(taken > 0 && StoryEncounters.morality(player) < morality, "搜到 " + taken);
                    scene.group().talk(player, scene.fugitive());
                    test.assertTrue(cash(player) == taken && !scene.group().engages(player), "还能再搜");
                    scene.close();
                });
            });
        });
    }
}
