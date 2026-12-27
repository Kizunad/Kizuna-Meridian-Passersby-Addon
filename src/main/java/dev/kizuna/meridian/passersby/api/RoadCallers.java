package dev.kizuna.meridian.passersby.api;

import dev.kizuna.meridian.passersby.PasserRecord;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 冲着某名玩家来的人共用的排期：结了仇的劫匪、欠他人情赶来搭手的、别的仓派来劫货的，都从这里来，一名玩家身边同一时刻最多一拨。
 * 一笔账由「哪一拨」（key，管到点怎么演）加「为哪一件事」（event，各仓自定、稳定不变的编号）认定，同一拨可以为几件事各记一笔，一次来一笔。
 * 时间一律是玩家自己的在线刻。只在服务端主线程调。
 */
public final class RoadCallers {
    /** 放跑的劫匪头目回来堵人。 */
    public static final String ROBBER_RETURN = "robber_return";
    /** 求了饶还被杀的那个头目，他兄弟来寻仇。 */
    public static final String ROBBER_KIN = "robber_kin";
    /** 冲着玩家带的货来的劫匪；什么时候来由托货的那个仓 {@link #expect}，过了路段 {@link #forget}。 */
    public static final String CARGO_ROBBERS = "cargo_robbers";

    /** 到点放谁来。 */
    @FunctionalInterface
    public interface Scene {
        /** event 是为哪一件事来的，和 {@link #expect} 时记的一样。 */
        PasserGroup come(ServerLevel level, PasserRoute route, ServerPlayer player, String event);

        /** 这一拨几个人，占全服路人的名额。 */
        default int bodies() {
            return 1;
        }

        /** 算不算一次危险事：算的话玩家进世界头几日不来，来过以后平常的危险事顺延。 */
        default boolean dangerous() {
            return false;
        }
    }

    /** 这一拨真的和玩家照了面，账已经划掉。 */
    @FunctionalInterface
    public interface Came {
        void came(ServerPlayer player, String key, String event);
    }

    public static final Event<Came> CAME = EventFactory.createArrayBacked(Came.class, listeners -> (player, key, event) -> {
        for (Came listener : listeners) {
            listener.came(player, key, event);
        }
    });

    /** 收场：认输，被放走。 */
    public static final String SPARED = "spared";
    /** 收场：领头的死在这名玩家手里。 */
    public static final String SLAIN = "slain";
    /** 收场：领头的死了，不是这名玩家杀的。 */
    public static final String FELL = "fell";
    /** 收场：玩家被打倒。 */
    public static final String LOST = "lost";
    /** 收场：玩家给了东西了事。 */
    public static final String PAID = "paid";
    /** 收场：认出玩家的名头，自己退了。 */
    public static final String AWED = "awed";
    /** 收场：没有结果，走散了。戏里没说结果的都算这个。 */
    public static final String LEFT = "left";

    /** 照过面的这一拨散场了，恰好发一次；leader 是领头的那个人，where 是定下结果的地方。玩家这时可能已经下线。 */
    @FunctionalInterface
    public interface Ended {
        void ended(ServerPlayer player, String key, String event, String outcome, UUID leader, BlockPos where);
    }

    public static final Event<Ended> ENDED = EventFactory.createArrayBacked(Ended.class,
            listeners -> (player, key, event, outcome, leader, where) -> {
                for (Ended listener : listeners) {
                    listener.ended(player, key, event, outcome, leader, where);
                }
            });

    /** 照过面、还没散场的一拨。 */
    private record Meeting(ServerPlayer player, String key, String event, UUID leader, String outcome, BlockPos where) {
        void end() {
            // 打的时候死过一回的话，手里这份已经不是他现在的身体。
            ServerPlayer now = player.level().getServer().getPlayerList().getPlayer(player.getUUID());
            ENDED.invoker().ended(now == null ? player : now, key, event, outcome, leader, where);
        }
    }

    private static final Map<UUID, Meeting> MEETINGS = new HashMap<>();
    private static final Map<String, Scene> SCENES = new HashMap<>();
    /** 玩家 → 此刻占着位子的那一拨。 */
    private static final Map<UUID, String> CLAIMS = new HashMap<>();

