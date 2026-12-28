package dev.kizuna.meridian.passersby;

import com.mojang.authlib.GameProfile;
import dev.kizuna.backpack3d.api.NpcEquipment;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import dev.kizuna.meridian.technique.fabric.testing.RecordingConnection;
import dev.kizuna.meridian.technique.fabric.testing.TestPlayers;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;

/** 一片载好的远处平地和站在中间的一名玩家；路人由测试自己的调度放出来，不和别的用例抢名额。 */
record PasserPlace(GameTestHelper test, ServerPlayer player, RecordingConnection connection, List<long[]> forced) {
    static final int TIMEOUT = 3600;
    /** 从玩家身边过：野地里的路离他 6–12 格，再让出寻路绕的几格。 */
    static final double PASSING = 18;
    private static final int APART = 22_528;
    private static final int LANE = 512;
    private static final int CHUNKS = 7;
    private static final int NAME = 8;
    private static final int SECOND = 20;
    /** 打到剩这么多就停手，比认栽的线低一点。 */
    private static final float WORN = 0.3F;
    private static final float BLOW = 0.1F;
    private static final Map<UUID, List<Component>> HEARD = new HashMap<>();

    /** Human 每 tick 检查必装的界面通道，缺了就暂停身体；动画库缺了通道会把人断开。 */
    private static final List<Identifier> CHANNELS = List.of(Identifier.parse("meridian:body_view"),
            Identifier.parse("meridian:gathering_response"), Identifier.parse("meridian:opening_response"),
            Identifier.parse("meridian_progression:event"), Identifier.parse("kizuna_players_animation:play"),
            Identifier.parse("kizuna_players_animation:stop"));
    /** 测试连接不在服务端的连接列表里，玩家每 tick 的处理由这里替他调。 */
    private static final List<ServerPlayer> LIVE = new ArrayList<>();
    /** 用过的场地号，各条用例不能重。 */
    private static final Set<Integer> LANES = new HashSet<>();
    /** 每条用例还在等的事；返回真就算等到了。不续排 runAfterDelay：它边遍历边插入会丢回调。 */
    private static final Map<GameTestHelper, List<BooleanSupplier>> WAITING = new HashMap<>();

