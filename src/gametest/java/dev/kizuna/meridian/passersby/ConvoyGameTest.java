package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.LonePasserGameTest.click;
import static dev.kizuna.meridian.passersby.LonePasserGameTest.schedule;
import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.everySecond;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.merchants.api.TravellingStalls;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.equine.Mule;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** 镖队：牵着骡子排开走；能看货、能同走；打谁镖师都还手；人撤了骡子和拴绳都不留。 */
public final class ConvoyGameTest {
    private static final String KEY = "passer.meridian_passersby.convoy.";
    /** 走着的时候前后两人至少隔这么远。 */
    private static final double APART = 2.5;
    /** 一刻里挪了这么多才算在走。 */
    private static final double STEP = 0.02;
    /** 倒着被拖的刻数最多这么多：掉头那一下难免滑两步。 */
    private static final int DRAGGED = 20;

    private record Scene(GameTestHelper test, PasserPlace place, PasserSchedule schedule, PasserGroup group, Mule mule) {
        ServerPlayer player() {
            return place.player();
        }

        Mob front() {
            return group.members().getFirst();
        }

        Mob merchant() {
            return group.members().get(1);
        }

        void close() {
            group.dismiss();
            test.assertTrue(mule.isRemoved(), "人撤了骡子还在");
            test.assertTrue(player().level().getEntitiesOfClass(ItemEntity.class, mule.getBoundingBox().inflate(16),
                    item -> item.getItem().is(Items.LEAD)).isEmpty(), "拴绳掉在地上");
            place.close();
        }
    }

    /** 等商人走到跟前，把玩家挪到他旁边。 */
    private static void met(GameTestHelper test, int lane, Consumer<Scene> then) {
        PasserPlace place = PasserPlace.open(test, lane);
        PasserSchedule schedule = schedule();
        place.send(schedule, PasserKind.CONVOY, group -> {
            test.assertTrue(group.members().size() == 3, "来了 " + group.members().size() + " 个");
            Mob merchant = group.members().get(1);
            List<Mule> mules = place.player().level().getEntitiesOfClass(Mule.class,
                    merchant.getBoundingBox().inflate(16), group::has);
            test.assertTrue(mules.size() == 1 && mules.getFirst().hasChest(), "骡子不对：" + mules);
            Mule mule = mules.getFirst();
            everySecond(test, group);
            place.near(group, merchant, () -> {
                test.assertTrue(mule.getLeashHolder() == merchant && mule.distanceTo(merchant) < 8,
                        "没牵着骡子，离 " + mule.distanceTo(merchant));
                test.assertTrue(group.members().getFirst().distanceTo(merchant) > APART
                        && group.members().getLast().distanceTo(merchant) > APART, "三个人挤在一处");
                place.player().snapTo(merchant.getX() + 2, merchant.getY(), merchant.getZ(), 90, 0);
                then.accept(new Scene(test, place, schedule, group, mule));
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void theMerchantStopsAndSells(GameTestHelper test) {
        met(test, 35, scene -> {
            // 右键骡子也是找商人说话。
            scene.schedule().talk(scene.player(), scene.mule());
            test.assertTrue(scene.group().engages(scene.player()) && scene.place().heard().contains(KEY + "greet"), "没停下");
            click(test, scene.place(), KEY + "option.goods");
            test.assertTrue(TravellingStalls.trading(scene.player(), scene.merchant()), "没摆开货");
            // 领头的挤到了商人跟前，再上路得重新拉开。
            Vec3 ahead = scene.front().position().subtract(scene.merchant().position()).horizontal().normalize();
            Vec3 crowded = scene.merchant().position().add(ahead);
            scene.front().snapTo(crowded.x, scene.front().getY(), crowded.z, scene.front().getYRot(), 0);
            TravellingStalls.close(scene.player(), scene.merchant());
            var stood = scene.merchant().position();
            waitUntil(test, () -> scene.merchant().position().distanceTo(stood) > 4, () -> {
                test.assertFalse(scene.group().engages(scene.player()), "走了还占着人");
                double gap = scene.front().distanceTo(scene.merchant());
                test.assertTrue(gap > APART, "领头的和商人挤在一处，只隔 " + gap);
                scene.close();
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void walkingTogetherTheyTalk(GameTestHelper test) {
        met(test, 36, scene -> {
            scene.schedule().talk(scene.player(), scene.merchant());
            click(test, scene.place(), KEY + "option.join");
            // 歇脚时骡子转过了身，上路以后得自己转回来，不能倒着被拖走。
            Mule mule = scene.mule();
            mule.setYRot(mule.getYRot() + 180);
            mule.setYBodyRot(mule.getYRot());
            Vec3[] last = {mule.position()};
            int[] walked = new int[1];
            int[] dragged = new int[1];
            waitUntil(test, () -> {
                // 走到后来总会转回来，所以一路数着，不能只看最后一眼。
                Vec3 step = mule.position().subtract(last[0]).horizontal();
                last[0] = mule.position();
                if (step.length() > STEP) {
                    walked[0]++;
                    if (Vec3.directionFromRotation(0, mule.yBodyRot).dot(step) < 0) {
                        dragged[0]++;
                    }
                }
                Mob merchant = scene.merchant();
                scene.player().snapTo(merchant.getX() + 2, merchant.getY(), merchant.getZ(), 90, 0);
                return scene.place().heard().contains(KEY + "chat.2");
            }, () -> {
                test.assertTrue(scene.place().heard().contains(KEY + "chat.1"), "闲话漏了一句");
                String tally = "骡子走了 " + walked[0] + " 刻，倒着被拖 " + dragged[0] + " 刻";
                System.out.println("[镖队用例] " + tally);
                test.assertTrue(walked[0] > DRAGGED && dragged[0] <= DRAGGED, tally);
                scene.close();
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hittingTheMuleAngersTheGuards(GameTestHelper test) {
        met(test, 37, scene -> {
            Mob front = scene.front();
            scene.player().setInvulnerable(false);
            scene.mule().hurtServer(scene.player().level(),
                    scene.player().level().damageSources().playerAttack(scene.player()), 1);
            waitUntil(test, () -> {
                test.assertFalse(front.isRemoved(), "打了骡子，镖师走完了也没还手");
                return HumanoidReactions.busy(front) && front.getTarget() == scene.player();
            }, scene::close);
        });
    }
}