    private RoadCallers() { }

    /** 登记 key 到点放谁来；只在模组初始化时登记，撞键直接失败。 */
    public static void define(String key, Scene scene) {
        if (SCENES.putIfAbsent(key, scene) != null) {
            throw new IllegalStateException("来人撞键：" + key);
        }
    }

    public static Optional<Scene> scene(String key) {
        return Optional.ofNullable(SCENES.get(key));
    }

    /** 记一笔：到了 earliest 以后，这一拨在路上合适的时候来。同一拨为同一件事只有一笔，再记就改日子。 */
    public static void expect(ServerPlayer player, String key, String event, long earliest) {
        if (!SCENES.containsKey(key)) {
            throw new IllegalArgumentException("没登记的来人：" + key);
        }
        if (event.isEmpty()) {
            throw new IllegalArgumentException("来人没说为哪一件事：" + key);
        }
        PasserRecord.of(player).orElseGet(() -> new PasserRecord(earliest, Optional.empty(), Map.of()))
                .expecting(key, event, earliest).save(player);
    }

    /** 为这件事的那一拨不来了。 */
    public static void forget(ServerPlayer player, String key, String event) {
        PasserRecord.of(player).filter(record -> record.callers().getOrDefault(key, Map.of()).containsKey(event))
                .ifPresent(record -> record.forgetting(key, event).save(player));
    }

    /** 为这件事的那一拨还等着来的话，最早哪一刻来。 */
    public static OptionalLong pending(ServerPlayer player, String key, String event) {
        Long earliest = pending(player, key).get(event);
        return earliest == null ? OptionalLong.empty() : OptionalLong.of(earliest);
    }

    /** 这一拨还记着哪几笔：为哪一件事 → 最早哪一刻来。 */
    public static Map<String, Long> pending(ServerPlayer player, String key) {
        return PasserRecord.of(player).map(record -> record.callers().get(key)).orElse(Map.of());
    }

    /**
     * 戏里的人和玩家照了面时调：这一笔划掉，不再来。没照上面就走散了的，过一个在线日再来。
     *
     * @param leader 领头的是谁；以前来过的人用他头一回的编号，不用这一次的身体
     */
    public static void met(ServerPlayer player, String key, String event, UUID leader) {
        MEETINGS.put(player.getUUID(), new Meeting(player, key, event, leader, LEFT, player.blockPosition()));
        forget(player, key, event);
        CAME.invoker().came(player, key, event);
    }

    /** 戏里有了结果时调；散场以前再有别的结果，以后来的为准（放走了又追上去杀掉，算杀）。没照过面的不记。 */
    public static void outcome(ServerPlayer player, String key, String outcome, BlockPos where) {
        MEETINGS.computeIfPresent(player.getUUID(), (id, meeting) -> !meeting.key().equals(key) ? meeting
                : new Meeting(player, key, meeting.event(), meeting.leader(), outcome, where));
    }

    /** 当场赶来的先占位；已经有别的一拨占着返回 false，这次不来。 */
    public static boolean claim(ServerPlayer player, String key) {
        return key.equals(CLAIMS.computeIfAbsent(player.getUUID(), id -> key));
    }

    /** 散场了，让出位子；照过面的这时发 {@link #ENDED}。 */
    public static void release(ServerPlayer player, String key) {
        CLAIMS.remove(player.getUUID(), key);
        Meeting meeting = MEETINGS.get(player.getUUID());
        if (meeting != null && meeting.key().equals(key)) {
            MEETINGS.remove(player.getUUID());
            meeting.end();
        }
    }

    /** 他身边是不是已经有冲着他来的一拨。 */
    public static boolean claimed(ServerPlayer player) {
        return CLAIMS.containsKey(player.getUUID());
    }

    /** 要停服了：还没散场的照眼下的结果收场。 */
    public static void settle() {
        var open = List.copyOf(MEETINGS.values());
        MEETINGS.clear();
        open.forEach(Meeting::end);
    }

    /** 停服后清空占位。 */
    public static void clear() {
        CLAIMS.clear();
        MEETINGS.clear();
    }
}
