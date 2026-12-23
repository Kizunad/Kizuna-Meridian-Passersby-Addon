package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.everySecond;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;

import dev.kizuna.meridian.config.TomlFile;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.Phase;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/** 每种路人挨了打都有反应，没有站着等死的：不会武的逃，收旧货的先求再逃，拿兵器的还手；没跑掉的事后接着赶路。 */
public final class ReactionGameTest {
    /** 逃命的人至少跑开这么远。 */
    private static final double AWAY = 14;
    /** 比劫道的停下来掂钱袋的距离还远。 */
    private static final double OUT_OF_SIGHT = 45;
    private static final Map<UUID, List<Phase>> PHASES = new HashMap<>();

    static {
        HumanoidReactions.CHANGED.register((mob, phase, attacker) ->
                PHASES.computeIfAbsent(mob.getUUID(), id -> new ArrayList<>()).add(phase));
    }

    private static List<Phase> phases(Mob mob) {
        return PHASES.getOrDefault(mob.getUUID(), List.of());
    }

    private static void punch(PasserPlace place, Mob mob) {
        mob.invulnerableTime = 0;
        mob.hurtServer(place.test().getLevel(), place.test().getLevel().damageSources().playerAttack(place.player()), 1);
    }

    /** 路边窜出来的怪打他一下；怪自己不动。别设无敌，无敌的原版不让当目标。 */
    private static Mob bitten(PasserPlace place, Mob mob) {
        var level = place.test().getLevel();
        Mob beast = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.EVENT);
        beast.snapTo(mob.getX() + 1.5, mob.getY(), mob.getZ(), 0, 0);
        beast.setNoAi(true /* noAi */);
        level.addFreshEntity(beast);
        mob.invulnerableTime = 0;
        mob.hurtServer(level, level.damageSources().mobAttack(beast), 1);
        return beast;
    }

    private static void met(GameTestHelper test, int lane, PasserKind kind, BiConsumer<PasserPlace, PasserGroup> then) {
        PasserPlace place = PasserPlace.open(test, lane);
        var settings = PasserSettings.parse(TomlFile.resource(PasserSettings.class, PasserSettings.DEFAULT_RESOURCE)
                .replaceFirst("(?m)^innocent_share = .*$", "innocent_share = 1.0"));
        place.send(new PasserSchedule(settings), kind, group -> place.meet(group, mob -> then.accept(place, group)));
    }

    private static void end(PasserPlace place, PasserGroup group) {
        group.members().forEach(mob -> PHASES.remove(mob.getUUID()));
        group.dismiss();
        place.close();
    }

    private static boolean onRoad(Mob mob) {
        return HumanoidTravels.phase(mob.getUUID()).filter(HumanoidTravels.Phase.WALKING::equals).isPresent();
    }

    /** 打一下，喊着跑开，不再回到路上。 */
    private static void runs(PasserPlace place, PasserGroup group, Mob mob, String lines) {
        GameTestHelper test = place.test();
        everySecond(test, group);
        punch(place, mob);
        test.assertTrue(phases(mob).equals(List.of(Phase.FLEEING)), "挨打没逃：" + phases(mob));
        test.assertTrue(HumanoidTravels.phase(mob.getUUID()).isEmpty(), "要逃了还在赶路");
        test.assertTrue(place.heard().getLast().startsWith("passer.meridian_passersby." + lines + ".react.flee."),
                "喊的是 " + place.heard());
        waitUntil(test, () -> mob.isRemoved() || mob.distanceTo(place.player()) >= AWAY, () -> {
            test.assertTrue(mob.isAlive(), "人没跑掉");
            end(place, group);
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void struckStrollerRuns(GameTestHelper test) {
        met(test, 16, PasserKind.STROLLER, (place, group) -> {
            Mob mob = group.members().getFirst();
            // 正站着答话的也一样跑。
            group.talk(place.player(), mob);
            runs(place, group, mob, "stroller");
            test.assertFalse(group.engages(place.player()), "都跑了还算谈着");
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void struckPorterLimpsAway(GameTestHelper test) {
        met(test, 17, PasserKind.WOUNDED, (place, group) -> runs(place, group, group.members().getFirst(), "wounded"));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void struckScrapBuyerPleadsThenRunsWithoutHisLoad(GameTestHelper test) {
        met(test, 18, PasserKind.SCRAP_BUYER, (place, group) -> {
            Mob mob = group.members().getFirst();
            everySecond(test, group);
            group.talk(place.player(), mob);
            waitUntil(test, () -> PasserProps.grounded(mob), () -> {
                punch(place, mob);
                test.assertTrue(phases(mob).equals(List.of(Phase.PLEADING)), "头一下没求饶：" + phases(mob));
                punch(place, mob);
                test.assertTrue(phases(mob).equals(List.of(Phase.PLEADING, Phase.FLEEING)), "再打没逃：" + phases(mob));
                waitUntil(test, () -> mob.isRemoved() || mob.distanceTo(place.player()) >= AWAY, () -> {
                    test.assertTrue(mob.isAlive(), "人没跑掉");
                    test.assertFalse(mob.getItemBySlot(EquipmentSlot.MAINHAND).is(PasserItems.SCRAP_LOAD), "担子又回到肩上了");
                    end(place, group);
                });
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void pleadingManWalksOnOnceTheBeastIsGone(GameTestHelper test) {
        met(test, 19, PasserKind.SCRAP_BUYER, (place, group) -> {
            Mob mob = group.members().getFirst();
            Mob beast = bitten(place, mob);
            test.assertTrue(phases(mob).equals(List.of(Phase.PLEADING)), "被怪打了没反应：" + phases(mob));
            beast.discard();
            everySecond(test, group);
            waitUntil(test, () -> onRoad(mob), () -> {
                test.assertTrue(mob.getMainHandItem().is(PasserItems.SCRAP_LOAD), "担子丢了");
                end(place, group);
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void struckRunawayBoltsAndThePursuersWalkOn(GameTestHelper test) {
        met(test, 20, PasserKind.CHASE, (place, group) -> {
            Mob fugitive = group.members().getFirst();
            List<Mob> pursuers = group.members().subList(1, 3);
            runs(place, group, fugitive, "runaway");
            test.assertTrue(pursuers.stream().allMatch(ReactionGameTest::onRoad), "追的人停在路上了");
            test.assertFalse(group.engages(place.player()), "人都跑了还占着玩家");
        });
    }

    /** 被怪打了的当场还手，同伙一起上；怪没了接着赶路。 */
    private static void fightsBack(PasserPlace place, PasserGroup group, Mob mob, Mob ally) {
        GameTestHelper test = place.test();
        Mob beast = bitten(place, mob);
        for (LivingEntity one : List.of(mob, ally)) {
            test.assertTrue(phases((Mob) one).equals(List.of(Phase.FIGHTING)) && ((Mob) one).getTarget() == beast,
                    "没还手：" + phases((Mob) one) + "，盯着 " + ((Mob) one).getTarget() + "，血 " + one.getHealth()
                            + "，离挨打的 " + one.distanceTo(mob) + " 格");
        }
        beast.discard();
        // 玩家还站在跟前的话，劫道的一回到路上就又拦上来，看不出接着赶路。
        var player = place.player();
        player.snapTo(player.getX() + OUT_OF_SIGHT, player.getY(), player.getZ(), 90, 0);
        everySecond(test, group);
        waitUntil(test, () -> onRoad(mob) && onRoad(ally), () -> end(place, group));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void robbersHitBackAtABeast(GameTestHelper test) {
        met(test, 21, PasserKind.ROBBERS, (place, group) ->
                fightsBack(place, group, group.members().get(1), group.members().getFirst()));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void pursuersHitBackAtABeast(GameTestHelper test) {
        met(test, 22, PasserKind.CHASE, (place, group) ->
                fightsBack(place, group, group.members().get(1), group.members().get(2)));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void struckRobberBringsTheWholeGangDown(GameTestHelper test) {
        met(test, 23, PasserKind.ROBBERS, (place, group) -> {
            // 无敌的人原版不让当目标。
            place.player().setInvulnerable(false);
            Mob lackey = group.members().get(1);
            punch(place, lackey);
            test.assertTrue(phases(lackey).isEmpty(), "该一伙人一起打的，他自己先动了：" + phases(lackey));
            everySecond(test, group);
            waitUntil(test, () -> CrisisEncounters.current(place.player()).filter(record -> record.hasPending()).isPresent(),
                    () -> {
                        test.assertTrue(group.members().stream().allMatch(mob -> mob.getTarget() == place.player()),
                                "有人没冲他来");
                        end(place, group);
                    });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void lackeyHitsBackWithoutHisLeader(GameTestHelper test) {
        met(test, 24, PasserKind.ROBBERS, (place, group) -> {
            place.player().setInvulnerable(false);
            Mob boss = group.members().getFirst();
            Mob lackey = group.members().get(1);
            boss.hurtServer(test.getLevel(), test.getLevel().damageSources().genericKill(), Float.MAX_VALUE);
            punch(place, lackey);
            test.assertTrue(phases(lackey).equals(List.of(Phase.FIGHTING)) && lackey.getTarget() == place.player(),
                    "头目没了就站着挨打：" + phases(lackey) + "，盯着 " + lackey.getTarget());
            end(place, group);
        });
    }
}
