package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.LonePasserGameTest.CASH;
import static dev.kizuna.meridian.passersby.LonePasserGameTest.cash;
import static dev.kizuna.meridian.passersby.LonePasserGameTest.schedule;
import static dev.kizuna.meridian.passersby.LonePasserGameTest.stack;
import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.assertSet;
import static dev.kizuna.meridian.passersby.PasserPlace.everySecond;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;
import static dev.kizuna.meridian.passersby.PasserPlace.wear;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.server.FameRules;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 劫道的：远远地掂钱袋；围上来亮一下相就动手；输了真死；名气大的让路；头目伤重认栽，扔下钱袋。 */
public final class RobberGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(RobberGameTest.class);
    private static final String KEY = "passer.meridian_passersby.robbers.";
    private static final int MONEY = 60;
    private static final int DEED = 10;
    private static final int SECOND = 20;
    /** 重生以后等这么多 tick 再看血条。 */
    private static final int SETTLED = 5;
    private static final float DEADLY = 1_000;
    private static final int BLOWS = 20;

    /** 放一伙人来，等他们自己围上来说出 line 这一句。 */
    private static void met(GameTestHelper test, int lane, boolean famed, String line, Consumer<Scene> then) {
        PasserPlace place = PasserPlace.open(test, lane);
        ServerPlayer player = place.player();
        player.getInventory().clearContent();
        player.getInventory().add(stack(CASH, MONEY));
        // 剧情进度要过一会儿才读得到，读到以前入不了账。
        waitUntil(test, () -> !famed || renowned(player), () -> place.send(schedule(), PasserKind.ROBBERS, group -> {
            test.assertTrue(group.members().size() == 3, "来了 " + group.members().size() + " 个");
            for (int i = 0; i < group.members().size(); i++) {
                var held = group.members().get(i).getMainHandItem();
                test.assertTrue((i == 0 ? PasserArms.SABER : PasserArms.STAFF).holds(held), "手里的兵器不对：" + held);
                test.assertTrue(group.members().get(i).getDropChances().byEquipment(EquipmentSlot.MAINHAND) > 0, "打倒了不掉兵器");
                // 头目皮甲，喽啰山贼拼凑甲。
                assertSet(test, group.members().get(i), i == 0 ? "bs3d_gear:pi_jia_shen" : "bs3d_gear:tie_pian_hu_xin");
            }
            everySecond(test, group);
            // 远远看得见头目掂钱袋，揣好了才往前走，才看见人。
            Mob boss = group.members().getFirst();
            waitUntil(test, () -> boss.getOffhandItem().is(PasserItems.MONEY_POUCH), () -> {
                test.assertTrue(place.heard().isEmpty(), "掂着钱袋就喊上人了");
                test.assertTrue(boss.getForward().dot(player.position().subtract(boss.position())) > 0, "背对着人掂钱袋");
                waitUntil(test, () -> place.heard().contains(KEY + line), () -> {
                    test.assertTrue(boss.getOffhandItem().isEmpty(), "钱袋还拿在手里");
                    then.accept(new Scene(test, place, group));
                });
            });
        }));
    }

    /** 每次记一件善事，记到「声名在外」。 */
    private static boolean renowned(ServerPlayer player) {
        int renown = StoryEncounters.renown(player);
        if (renown < FameRules.Tier.FAMED.floor) {
            StoryEncounters.book(player, new StoryEncounters.Deed("passerby/test/" + renown, "robbers_beaten", DEED,
                    "passerby.robbers_beaten", ""));
        }
        return renown >= FameRules.Tier.FAMED.floor;
    }

    private record Scene(GameTestHelper test, PasserPlace place, PasserGroup group) {
        ServerPlayer player() {
            return place.player();
        }

        Mob boss() {
            return group.members().getFirst();
        }

        boolean fighting() {
            return CrisisEncounters.current(player()).filter(record -> record.hasPending()).isPresent();
        }

        void close() {
            group.dismiss();
            place.close();
        }
    }

    @GameTest(maxTicks = TIMEOUT)
    public void theyWarnOnceThenStrike(GameTestHelper test) {
        met(test, 7, false, "strike", scene -> {
            test.assertTrue(scene.group().engages(scene.player()) && !scene.fighting(), "话音没落就动手了");
            // 无敌的人原版不让当目标。
            scene.player().setInvulnerable(false);
            long warned = test.getLevel().getGameTime();
            waitUntil(test, scene::fighting, () -> {
                long waited = test.getLevel().getGameTime() - warned;
                test.assertTrue(waited >= SECOND, "亮相才 " + waited + " 刻就动手");
                test.assertTrue(scene.group().members().stream().allMatch(mob -> mob.getTarget() == scene.player()),
                        "有人没冲他来");
                test.assertTrue(cash(scene.player()) == MONEY, "还没打就少了钱");
                scene.close();
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void famousNameOpensTheRoad(GameTestHelper test) {
        met(test, 8, true, "heard_of", scene -> {
            test.assertFalse(scene.group().engages(scene.player()), "让了路还占着人");
            var stood = scene.boss().position();
            waitUntil(test, () -> scene.boss().position().distanceTo(stood) > 6, () -> {
                test.assertFalse(scene.fighting() || scene.place().heard().contains(KEY + "strike"), "让了路还动手");
                scene.close();
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void losingToThemIsDeath(GameTestHelper test) {
        met(test, 9, false, "strike", scene -> waitUntil(test, scene::fighting, () -> {
            ServerPlayer player = scene.player();
            player.setInvulnerable(false);
            ServerLevel level = player.level();
            // 打在手脚上的一下再重也未必要命，打到死为止。
            for (int blow = 0; blow < BLOWS && deaths(player) == 0; blow++) {
                player.invulnerableTime = 0;
                player.hurtServer(level, level.damageSources().mobAttack(scene.boss()), DEADLY);
            }
            test.assertTrue(deaths(player) == 1, BLOWS + " 下都没打死，血 " + player.getHealth());
            LOGGER.info("死的那一刻血 {}", player.getHealth());
            waitUntil(test, () -> !scene.group().engages(player), () -> {
                // 血不归零，死亡画面上点重生不认。
                test.assertTrue(player.isDeadOrDying(), "死了血还有 " + player.getHealth());
                test.assertFalse(scene.fighting(), "人死了还占着来犯的场位");
                test.assertFalse(scene.place().heard().contains(KEY + "yield"), "赢了还认栽");
                ServerPlayer again = scene.place().respawn();
                int[] passed = new int[1];
                waitUntil(test, () -> ++passed[0] > SETTLED, () -> {
                    LOGGER.info("重生以后血 {}", again.getHealth());
                    test.assertTrue(again.isAlive(), "重生以后还是死的，血 " + again.getHealth());
                    scene.close();
                });
            });
        }));
    }

    private static int deaths(ServerPlayer player) {
        return player.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void wornDownLeaderDropsThePurse(GameTestHelper test) {
        met(test, 10, false, "strike", scene -> waitUntil(test, scene::fighting, () -> {
            wear(test, scene.boss());
            // 认栽那一下做完才收场；扔下的钱袋可能已经被他捡了，只会多不会少。
            waitUntil(test, () -> scene.place().heard().contains(KEY + "yield") && !scene.fighting()
                    && !scene.group().engages(scene.player()), () -> {
                test.assertTrue(cash(scene.player()) >= MONEY, "赢了还丢钱：" + cash(scene.player()));
                scene.close();
            });
        }));
    }
}
