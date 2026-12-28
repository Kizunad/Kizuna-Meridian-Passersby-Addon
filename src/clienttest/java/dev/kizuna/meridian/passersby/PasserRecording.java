package dev.kizuna.meridian.passersby;

import static org.apache.commons.lang3.Validate.isTrue;

import dev.kizuna.meridian.config.TomlFile;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.merchants.api.TravellingStalls;
import dev.kizuna.meridian.passersby.api.RoadCallers;
import dev.kizuna.meridian.passersby.api.RoadCargo;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.PasserRules;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.server.FameRules;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.server.Report;
import dev.kizuna.playeranimation.client.PlayerAnimationClient;
import dev.kizuna.playeranimation.client.PlayerPlayback;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.equine.Mule;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * 路人的真客户端录像：照正式流程放一拨人出来，从看不见的地方走来，玩家点选项，一直拍到他们走开。
 * 每种人一段，劫道的、被追杀的各有谈成和动手两段；每刻从侧面、正面各截一张。
 * 机位是隐形标记盔甲架，存到 ../passer-frames/&lt;段&gt;-&lt;机位&gt;/，侧面那个目录里的 frames.tsv 记世界刻、距离、正在播的剪辑。
 */
public final class PasserRecording implements FabricClientGameTest {
    private static final Path FRAMES = Path.of("../passer-frames");
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int FOV = 60;
    private static final int RENDER_CHUNKS = 8;
    private static final int SECOND = 20;
    private static final int SETTLE = 40;
    /** 每段换一块没人去过的地。 */
    private static final int APART = 640;
    /** 挨着路时往南挪多远、最多试几处；各段沿东西向排开，挪了也碰不上别段。 */
    private static final int ASIDE = 160;
    private static final int SHIFTS = 4;
    private static final int LIMIT = 2400;
    /** 放不出人是场子有毛病，不用等那么久。 */
    private static final int ARRIVAL = 200;
    /** 走开以后再跟拍这么久。 */
    private static final int WALK_OFF = 100;
    /** 搭伴走这么久，够听两句闲话。 */
    private static final int COMPANY = 860;
    /** 挨了打以后跟拍这么久。 */
    private static final int FLIGHT = 140;
    private static final double SMOOTH = 0.12;
    /** 贴身跟拍逃跑的人：离他这么远，人占画面高度约六成。 */
    private static final double CLOSE = 2.75;
    /** 跑起来一刻三成格，照平时那么慢地跟会落下两格多，人就出画了。 */
    private static final double CLOSE_SMOOTH = 0.6;
    private static final double EYE = 1.62;
    /** 走到离玩家这么近才开始录，前面一大段赶路不要。 */
    private static final double ROLLING = 18;
    /** 劫道的在 34 格外停下来掂钱袋，从那以前录起。 */
    private static final double FAR_OFF = 38;
    private static final float WORN = 0.3F;
    private static final int GOOD = 10;
    /** 头一下打这么重（占满血的份数），往后照上一下实际掉的血加减，每下掉一成上下，最重不过 HEAVIEST。 */
    private static final float BLOW = 0.1F;
    private static final float HEAVIEST = 0.4F;
    /** 离他超过这么远就够不着，追上去。 */
    private static final double REACH = 4;
    private static final String ROOT = "passer.meridian_passersby.";
    private static final Identifier CLOTH = Identifier.parse("meridian_medical:cloth_strip");
    /** 只拍名字里带这几段之一的，逗号隔开；空着全拍。 */
    private static final List<String> ONLY = List.of(System.getProperty("meridian.passersby.take", "").split(","));

    private static final List<Component> CHAT = new ArrayList<>();
    private static final List<String> FAULTS = new ArrayList<>();

    private enum Shot { SIDE, FRONT }

