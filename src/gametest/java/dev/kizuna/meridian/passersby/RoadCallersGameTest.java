package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.LonePasserGameTest.click;
import static dev.kizuna.meridian.passersby.LonePasserGameTest.schedule;
import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.everySecond;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;
import static dev.kizuna.meridian.passersby.PasserPlace.wear;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.passersby.api.RoadCallers;
import dev.kizuna.meridian.passersby.api.RoadCargo;
import dev.kizuna.meridian.passersby.api.RoadPass;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.timeline.fabric.Finds;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;
import dev.kizuna.meridian.timeline.server.Stage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 冲着人来的：放跑的头目带人回来堵一次，打死了就不来；看见货先要货，放下不打，不答就打，死了货归头目。 */
public final class RoadCallersGameTest {
    private static final String KEY = "passer.meridian_passersby.robbers.";
    private static final float DEADLY = 1_000;
    private static final int BLOWS = 40;
    private static final int LANE_BROTHER = 45;
    private static final int LANE_PASS = 47;
    private static final String PAID_UP = "passer.meridian_passersby_gametest.paid_up";
    /** 交过买路钱的。 */
    private static final Set<UUID> PASSING = new HashSet<>();
    private static final Set<UUID> CARRYING = new HashSet<>();
    private static final List<UUID> DROPPED = new ArrayList<>();
    private static final String EVENT = "passersby/" + new UUID(7, 7) + "/spared";
    /** 同一拨还记着的另一件事，日子还远。 */
    private static final String LATER = "test/2/spared";
    private static final long FAR = 1L << 40;
    private static final List<String> CAME = new ArrayList<>();
    /** 玩家、哪一拨、收场、领头的。 */
    private static final List<String> ENDED = new ArrayList<>();

    static {
        RoadPass.register(player -> PASSING.contains(player.getUUID())
                ? Optional.of(Component.translatable(PAID_UP)) : Optional.empty());
        RoadCallers.CAME.register((player, key, event) -> CAME.add(player.getUUID() + key + event));
        RoadCallers.ENDED.register((player, key, event, outcome, leader, where) ->
                ENDED.add(player.getUUID() + key + event + outcome + leader));
        // 测试的货是包里的一块钻石；只有登记过的玩家算带着货，不影响别的用例。
        RoadCargo.register(new RoadCargo.Source() {
            @Override
            public Optional<ItemStack> carried(ServerPlayer player) {
                return CARRYING.contains(player.getUUID()) && slot(player) >= 0
                        ? Optional.of(player.getInventory().getItem(slot(player)).copy()) : Optional.empty();
            }

            @Override
            public Optional<ItemStack> surrender(ServerPlayer player, UUID robber, RoadCargo.Loss how) {
                return Optional.of(player.getInventory().removeItemNoUpdate(slot(player)));
            }

            @Override
            public void dropped(ServerPlayer owner, ItemStack cargo) {
                DROPPED.add(owner.getUUID());
            }
        });
    }

    private static int slot(ServerPlayer player) {
        return player.getInventory().findSlotMatchingItem(new ItemStack(Items.DIAMOND));
    }

    private record Scene(GameTestHelper test, PasserPlace place, PasserSchedule schedule, PasserGroup group) {
        ServerPlayer player() {
            return place.player();
        }

        Mob boss() {
            return group.members().getFirst();
        }

        boolean fighting() {
            return CrisisEncounters.current(player()).filter(record -> record.hasPending()).isPresent();
        }

        boolean bossHasCargo() {
            return MobInventories.open(boss()).snapshot().stream().anyMatch(stack -> stack.is(Items.DIAMOND));
        }

        boolean cargoOnGround() {
            return !player().level().getEntitiesOfClass(ItemEntity.class, boss().getBoundingBox().inflate(8),
                    item -> item.getItem().is(Items.DIAMOND)).isEmpty();
        }

        boolean planned(String event, String cause) {
            return Timeline.planOf(player().level().getServer(), event, cause) != 0;
        }

        void killBoss() {
            for (int blow = 0; blow < BLOWS && boss().isAlive(); blow++) {
                boss().invulnerableTime = 0;
                boss().hurtServer(player().level(), player().level().damageSources().playerAttack(player()), DEADLY);
            }
            test.assertFalse(boss().isAlive(), "头目没打死");
        }