    static {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            LIVE.removeIf(player -> player.isRemoved() || player.hasDisconnected());
            List.copyOf(LIVE).forEach(ServerPlayer::doTick);
        });
        HumanoidSpeech.SPOKE.register((speaker, player, line) ->
                HEARD.computeIfAbsent(player.getUUID(), id -> new ArrayList<>()).add(line));
    }

    static PasserPlace open(GameTestHelper test, int lane) {
        // 两条用例同一个场地号，先完的会放掉另一条脚下的区块，人半路就没了。
        test.assertTrue(LANES.add(lane), "场地号 " + lane + " 已经有用例在用，换一个");
        ServerLevel level = test.getLevel();
        BlockPos column = test.absolutePos(BlockPos.ZERO).offset(APART, 0, APART + lane * LANE);
        int chunkX = SectionPos.blockToSectionCoord(column.getX());
        int chunkZ = SectionPos.blockToSectionCoord(column.getZ());
        List<long[]> forced = new ArrayList<>();
        for (int dx = -CHUNKS; dx <= CHUNKS; dx++) {
            for (int dz = -CHUNKS; dz <= CHUNKS; dz++) {
                level.getChunk(chunkX + dx, chunkZ + dz);
                if (level.setChunkForced(chunkX + dx, chunkZ + dz, true /* forced */)) {
                    forced.add(new long[] {chunkX + dx, chunkZ + dz});
                }
            }
        }
        UUID id = UUID.randomUUID();
        ServerPlayer player = new ServerPlayer(level.getServer(), level,
                new GameProfile(id, "pass_" + id.toString().substring(0, NAME)), ClientInformation.createDefault());
        RecordingConnection connection = new RecordingConnection(CHANNELS);
        TestPlayers.logIn(player, connection);
        player.setGameMode(GameType.SURVIVAL);
        player.setInvulnerable(true);
        BlockPos ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        player.snapTo(ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5, 0, 0);
        level.getChunkSource().move(player);
        LIVE.add(player);
        WAITING.put(test, new ArrayList<>());
        test.onEachTick(() -> {
            List<BooleanSupplier> waiting = WAITING.getOrDefault(test, List.of());
            for (BooleanSupplier step : List.copyOf(waiting)) {
                // 先摘下再问：里头断言没过会抛出来，留着下一刻又跑一遍，报的就不是头一个错了。
                waiting.remove(step);
                if (!step.getAsBoolean()) {
                    waiting.add(step);
                }
            }
        });
        return new PasserPlace(test, player, connection, forced);
    }

    /** 外圈区块载完、推进实体以后才有地方现身，每 tick 试一次。 */
    void send(PasserSchedule schedule, PasserKind kind, Consumer<PasserGroup> then) {
        send(schedule, () -> schedule.send(player, kind), then);
    }

    /** 同上，放的是登记过、为 event 冲着他来的一拨。 */
    void send(PasserSchedule schedule, String call, String event, Consumer<PasserGroup> then) {
        send(schedule, () -> schedule.send(player, call, event), then);
    }

    private void send(PasserSchedule schedule, Supplier<Optional<PasserGroup>> sending, Consumer<PasserGroup> then) {
        // 用例各用各的调度，挨打、要命的一击这些照模组自己那份一样接上。
        PassersbyMod.attend(schedule);
        PasserGroup[] sent = new PasserGroup[1];
        waitUntil(test, () -> {
            sent[0] = sending.get().orElse(null);
            return sent[0] != null;
        }, () -> then.accept(sent[0]));
    }

    /** 像真客户端一样点一下重生；换上来的人接着走每 tick 的处理，血条要等他走过第一刻才对上身体。 */
    ServerPlayer respawn() {
        player.connection.handleClientCommand(new ServerboundClientCommandPacket(
                ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        ServerPlayer again = player.connection.player;
        test.assertTrue(again != player, "点了重生没换人，血 " + player.getHealth());
        LIVE.add(again);
        return again;
    }

    void close() {
        forced.forEach(chunk -> test.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
        HEARD.remove(player.getUUID());
        LIVE.remove(player);
        WAITING.remove(test);
        connection.disconnectFromClient();
        test.succeed();
    }

    /** 他听到过的话，只记语言键。 */
    List<String> heard() {
        return HEARD.getOrDefault(player.getUUID(), List.of()).stream()
                .map(line -> line.getContents() instanceof TranslatableContents words ? words.getKey() : "").toList();
    }

    /** 聊天栏里发给他的每一行。 */
    List<Component> chat() {
        return connection.packets().stream().filter(ClientboundSystemChatPacket.class::isInstance)
                .map(packet -> ((ClientboundSystemChatPacket) packet).content()).toList();
    }

    /** 等这拨人走到跟前，把玩家挪到他身边。 */
    void meet(PasserGroup group, Consumer<Mob> then) {
        Mob mob = group.members().getFirst();
        near(group, mob, () -> {
            player.snapTo(mob.getX() + 2, mob.getY(), mob.getZ(), 90, 0);
            then.accept(mob);
        });
    }

    /** 等他走到跟前。半路没了就连怎么没的、走的哪种路、最近到过多近一起报。 */
    void near(PasserGroup group, Mob mob, Runnable then) {
        String[] ending = {"没报收场"};
        double[] closest = {Double.MAX_VALUE};
        BlockPos from = mob.blockPosition();
        HumanoidTravels.whenOver(mob.getUUID(), (gone, outcome) -> ending[0] = outcome.name());
        waitUntil(test, () -> {
            closest[0] = Math.min(closest[0], mob.distanceTo(player));
            return mob.isRemoved() || closest[0] <= PASSING;
        }, () -> {
            test.assertFalse(mob.isRemoved(), "人没走到就没了：" + ending[0] + "，走" + group.route().way() + "，从 "
                    + from.toShortString() + " 到 " + mob.blockPosition().toShortString() + "，玩家在 "
                    + player.blockPosition().toShortString() + "，最近 " + closest[0] + " 格");
            then.run();
        });
    }

    static void waitUntil(GameTestHelper test, BooleanSupplier condition, Runnable then) {
        if (condition.getAsBoolean()) {
            then.run();
            return;
        }
        WAITING.get(test).add(() -> {
            if (!condition.getAsBoolean()) {
                return false;
            }
            then.run();
            return true;
        });
    }

    /** 身上正好是带这一件的四件整套甲；{@code chest} 为空就是一件 BS3D 层上的甲都没有。 */
    static void assertSet(GameTestHelper test, Mob mob, String chest) {
        var worn = NpcEquipment.worn(mob).stream()
                .map(piece -> BuiltInRegistries.ITEM.getKey(piece.stack().getItem()).toString()).toList();
        test.assertTrue(chest.isEmpty() ? worn.isEmpty() : worn.size() == 4 && worn.contains(chest),
                mob.getName().getString() + " 该穿「" + chest + "」那一套，实际 " + worn);
    }

    /**
     * 把他打到伤重认栽的份上。类人的血量跟着身体走，直接改会被同步回去，所以隔半秒真打一小下；
     * 伤害落到身上的比例时高时低，每下不超过一成血，免得一下打死。
     */
    static void wear(GameTestHelper test, Mob mob) {
        int[] passed = new int[1];
        WAITING.get(test).add(() -> {
            if (!mob.isAlive() || mob.getHealth() <= mob.getMaxHealth() * WORN) {
                return true;
            }
            if (passed[0]++ % (SECOND / 2) == 0) {
                mob.invulnerableTime = 0;
                mob.hurtServer(test.getLevel(), test.getLevel().damageSources().generic(), mob.getMaxHealth() * BLOW);
            }
            return false;
        });
    }

    static void everySecond(GameTestHelper test, PasserGroup group) {
        // 这里的调度没接进服务端，自己每秒推一下。
        int[] passed = new int[1];
        WAITING.get(test).add(() -> {
            if (!group.over() && passed[0]++ % SECOND == 0) {
                group.tick();
            }
            return group.over();
        });
    }
}