    static {
        // 录像里的货就是包里的钻石，别的段不发钻石。
        RoadCargo.register(new RoadCargo.Source() {
            @Override
            public Optional<ItemStack> carried(ServerPlayer player) {
                int slot = player.getInventory().findSlotMatchingItem(new ItemStack(Items.DIAMOND));
                return slot < 0 ? Optional.empty() : Optional.of(player.getInventory().getItem(slot).copy());
            }

            @Override
            public Optional<ItemStack> surrender(ServerPlayer player, UUID robber, RoadCargo.Loss how) {
                return Optional.of(player.getInventory().removeItemNoUpdate(
                        player.getInventory().findSlotMatchingItem(new ItemStack(Items.DIAMOND))));
            }

            @Override
            public void dropped(ServerPlayer owner, ItemStack cargo) { }
        });
    }

    private PasserSchedule schedule;
    private PasserSchedule guilty;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (HitWordsRecording.only()) {
            return;
        }
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> CHAT.add(message));
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            prepare(context, host);
            int slot = 1;
            slot = film(new Take(context, host, "scrap_buyer", slot), PasserKind.SCRAP_BUYER, schedule, this::scrap,
                    "idle_passer_scrap_carry", "gesture_passer_scrap_set_down", "idle_passer_scrap",
                    "gesture_passer_scrap_appraise", "gesture_passer_scrap_haggle", "gesture_passer_scrap_shoulder");
            slot = film(new Take(context, host, "wounded", slot), PasserKind.WOUNDED, schedule, this::wounded,
                    "idle_passer_wounded_limp", "idle_passer_wounded_brace", "gesture_passer_wounded_reach",
                    "gesture_passer_wounded_dress", "gesture_passer_wounded_thanks");
            slot = film(new Take(context, host, "robbers-fight", slot).from(FAR_OFF), PasserKind.ROBBERS, schedule, this::brawl,
                    "gesture_passer_robber_weigh", "gesture_passer_robber_block", "gesture_passer_lackey_jeer", "gesture_passer_lackey_limp_off");
            slot = film(new Take(context, host, "chase-protect", slot), PasserKind.CHASE, schedule, this::protect,
                    "idle_passer_runaway", "gesture_passer_runaway_clutch", "idle_passer_runaway_hide",
                    "gesture_passer_chaser_demand", "gesture_passer_chaser_stand_down");
            slot = film(new Take(context, host, "chase-hand", slot), PasserKind.CHASE, guilty, this::hand,
                    "gesture_passer_runaway_clutch", "gesture_passer_chaser_stand_down");
            slot = film(new Take(context, host, "struck-stroller", slot).close(), PasserKind.STROLLER, schedule, this::struckOnce,
                    "gesture_react_panic");
            slot = film(new Take(context, host, "struck-wounded", slot).close(), PasserKind.WOUNDED, schedule, this::struckOnce,
                    "gesture_react_panic");
            slot = film(new Take(context, host, "struck-scrap", slot), PasserKind.SCRAP_BUYER, schedule, this::struckTwice,
                    "gesture_react_guard_plead");
            slot = film(new Take(context, host, "struck-runaway", slot), PasserKind.CHASE, schedule, this::struckRunaway,
                    "gesture_react_panic");
            slot = film(new Take(context, host, "struck-chaser", slot), PasserKind.CHASE, guilty, this::struckChaser);
            slot = film(new Take(context, host, "convoy-trade", slot).from(FAR_OFF), PasserKind.CONVOY, schedule, this::trade,
                    "idle_passer_convoy_lead", "idle_passer_convoy_rest", "gesture_passer_convoy_show");
            slot = film(new Take(context, host, "convoy-walk", slot), PasserKind.CONVOY, schedule, this::walkTogether,
                    "idle_passer_convoy_lead", "idle_passer_convoy_rest");
            slot = film(new Take(context, host, "convoy-struck", slot), PasserKind.CONVOY, schedule, this::struckMule);
            slot = film(new Take(context, host, "robbers-return", slot).calling(RoadCallers.ROBBER_RETURN), PasserKind.ROBBERS,
                    schedule, this::brawl, "gesture_passer_robber_block", "gesture_passer_lackey_limp_off");
            slot = film(new Take(context, host, "robbers-cargo", slot).calling(RoadCallers.CARGO_ROBBERS), PasserKind.ROBBERS,
                    schedule, this::handOver);
            slot = film(new Take(context, host, "robbers-kin", slot).calling(RoadCallers.ROBBER_KIN), PasserKind.ROBBERS,
                    schedule, this::brawl, "gesture_passer_robber_block", "gesture_passer_lackey_limp_off");
            slot = film(new Take(context, host, "robbers-truce", slot).after(RoadTimeline.SPARED_AGAIN, RoadTimeline::truce),
                    PasserKind.ROBBERS, schedule, this::letThrough);
            slot = film(new Take(context, host, "quiet-road", slot).after(RoadTimeline.SLAIN,
                    player -> RoadTimeline.quiet(player.level(), player.blockPosition())), PasserKind.STROLLER, schedule, this::news);
            // 名气一涨就一直在，放在最后拍。
            host.runOnServer(server -> makeName(player(server)));
            slot = film(new Take(context, host, "robbers-fame", slot), PasserKind.ROBBERS, schedule, this::renowned,
                    "gesture_passer_robber_wave");
            // 一段有毛病不白费后面几段，拍完一起报。
            isTrue(FAULTS.isEmpty(), "录像有毛病：%s", String.join("；", FAULTS));
            Files.writeString(Path.of("../passersby-client-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static int film(Take take, PasserKind kind, PasserSchedule schedule, Consumer<Take> script, String... expected) {
        if (ONLY.stream().anyMatch(take.name::contains)) {
            take.film(kind, schedule, script, expected);
        }
        return take.slot + 1;
    }

    private void prepare(ClientGameTestContext context, TestServerContext host) {
        host.runOnServer(server -> {
            schedule = schedule("1.0");
            guilty = schedule("0.0");
            server.setDifficulty(Difficulty.NORMAL, true /* forced */);
            var level = server.overworld();
            level.getGameRules().set(GameRules.SPAWN_MONSTERS, false /* value */, server);
            var enemies = new ArrayList<Entity>();
            level.getAllEntities().forEach(entity -> {
                if (entity instanceof Enemy) {
                    enemies.add(entity);
                }
            });
            enemies.forEach(Entity::discard);
        });
        for (String command : List.of("time set noon", "weather clear", "gamerule advance_time false",
                "gamemode survival @a", "effect give @a resistance infinite 255 true",
                "effect give @a saturation infinite 255 true")) {
            host.runCommand(command);
        }
        context.runOnClient(client -> {
            client.options.fov().set(FOV);
            // 路人在 48 格外现身，视距要盖住那一圈，服务端才把区块载进来。
            client.options.renderDistance().set(RENDER_CHUNKS);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        context.waitTicks(SETTLE * 2);
    }

    /** 录像自己的调度，不排日程，只放指定的那拨。 */
    private static PasserSchedule schedule(String innocent) {
        var schedule = new PasserSchedule(PasserSettings.parse(TomlFile.resource(PasserSettings.class,
                PasserSettings.DEFAULT_RESOURCE).replaceFirst("(?m)^innocent_share = .*$", "innocent_share = " + innocent)));
        PassersbyMod.attend(schedule);
        return schedule;
    }

    // ---- 剧本 ----

    private void scrap(Take take) {
        take.give(new ItemStack(Items.IRON_SWORD));
        take.give(new ItemStack(Items.IRON_CHESTPLATE));
        take.near(8);
        take.talk();
        take.idle(80);
        take.click("scrap_buyer.option.sell");
        take.idle(120);
        take.click("scrap_buyer.option.take");
        take.idle(40);
        take.click("scrap_buyer.option.leave");
        take.walkOff();
    }

    private void wounded(Take take) {
        take.give(new ItemStack(item(CLOTH)));
        take.near(8);
        take.talk();
        take.idle(90);
        take.click("wounded.option.tend");
        take.walkOff();
    }

    private void brawl(Take take) {
        take.until("没动手", server -> CrisisEncounters.current(player(server))
                .filter(record -> record.hasPending()).isPresent());
        take.idle(60);
        take.wear(0);
        take.walkOff();
    }

    /** 叫住商人看一样货，再告辞，拍他们牵着骡子走远。 */
    private void trade(Take take) {
        take.near(8);
        take.talk(1);
        take.idle(110);
        take.click("convoy.option.goods");
        take.idle(120);
        host(take, server -> TravellingStalls.close(player(server), take.group.members().get(1)));
        take.walkOff();
        take.idle(WALK_OFF);
    }

    /** 搭伴走一段：玩家跟在商人边上，听他们说两句。 */
    private void walkTogether(Take take) {
        take.near(8);
        take.talk(1);
        take.idle(60);
        take.click("convoy.option.join");
        take.focus = 1;
        for (int tick = 0; tick < COMPANY; tick++) {
            host(take, server -> {
                var merchant = take.group.members().get(1);
                var player = player(server);
                if (player.distanceTo(merchant) > REACH) {
                    Vec3 beside = merchant.position().add(merchant.getForward().horizontal().normalize().yRot((float) (Math.PI / 2)).scale(2));
                    player.teleportTo(server.overworld(), beside.x, merchant.getY(), beside.z, Set.of(), merchant.getYRot(), 0F, false);
                }
            });
            take.frame();
        }
    }

    /** 打了骡子一下，两名镖师都过来。 */
    private void struckMule(Take take) {
        take.near(8);
        take.idle(20);
        host(take, server -> {
            var player = player(server);
            var mule = server.overworld().getEntitiesOfClass(Mule.class, player.getBoundingBox().inflate(16), take.group::has).getFirst();
            player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
            mule.hurtServer(server.overworld(), server.overworld().damageSources().playerAttack(player), 1);
        });
        take.idle(FLIGHT);
    }

    /** 带着货碰上劫匪：听他们要货，放下，看他们走。 */
    private void handOver(Take take) {
        take.give(new ItemStack(Items.DIAMOND));
        take.offered("robbers.option.hand_over");
        take.idle(80);
        take.click("robbers.option.hand_over");
        take.walkOff();
    }

    /** 放过两回的那一带：他们认出人来，不拦。 */
    private void letThrough(Take take) {
        take.near(8);
        take.idle(WALK_OFF * 2);
        host(take, server -> isTrue(!take.group.engages(player(server)), "说了不拦还拦"));
    }

    /** 头目刚死的那段路：叫住闲路人，听他说起。 */
    private void news(Take take) {
        take.near(8);
        take.talk();
        take.idle(WALK_OFF);
        take.walkOff();
    }

    private static void host(Take take, Consumer<MinecraftServer> act) {
        take.host.runOnServer(act::accept);
    }

    private void renowned(Take take) {
        take.until("没挥手放行", server -> take.seen.contains("gesture_passer_robber_wave"));
        take.idle(WALK_OFF);
    }

    /** 记善事记到「声名在外」，劫道的就认得他。 */
    private static void makeName(ServerPlayer player) {
        for (int deed = 0; StoryEncounters.renown(player) < FameRules.Tier.FAMED.floor; deed++) {
            isTrue(StoryEncounters.book(player, new StoryEncounters.Deed("passerby/film/" + deed, "robbers_beaten",
                    GOOD, "passerby.robbers_beaten", "")), "名气记不上");
        }
    }

    private void protect(Take take) {
        take.offered("chase.option.protect");
        take.idle(60);
        take.click("chase.option.protect");
        take.offered("chase.option.fight");
        take.idle(60);
        take.click("chase.option.fight");
        take.idle(60);
        take.wear(1);
        take.walkOff();
    }

    private void hand(Take take) {
        take.offered("chase.option.hand");
        take.idle(60);
        take.click("chase.option.hand");
        take.walkOff();
    }

    /** 叫住了打一下：惊一下，喊着跑远。 */
    private void struckOnce(Take take) {
        take.near(8);
        take.talk();
        take.idle(40);
        take.hit(0);
        take.idle(FLIGHT);
    }

    /** 收旧货的：落了担挨一下，护着求；再挨一下，扔下担子跑。 */
    private void struckTwice(Take take) {
        take.near(8);
        take.talk();
        take.idle(80);
        take.hit(0);
        take.idle(60);
        take.hit(0);
        take.idle(FLIGHT);
    }

    private void struckRunaway(Take take) {
        take.offered("chase.option.protect");
        take.idle(40);
        take.hit(0);
        take.idle(FLIGHT);
    }

    /** 人已经交出去了，再去打追的人：他回身还手，同伙也上。 */
    private void struckChaser(Take take) {
        take.offered("chase.option.hand");
        take.click("chase.option.hand");
        take.until("没散场", server -> !take.group.engages(player(server)));
        take.idle(WALK_OFF);
        take.focus = 1;
        take.hit(1);
        take.idle(FLIGHT);
    }

    private static Item item(Identifier id) {
        return BuiltInRegistries.ITEM.getOptional(id).orElseThrow(() -> new IllegalStateException("没有这样东西：" + id));
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    // ---- 一段录像 ----

    /** 一个机位：存哪儿，镜头这会儿在哪、看哪。 */
    private static final class Eye {
        private final Path directory;
        private Vec3 at;
        private Vec3 aim;

        private Eye(Path directory) {
            this.directory = directory;
        }
    }

    private static final class Take {
        private final ClientGameTestContext context;
        private final TestServerContext host;
        private final String name;
        private final int slot;
        private final List<String> rows = new ArrayList<>();
        private final Set<String> seen = new HashSet<>();
        private final Map<Shot, Eye> eyes = new EnumMap<>(Shot.class);
        private Path rowsAt;
        private PasserGroup group;
        private List<Integer> cast = List.of();
        private int camera = -1;
        private int passed;
        /** 镜头跟着哪一个，按 cast 的次序。 */
        private int focus;
        private boolean rolling;
        private double rollAt = ROLLING;
        private boolean close;
        /** 开拍以前先记一笔这样的事迹，等路上变成那样。 */
        private String deed = "";
        private Predicate<ServerPlayer> changed;
        /** 冲着人来的哪一拨；空着是平常过路的。 */
        private String call = "";

        Take(ClientGameTestContext context, TestServerContext host, String name, int slot) {
            this.context = context;
            this.host = host;
            this.name = name;
            this.slot = slot;
        }

        /** 走到离玩家这么近就开录。 */
        Take from(double distance) {
            rollAt = distance;
            return this;
        }

        /** 镜头贴着人拍，正面那个机位跑在他前头。 */
        Take close() {
            close = true;
            return this;
        }

        Take calling(String key) {
            call = key;
            return this;
        }

        Take after(String type, Predicate<ServerPlayer> then) {
            deed = type;
            changed = then;
            return this;
        }

        void film(PasserKind kind, PasserSchedule schedule, Consumer<Take> script, String... expected) {
            try {
                for (Shot shot : Shot.values()) {
                    var directory = Files.createDirectories(FRAMES.resolve(name + "-" + shot.name().toLowerCase(Locale.ROOT)));
                    try (var stale = Files.list(directory)) {
                        for (Path old : stale.toList()) {
                            Files.delete(old);
                        }
                    }
                    eyes.put(shot, new Eye(directory));
                }
                rowsAt = eyes.get(Shot.SIDE).directory.resolve("frames.tsv");
                place();
                CHAT.clear();
                if (!deed.isEmpty()) {
                    host.runOnServer(server -> {
                        var player = player(server);
                        isTrue(Timeline.record(server, Report.of("passersby/recording/" + name, deed, player.getStringUUID(), "",
                                Timeline.place(player.level(), player.blockPosition(), ""))), "事迹没记上");
                    });
                    until("路上没变样", server -> changed.test(player(server)));
                }
                until("没人来", ARRIVAL, server -> {
                    group = (call.isEmpty() ? schedule.send(player(server), kind) : schedule.send(player(server), call, "recording/" + call)).orElse(null);
                    return group != null;
                });
                cast = host.computeOnServer(server -> group.members().stream().map(Entity::getId).toList());
                until("没走过来", LIMIT, server -> nearest(server) <= rollAt);
                rolling = true;
                script.accept(this);
                var missing = Arrays.stream(expected).filter(clip -> !seen.contains(clip)).toList();
                if (!missing.isEmpty()) {
                    FAULTS.add(name + " 没播 " + missing);
                }
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            } catch (RuntimeException failure) {
                FAULTS.add(name + "：" + failure);
            } finally {
                try {
                    Files.writeString(rowsAt, "frame\tworld_tick\tdistance\tentity:clip@seconds/weight\n"
                            + String.join("\n", rows) + "\n");
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
                host.runOnServer(server -> {
                    if (group != null) {
                        group.dismiss();
                    }
                    // 散了的一拨平时由调度每秒清，录像不走那一趟；不清就占着名额，后面几段放不出人。
                    schedule.clear();
                    player(server).getInventory().clearContent();
                    var stand = server.overworld().getEntity(camera);
                    if (stand != null) {
                        stand.discard();
                    }
                });
                context.runOnClient(client -> client.setCameraEntity(client.player));
            }
        }

        private void stand(int x, int z) {
            host.runOnServer(server -> {
                var level = server.overworld();
                // 先生成区块，没加载的区块读高度图只得到世界底。
                level.getChunk(x >> 4, z >> 4);
                var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
                player(server).teleportTo(level, x + 0.5, ground.getY(), z + 0.5, Set.of(), 180F, 0F, false /* resetCamera */);
            });
        }

        private void place() {
            // 站到路边、驿站旁，来人就只走那条路，两头都露着就没人来。路要等区块生成了才知道，挨着路就挪一挪。
            for (int shift = 0; shift < SHIFTS; shift++) {
                stand(APART * slot, ASIDE * shift);
                context.waitTicks(SETTLE * 2);
                if (host.computeOnServer(server -> PasserRoute.way(player(server)) == PasserRules.Way.WILD)) {
                    break;
                }
            }
            String tag = "passer_camera_" + slot;
            // 盔甲架的标记位只能靠 NBT 设。
            host.runOnServer(server -> {
                var player = player(server);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                        String.format(Locale.ROOT, "summon armor_stand %.2f %.2f %.2f {Marker:1b,Invisible:1b,NoGravity:1b,"
                                + "Silent:1b,Tags:[\"%s\"]}", player.getX() + 4, player.getY() + EYE, player.getZ(), tag));
            });
            camera = host.computeOnServer(server -> {
                for (var entity : server.overworld().getAllEntities()) {
                    if (entity.entityTags().contains(tag)) {
                        return entity.getId();
                    }
                }
                throw new IllegalStateException("机位没立起来");
            });
            context.waitTicks(2);
            context.runOnClient(client -> client.setCameraEntity(client.level.getEntity(camera)));
        }

        void give(ItemStack stack) {
            host.runOnServer(server -> player(server).getInventory().add(stack));
        }

        void idle(int ticks) {
            for (int tick = 0; tick < ticks; tick++) {
                frame();
            }
        }

        private double nearest(MinecraftServer server) {
            return group.members().stream().mapToDouble(mob -> mob.distanceTo(player(server))).min().orElse(0);
        }

        /** 等他从旁边过，玩家迎上去站到跟前；离得最近的时候停得最自然。 */
        void near(double within) {
            until("没从旁边过", server -> {
                isTrue(!group.members().isEmpty(), "%s：人走远了也没近到 %s 格", name, within + 6);
                var mob = group.members().getFirst();
                var player = player(server);
                if (mob.distanceTo(player) > within + 6) {
                    return false;
                }
                player.teleportTo(server.overworld(), mob.getX() + 2, mob.getY(), mob.getZ() - 1, Set.of(), 90F, 0F, false);
                return true;
            });
            idle(SECOND);
        }

        void talk() {
            talk(0);
        }

        void talk(int member) {
            host.runOnServer(server -> group.talk(player(server), group.members().get(member)));
            frame();
        }

        /** 等聊天栏里出来这个选项。 */
        void offered(String key) {
            until("没给出选项 " + key, server -> button(key) != null);
        }

        private static ClickEvent.Custom button(String key) {
            for (Component row : List.copyOf(CHAT).reversed()) {
                for (Component part : row.toFlatList()) {
                    if (part.getStyle().getClickEvent() instanceof ClickEvent.Custom click
                            && part.getString().contains(Component.translatable(ROOT + key).getString())) {
                        return click;
                    }
                }
            }
            return null;
        }

        void click(String key) {
            offered(key);
            var click = button(key);
            CHAT.clear();
            context.runOnClient(client -> client.getConnection().send(
                    new ServerboundCustomClickActionPacket(click.id(), click.payload())));
            frame();
        }

        /** 走到他跟前打一下。 */
        void hit(int member) {
            host.runOnServer(server -> {
                Mob mob = group.members().get(member);
                var player = player(server);
                if (mob.distanceTo(player) > REACH / 2) {
                    player.teleportTo(server.overworld(), mob.getX() + 1.6, mob.getY(), mob.getZ(), Set.of(), 90F, 0F, false);
                }
                player.swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                mob.invulnerableTime = 0;
                mob.hurtServer(server.overworld(), server.overworld().damageSources().playerAttack(player), 1);
            });
            frame();
        }

        /** 把领头的打到伤重认栽。类人的血量跟着身体走，只能真打；一秒一下，两下之间红光退得掉，看得清还手。 */
        void wear(int leader) {
            focus = leader;
            float[] blow = {BLOW, Float.NaN};
            until("没打到认栽", server -> {
                if (group.members().size() <= leader) {
                    return true;
                }
                Mob mob = group.members().get(leader);
                if (!mob.isAlive() || mob.getHealth() <= mob.getMaxHealth() * WORN) {
                    return true;
                }
                if (passed % SECOND == 0) {
                    chase(player(server), mob, group.members().getFirst());
                    player(server).swing(InteractionHand.MAIN_HAND, true /* updateSelf */);
                    mob.invulnerableTime = 0;
                    float share = mob.getHealth() / mob.getMaxHealth();
                    if (blow[1] - share < BLOW / 2) {
                        blow[0] = Math.min(HEAVIEST, blow[0] * 2);
                    } else if (blow[1] - share > BLOW) {
                        blow[0] /= 2;
                    }
                    blow[1] = share;
                    mob.hurtServer(server.overworld(), server.overworld().damageSources().generic(),
                            mob.getMaxHealth() * blow[0]);
                }
                return false;
            });
        }

        /**
         * 伤重了会跳开去调息；真玩家会追上去打，站着不动他就一直在远处歇着。
         * 护着人的时候绕到外侧去打：他总是背着玩家跳，这样就往回跳，不会一路打到百来格外、把护着的人丢在镜头外。
         */
        private static void chase(ServerPlayer player, Mob mob, Mob guarded) {
            if (!mob.onGround() || mob.distanceTo(player) <= REACH) {
                return;
            }
            Vec3 from = guarded == mob ? player.position().subtract(mob.position()) : mob.position().subtract(guarded.position());
            Vec3 side = from.horizontalDistance() < 1.0E-3 ? new Vec3(0, 0, 1) : from.horizontal().normalize();
            Vec3 beside = mob.position().add(side.scale(REACH / 2));
            float yaw = (float) Math.toDegrees(Math.atan2(side.x, -side.z));
            player.teleportTo((ServerLevel) mob.level(), beside.x, mob.getY(), beside.z, Set.of(), yaw, 0F, false /* resetCamera */);
        }

        /** 等谈完、打完，再跟拍他们走开一段。 */
        void walkOff() {
            until("没散场", server -> !group.engages(player(server)));
            focus = 0;
            idle(WALK_OFF);
        }

        void until(String failure, Predicate<MinecraftServer> done) {
            until(failure, LIMIT, done);
        }

        void until(String failure, int limit, Predicate<MinecraftServer> done) {
            for (int tick = 0; tick < limit; tick++) {
                if (host.computeOnServer(done::test)) {
                    return;
                }
                frame();
            }
            throw new IllegalStateException(name + "：" + failure);
        }

        private void frame() {
            context.waitTick();
            // 录像的调度没接进服务端的每秒一次，自己推。
            if (group != null && passed++ % SECOND == 0) {
                host.runOnServer(server -> {
                    if (!group.over()) {
                        group.tick();
                    }
                });
            }
            if (!rolling) {
                return;
            }
            double[] state = host.computeOnServer(server -> new double[] {server.overworld().getGameTime(), nearest(server)});
            String file = String.format(Locale.ROOT, "frame-%05d.png", rows.size());
            String playing = context.computeOnClient(client -> {
                eyes.forEach((shot, eye) -> {
                    aim(client, shot, eye);
                    ClientFrames.capture(client, eye.directory.resolve(file), WIDTH, HEIGHT);
                });
                return clips();
            });
            rows.add(String.format(Locale.ROOT, "%d\t%d\t%.2f\t%s", rows.size(), (long) state[0], state[1], playing));
        }

        private String clips() {
            var out = new ArrayList<String>();
            double now = PlayerPlayback.now(1);
            for (int actor : cast) {
                var playback = PlayerAnimationClient.PLAYBACK.entity(actor);
                if (playback != null) {
                    for (var clip : playback.active(now)) {
                        seen.add(clip.entry().id());
                        out.add(String.format(Locale.ROOT, "%d:%s@%.3f/%.3f", actor, clip.entry().id(), clip.time(), clip.weight()));
                    }
                }
            }
            return String.join(" ", out);
        }

        /** 侧面：站在来人和玩家连线的一边；正面：玩家肩后。人多就往后退，把一伙人都框进来。 */
        private void aim(Minecraft client, Shot shot, Eye eye) {
            var stand = client.level.getEntity(camera);
            var player = client.player;
            if (stand == null || player == null) {
                return;
            }
            var mobs = cast.stream().map(client.level::getEntity).filter(entity -> entity != null && entity.isAlive()).toList();
            Vec3 me = player.position();
            if (mobs.isEmpty()) {
                return;
            }
            var followed = client.level.getEntity(cast.get(focus));
            Vec3 lead = (followed != null && followed.isAlive() ? followed : mobs.getFirst()).position();
            // 只框离领头的近的几个，追的人还远着就先不管。
            var nearby = mobs.stream().map(Entity::position).filter(at -> at.distanceTo(lead) < 8).toList();
            Vec3 them = nearby.stream().reduce(Vec3.ZERO, Vec3::add).scale(1.0 / nearby.size());
            double spread = nearby.stream().mapToDouble(at -> at.distanceTo(them)).max().orElse(0);
            Vec3 line = new Vec3(them.x - me.x, 0, them.z - me.z);
            Vec3 along = line.length() < 1.0E-3 ? new Vec3(0, 0, -1) : line.normalize();
            Vec3 across = new Vec3(-along.z, 0, along.x);
            double back = 4.4 + spread * 1.5;
            Vec3 wantAt = shot == Shot.SIDE
                    ? them.add(across.scale(back)).subtract(along.scale(0.8)).add(0, 1.5, 0)
                    : them.subtract(along.scale(back)).add(across.scale(-0.9)).add(0, 1.7, 0);
            // 头顶留出说话气泡的地方。
            Vec3 wantAim = them.add(0, 1.3, 0);
            if (close) {
                Vec3 beside = shot == Shot.SIDE ? across : along.add(across.scale(0.35)).normalize();
                wantAt = them.add(beside.scale(CLOSE)).add(0, 1.2, 0);
                wantAim = them.add(0, 1.0, 0);
            }
            double smooth = close ? CLOSE_SMOOTH : SMOOTH;
            eye.at = eye.at == null ? wantAt : eye.at.add(wantAt.subtract(eye.at).scale(smooth));
            eye.aim = eye.aim == null ? wantAim : eye.aim.add(wantAim.subtract(eye.aim).scale(smooth));
            Vec3 view = eye.aim.subtract(eye.at);
            float yaw = (float) Math.toDegrees(Math.atan2(-view.x, view.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(view.y, view.horizontalDistance()));
            stand.snapTo(eye.at.x, eye.at.y - stand.getEyeHeight(), eye.at.z, yaw, pitch);
            stand.xo = stand.getX();
            stand.yo = stand.getY();
            stand.zo = stand.getZ();
            stand.xOld = stand.getX();
            stand.yOld = stand.getY();
            stand.zOld = stand.getZ();
            // 生物的视角取头的朝向，不是身子的。
            stand.setYHeadRot(yaw);
            if (stand instanceof LivingEntity living) {
                living.yHeadRotO = yaw;
            }
            stand.yRotO = yaw;
            stand.xRotO = Mth.clamp(pitch, -90, 90);
            player.lookAt(Anchor.EYES, mobs.getFirst().getEyePosition());
        }
    }
}