        /** 散场：只报一次，报的是 outcome，领头的是 leader。 */
        void ends(String key, String outcome, UUID leader) {
            RoadCallers.release(player(), key);
            RoadCallers.release(player(), key);
            var told = ENDED.stream().filter(line -> line.startsWith(player().getUUID().toString())).toList();
            test.assertTrue(told.equals(List.of(player().getUUID() + key + EVENT + outcome + leader)), "收场报成 " + told);
        }

        void close() {
            CARRYING.remove(player().getUUID());
            // 用例同时在跑，只放自己这名玩家的，不能整个清空。
            RoadCallers.release(player(), RoadCallers.ROBBER_RETURN);
            RoadCallers.release(player(), RoadCallers.ROBBER_KIN);
            RoadCallers.release(player(), RoadCallers.CARGO_ROBBERS);
            group.dismiss();
            place.close();
        }
    }

    /** 放一拨劫匪；call 为空是平常过路的。等他们喊出 line。 */
    private static void met(GameTestHelper test, int lane, String call, boolean cargo, String line, Consumer<Scene> then) {
        PasserPlace place = PasserPlace.open(test, lane);
        ServerPlayer player = place.player();
        player.getInventory().clearContent();
        if (cargo) {
            player.getInventory().add(new ItemStack(Items.DIAMOND));
            CARRYING.add(player.getUUID());
        }
        PasserSchedule schedule = schedule();
        waitUntil(test, () -> StoryEncounters.online(player).isPresent(), () -> {
            if (!call.isEmpty()) {
                RoadCallers.expect(player, call, EVENT, 0);
                RoadCallers.expect(player, call, LATER, FAR);
            }
            Consumer<PasserGroup> sent = group -> {
                everySecond(test, group);
                waitUntil(test, () -> place.heard().contains(KEY + line), () ->
                        then.accept(new Scene(test, place, schedule, group)));
            };
            if (call.isEmpty()) {
                place.send(schedule, PasserKind.ROBBERS, sent);
            } else {
                place.send(schedule, call, EVENT, sent);
            }
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void theOneWhoGotAwayRemembersUntilHeDies(GameTestHelper test) {
        met(test, 60, "", false, "strike", scene -> waitUntil(test, scene::fighting, () -> {
            wear(test, scene.boss());
            UUID boss = scene.boss().getUUID();
            waitUntil(test, () -> scene.planned(RoadTimeline.RETURN, RoadTimeline.spareCase(boss)), () -> {
                scene.killBoss();
                test.assertFalse(scene.planned(RoadTimeline.RETURN, RoadTimeline.spareCase(boss)), "死了还要回来");
                // 求了饶还杀，喽啰看见了：换他兄弟来。
                test.assertTrue(scene.planned(RoadTimeline.KIN, RoadTimeline.deathCase(boss)), "没人来寻仇");
                scene.close();
            });
        }));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void heComesBackOnceWithMoreMen(GameTestHelper test) {
        met(test, 31, RoadCallers.ROBBER_RETURN, false, "return.hail", scene -> {
            ServerPlayer player = scene.player();
            test.assertTrue(scene.group().members().size() == 5, "只来了 " + scene.group().members().size() + " 个");
            test.assertTrue(RoadCallers.pending(player, RoadCallers.ROBBER_RETURN).equals(Map.of(LATER, FAR))
                    && CAME.contains(player.getUUID() + RoadCallers.ROBBER_RETURN + EVENT), "照了面该只划掉这一件：" + RoadCallers.pending(player, RoadCallers.ROBBER_RETURN));
            test.assertTrue(RoadCallers.claimed(player) && !RoadCallers.claim(player, "helper"), "没占住位子");
            waitUntil(test, scene::fighting, () -> {
                test.assertTrue(scene.place().heard().contains(KEY + "return.strike"), "没提上回：" + scene.place().heard());
                wear(test, scene.boss());
                waitUntil(test, () -> scene.place().heard().contains(KEY + "return.yield") && !scene.fighting()
                        && !scene.group().engages(player), () -> {
                    test.assertTrue(RoadCallers.pending(player, RoadCallers.ROBBER_RETURN).equals(Map.of(LATER, FAR)), "又结了一回仇");
                    scene.ends(RoadCallers.ROBBER_RETURN, RoadCallers.SPARED, new UUID(7, 7));
                    scene.close();
                });
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void sparedTwiceTheyStandAside(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 61);
        ServerPlayer player = place.player();
        PasserSchedule schedule = schedule();
        waitUntil(test, () -> StoryEncounters.online(player).isPresent(), () -> {
            UUID boss = UUID.randomUUID();
            RoadCallers.met(player, RoadCallers.ROBBER_RETURN, RoadTimeline.spareCase(boss), boss);
            RoadCallers.outcome(player, RoadCallers.ROBBER_RETURN, RoadCallers.SPARED, player.blockPosition());
            RoadCallers.release(player, RoadCallers.ROBBER_RETURN);
            waitUntil(test, () -> RoadTimeline.truce(player), () -> place.send(schedule, PasserKind.ROBBERS, group -> {
                everySecond(test, group);
                waitUntil(test, () -> place.heard().contains(KEY + "truce"), () -> {
                    test.assertFalse(group.engages(player) || place.heard().contains(KEY + "hail"), "说了不拦还拦");
                    group.dismiss();
                    place.close();
                });
            }));
        });
    }

    /** 别的仓说放过的，劫匪照它给的话说一句，不拦。 */
    @GameTest(maxTicks = TIMEOUT)
    public void thosePaidUpWalkPast(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, LANE_PASS);
        ServerPlayer player = place.player();
        PASSING.add(player.getUUID());
        PasserSchedule schedule = schedule();
        waitUntil(test, () -> StoryEncounters.online(player).isPresent(), () -> place.send(schedule, PasserKind.ROBBERS, group -> {
            everySecond(test, group);
            waitUntil(test, () -> place.heard().contains(PAID_UP), () -> {
                test.assertFalse(group.engages(player) || place.heard().contains(KEY + "hail"), "说了放过还拦");
                PASSING.remove(player.getUUID());
                group.dismiss();
                place.close();
            });
        }));
    }

    /** 放走来寻仇的兄弟，不算放过那个头目两回：大哥是他杀的，劫匪照拦。 */
    @GameTest(maxTicks = TIMEOUT)
    public void sparingTheBrotherBuysNoTruce(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, LANE_BROTHER);
        ServerPlayer player = place.player();
        waitUntil(test, () -> StoryEncounters.online(player).isPresent(), () -> {
            UUID boss = UUID.randomUUID();
            RoadCallers.met(player, RoadCallers.ROBBER_KIN, RoadTimeline.deathCase(boss), UUID.randomUUID());
            RoadCallers.outcome(player, RoadCallers.ROBBER_KIN, RoadCallers.SPARED, player.blockPosition());
            RoadCallers.release(player, RoadCallers.ROBBER_KIN);
            test.assertTrue(ENDED.stream().anyMatch(line -> line.startsWith(player.getUUID() + RoadCallers.ROBBER_KIN)), "没收场");
            test.assertFalse(Timeline.deedsOf(player.level().getServer(), player.getUUID()).stream()
                    .anyMatch(deed -> deed.getType().equals(RoadTimeline.SPARED_AGAIN)), "放走他兄弟，记成了放过他两回");
            place.close();
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void aDeadChiefLeavesTheRoadQuiet(GameTestHelper test) {
        met(test, 62, "", false, "strike", scene -> waitUntil(test, scene::fighting, () -> {
            ServerPlayer player = scene.player();
            UUID boss = scene.boss().getUUID();
            test.assertFalse(RoadTimeline.quiet(player.level(), player.blockPosition()), "人还没死路就清静了");
            scene.killBoss();
            test.assertFalse(scene.planned(RoadTimeline.KIN, RoadTimeline.deathCase(boss)), "动手当中杀的也来寻仇");
            waitUntil(test, () -> RoadTimeline.quiet(player.level(), player.blockPosition()), () -> {
                scene.group().dismiss();
                scene.place().send(scene.schedule(), PasserKind.STROLLER, group -> {
                    everySecond(test, group);
                    scene.place().meet(group, mob -> {
                        scene.schedule().talk(player, mob);
                        test.assertTrue(scene.place().heard().getLast().endsWith(".quiet_road"), "没说起：" + scene.place().heard());
                        group.dismiss();
                        scene.close();
                    });
                });
            });
        }));
    }

    /** 附近有神兵出世，过几天叫住闲路人，他说的就是这件。单独一批：要拨时间线的世界刻。 */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_passersby_gametest:advance")
    public void aStrollerTellsOfAFoundWeapon(GameTestHelper test) {
        // 传闻管一千格，离别的用例远一点。
        PasserPlace place = PasserPlace.open(test, 90);
        ServerPlayer player = place.player();
        var server = player.level().getServer();
        waitUntil(test, () -> StoryEncounters.online(player).isPresent(), () -> {
            var arm = Identifier.parse("meridian_forge:frost_letter");
            test.assertTrue(Finds.emerged(player, arm, player.blockPosition(), ""), "出世没记上");
            test.assertTrue(RoadTimeline.news(player.level(), player.blockPosition()).isEmpty(), "当天就传开了");
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                    "meridian debug timeline advance 4");
            PasserSchedule schedule = schedule();
            place.send(schedule, PasserKind.STROLLER, group -> {
                everySecond(test, group);
                place.meet(group, mob -> {
                    schedule.talk(player, mob);
                    test.assertTrue(place.heard().getLast().endsWith("find_emerged.meridian_forge.frost_letter"),
                            "没说起：" + place.heard());
                    group.dismiss();
                    place.close();
                });
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void hisBrotherComesForBlood(GameTestHelper test) {
        met(test, 39, RoadCallers.ROBBER_KIN, false, "kin.hail", scene -> {
            test.assertTrue(scene.group().members().size() == 5, "只来了 " + scene.group().members().size() + " 个");
            waitUntil(test, scene::fighting, () -> {
                test.assertTrue(scene.place().heard().contains(KEY + "kin.strike"), "没提他哥：" + scene.place().heard());
                scene.close();
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void theTimelineHandsHimToTheRoad(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 41);
        ServerPlayer player = place.player();
        waitUntil(test, () -> StoryEncounters.online(player).isPresent(), () -> {
            var server = player.level().getServer();
            var plan = Plan.newBuilder().setActor(player.getStringUUID()).setCause(EVENT).build();
            var scene = RoadTimeline.caller(RoadCallers.ROBBER_RETURN);
            test.assertTrue(scene.play(server, player, 1, plan) == Stage.Answer.TAKEN
                    && RoadCallers.pending(player, RoadCallers.ROBBER_RETURN, EVENT).isPresent(), "没交到路上");
            scene.withdraw(server, 1, plan);
            test.assertTrue(RoadCallers.pending(player, RoadCallers.ROBBER_RETURN).isEmpty(), "取消了还要来");
            place.close();
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void handingOverTheCargoBuysPassage(GameTestHelper test) {
        met(test, 32, RoadCallers.CARGO_ROBBERS, true, "cargo.demand", scene -> {
            click(test, scene.place(), KEY + "option.hand_over");
            test.assertTrue(slot(scene.player()) < 0 && scene.bossHasCargo(), "货没到头目手里");
            test.assertTrue(scene.place().heard().contains(KEY + "cargo.taken"), "没说话：" + scene.place().heard());
            var stood = scene.boss().position();
            waitUntil(test, () -> scene.boss().position().distanceTo(stood) > 4, () -> {
                test.assertFalse(scene.fighting() || scene.place().heard().contains(KEY + "strike"), "放下货还动手");
                UUID boss = scene.boss().getUUID();
                scene.killBoss();
                waitUntil(test, scene::cargoOnGround, () -> {
                    test.assertTrue(DROPPED.contains(scene.player().getUUID()), "货落地没告诉");
                    // 拿了货走开又被追上杀掉，以后来的为准。
                    scene.ends(RoadCallers.CARGO_ROBBERS, RoadCallers.SLAIN, boss);
                    scene.close();
                });
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void silenceMeansNo(GameTestHelper test) {
        met(test, 33, "", true, "cargo.demand", scene -> {
            long asked = test.getLevel().getGameTime();
            waitUntil(test, () -> scene.place().heard().contains(KEY + "strike"), () -> {
                long waited = test.getLevel().getGameTime() - asked;
                test.assertTrue(waited >= 180 && waited <= 260, "等了 " + waited + " 刻");
                test.assertTrue(slot(scene.player()) >= 0 && !scene.bossHasCargo(), "没给货却没了");
                scene.close();
            });
        });
    }

    @GameTest(maxTicks = TIMEOUT)
    public void dyingLosesTheCargoToTheBoss(GameTestHelper test) {
        met(test, 34, "", true, "cargo.demand", scene -> {
            click(test, scene.place(), KEY + "option.refuse");
            waitUntil(test, scene::fighting, () -> {
                ServerPlayer player = scene.player();
                player.setInvulnerable(false);
                for (int blow = 0; blow < BLOWS && !player.isDeadOrDying(); blow++) {
                    player.invulnerableTime = 0;
                    player.hurtServer(player.level(), player.level().damageSources().mobAttack(scene.boss()), DEADLY);
                }
                test.assertTrue(player.isDeadOrDying(), "没打死");
                test.assertTrue(scene.bossHasCargo() && slot(player) < 0 && !scene.cargoOnGround(), "货没归头目");
                scene.place().respawn();
                scene.close();
            });
        });
    }
}
