package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.everySecond;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;

import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import dev.kizuna.meridian.social.Social;
import dev.kizuna.meridian.social.rules.TalkRules;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Mob;

/** 闲路人从头到尾走一趟：看不见的地方现身、从身边过、叫住答话、走远消失；人数到顶不再来。 */
public final class StrollerGameTest {
    private static PasserSchedule schedule() {
        return new PasserSchedule(PasserSettings.defaults());
    }

    @GameTest(maxTicks = TIMEOUT)
    public void strollerWalksPastAndIsGone(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 0);
        place.send(schedule(), PasserKind.STROLLER, group -> {
            Mob mob = group.members().getFirst();
            double first = mob.distanceTo(place.player());
            test.assertTrue(first >= HumanoidTravels.NEAREST && first <= HumanoidTravels.FARTHEST, "现身处离玩家 " + first);
            test.assertTrue(mob.hasCustomName() && mob.getCustomName().toString().contains("stroller."),
                    "没有名字：" + mob.getCustomName());
            double[] nearest = {first};
            waitUntil(test, () -> {
                if (!mob.isRemoved()) {
                    nearest[0] = Math.min(nearest[0], mob.distanceTo(place.player()));
                }
                return group.over();
            }, () -> {
                test.assertTrue(nearest[0] <= PasserPlace.PASSING, "没从玩家身边过，最近 " + nearest[0]);
                place.close();
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void calledStrollerAnswersAndWalksOn(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 1);
        place.send(schedule(), PasserKind.STROLLER, group -> place.meet(group, mob -> {
            group.talk(place.player(), mob);
            test.assertTrue(place.heard().size() == 1 && place.heard().getFirst().endsWith(".answer"),
                    "答的话不对：" + place.heard());
            test.assertTrue(HumanoidTravels.phase(mob.getUUID()).filter(HumanoidTravels.Phase.PAUSED::equals).isPresent(),
                    "叫住了没站下");
            test.assertTrue(Social.talking(place.player()) && Social.talk(mob).isPresent(), "叫住了没进搭话");
            var stopped = mob.position();
            everySecond(test, group);
            // 玩家告辞：他做完告辞的手势接着走原来的路。
            Social.talk(mob).orElseThrow().end(TalkRules.End.LEFT);
            test.assertFalse(Social.talking(place.player()), "告辞了还算谈着");
            test.assertTrue(place.heard().size() == 1, "闲路人告辞时不该另说一句：" + place.heard());
            waitUntil(test, () -> mob.position().distanceTo(stopped) > 6, () -> {
                place.player().lookAt(EntityAnchorArgument.Anchor.EYES, mob.getEyePosition());
                group.dismiss();
                // 玩家就在跟前看着：不当面消失，转身走开，走远了才没（HumanoidVisitors.depart）。
                test.assertTrue(group.over() && HumanoidVisitors.withdrawing(mob), "撤了人没走开");
                place.close();
            });
        }));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void noMoreThanTheCap(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 2);
        PasserSchedule schedule = schedule();
        int cap = PasserSettings.defaults().maxGroups();
        fill(place, schedule, cap, () -> {
            test.assertTrue(schedule.send(place.player(), PasserKind.STROLLER).isEmpty(), "满了还能来");
            test.assertTrue(schedule.groups().size() == cap, "有 " + schedule.groups().size() + " 拨");
            schedule.groups().forEach(PasserGroup::dismiss);
            place.close();
        });
    }

    private static void fill(PasserPlace place, PasserSchedule schedule, int left, Runnable then) {
        if (left == 0) {
            then.run();
            return;
        }
        place.send(schedule, PasserKind.STROLLER, group -> fill(place, schedule, left - 1, then));
    }
}
