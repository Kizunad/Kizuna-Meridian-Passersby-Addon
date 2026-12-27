package dev.kizuna.meridian.passersby;

import dev.kizuna.meridian.passersby.api.RoadCallers;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Person;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Place;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Plan;
import dev.kizuna.meridian.timeline.server.Report;
import dev.kizuna.meridian.timeline.server.Stage;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 劫道的这一行接进时间线：放走、杀掉头目各记一笔，后面谁来、哪段路清静由登记
 * （{@code data/meridian_passersby/meridian_timeline/}）定，到点以后仍由 {@link RoadCallers} 在路上合适的时候放人。
 */
public final class RoadTimeline {
    private static final String ID = PassersbyMod.MOD_ID + ":";
    /** 事迹：头一回打服了放走、带人回来又被打服、动手当中杀了、求了饶还杀。 */
    static final String SPARED = ID + "robber_spared";
    static final String SPARED_AGAIN = ID + "robber_spared_again";
    static final String SLAIN = ID + "robber_slain";
    static final String EXECUTED = ID + "robber_executed";
    /** 后面的事：他带人回来、他兄弟来寻仇。 */
    static final String RETURN = ID + "robber_return";
    static final String KIN = ID + "robber_kin";
    /** 一段路的样子：没有劫匪、新来的一伙人手少、放过两回的那帮人不拦他。 */
    static final String QUIET = ID + "quiet_road";
    static final String THIN = ID + "thin_gang";
    static final String TRUCE = ID + "stand_aside";
    private static final String CASE = "passersby/";
    private static final int NEWS = 3;

    private RoadTimeline() { }

    static void register() {
        Timeline.scene(RETURN, caller(RoadCallers.ROBBER_RETURN));
        Timeline.scene(KIN, caller(RoadCallers.ROBBER_KIN));
        RoadCallers.ENDED.register(RoadTimeline::ended);
    }

    /** 到了日子：交给路上来人那一头，等他在路上、手头没事时放出来。事件编号就是引出它的那笔事迹。 */
    static Timeline.Scene caller(String key) {
        return new Timeline.Scene() {
            @Override
            public Stage.Answer play(MinecraftServer server, ServerPlayer player, long id, Plan plan) {
                var online = StoryEncounters.online(player);
                if (online.isEmpty()) {
                    return Stage.Answer.LATER;
                }
                RoadCallers.expect(player, key, plan.getCause(), online.getAsLong());
                return Stage.Answer.TAKEN;
            }

            @Override
            public void withdraw(MinecraftServer server, long id, Plan plan) {
                ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(plan.getActor()));
                if (player != null) {
                    RoadCallers.forget(player, key, plan.getCause());
                }
            }
        };
    }

    /** 放走头一回的编号；带人回来时事件编号也是它，中间那段认得出是哪个头目。 */
    public static String spareCase(UUID boss) {
        return CASE + boss + "/spared";
    }

    static String deathCase(UUID boss) {
        return CASE + boss + "/slain";
    }

    /** 头目认栽跑了，头一回。 */
    public static void spared(ServerPlayer player, UUID boss, BlockPos where) {
        MinecraftServer server = player.level().getServer();
        Timeline.meet(server, person(boss), Person.newBuilder().setSort("robber_boss").build());
        Timeline.record(server, report(player, spareCase(boss), SPARED, boss, where));
    }

    /**
     * 头目死在玩家手里。
     *
     * @param begged 他已经求了饶
     * @param witnesses 看见的人；求了饶还杀、又没人看见的，传不出去
     * @param call 他是冲着谁来的哪一拨，平常过路的为空
     */
    public static void slain(ServerPlayer killer, UUID boss, BlockPos where, boolean begged, List<String> witnesses,
                             String call, String event) {
        MinecraftServer server = killer.level().getServer();
        Report report = report(killer, deathCase(boss), begged ? EXECUTED : SLAIN, boss, where).seenBy(witnesses);
        // 先了结他来的这一件，再划掉他：反过来的话这一件先没了，接不上前后。
        finish(server, call, event, witnesses.isEmpty() ? report.unseen() : report);
        died(server, boss);
    }

    /** 他死了，不论死在谁手里：他本人不再来。 */
    public static void died(MinecraftServer server, UUID boss) {
        Timeline.died(server, person(boss));
    }

    private static void ended(ServerPlayer player, String key, String event, String outcome, UUID leader, BlockPos where) {
        if (planned(key).isEmpty()) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        // 杀了的当场已经报过，这里编号对不上，什么也不做。放过两回说的是同一个头目：来寻仇的兄弟头一回来，他大哥是死了的，不算。
        finish(server, key, event, key.equals(RoadCallers.ROBBER_RETURN) && outcome.equals(RoadCallers.SPARED)
                ? report(player, CASE + leader + "/spared_again", SPARED_AGAIN, leader, where) : null);
    }

    /** 了结时间线排来的那一件，收场一并报上；不是时间线排来的，收场单独记一笔。 */
    private static void finish(MinecraftServer server, String call, String event, Report outcome) {
        long plan = planned(call).isEmpty() ? 0 : Timeline.planOf(server, planned(call), event);
        if (plan != 0) {
            Timeline.finish(server, plan, outcome);
        } else if (outcome != null) {
            Timeline.record(server, outcome);
        }
    }

    private static String planned(String call) {
        return switch (call) {
            case RoadCallers.ROBBER_RETURN -> RETURN;
            case RoadCallers.ROBBER_KIN -> KIN;
            default -> "";
        };
    }

    private static Report report(ServerPlayer player, String key, String type, UUID boss, BlockPos where) {
        return Report.of(key, type, player.getStringUUID(), person(boss), place(player.level(), where))
                .beside(Timeline.companions(player));
    }

    private static String person(UUID boss) {
        return CASE + boss;
    }

    private static Place place(ServerLevel level, BlockPos where) {
        return Timeline.place(level, where, "");
    }

    /** 头目刚死，这一带眼下没有劫匪。 */
    public static boolean quiet(ServerLevel level, BlockPos where) {
        return Timeline.is(level.getServer(), QUIET, place(level, where));
    }

    /** 这一带的人眼下在传的事，挑最近的几件里的一件；没有为空。 */
    public static Optional<Component> news(ServerLevel level, BlockPos where) {
        var talk = Timeline.talkAt(level, where, NEWS);
        return talk.isEmpty() ? Optional.empty()
                : Timeline.saying(level.getServer(), talk.get(level.getRandom().nextInt(talk.size())));
    }

    /** 清静过一阵，新来的一伙还没凑齐人手。 */
    public static boolean thin(ServerLevel level, BlockPos where) {
        return Timeline.is(level.getServer(), THIN, place(level, where));
    }

    /** 他放过那个头目两回，这一带的不拦他。只认做过这件事的人，同路的别人照拦。 */
    public static boolean truce(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        return Timeline.is(server, TRUCE, place(player.level(), player.blockPosition()))
                && Timeline.deedsOf(server, player.getUUID()).stream().anyMatch(deed -> deed.getType().equals(SPARED_AGAIN));
    }
}
