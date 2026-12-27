package dev.kizuna.meridian.passersby.world;

import dev.kizuna.meridian.passersby.PasserRecord;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.RoadTimeline;
import dev.kizuna.meridian.passersby.api.RoadCallers;
import dev.kizuna.meridian.passersby.rules.ChaseRules;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.PasserRules;
import dev.kizuna.meridian.passersby.rules.PasserRules.Way;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.scene.ChaseParty;
import dev.kizuna.meridian.passersby.scene.Convoy;
import dev.kizuna.meridian.passersby.scene.RobberGang;
import dev.kizuna.meridian.passersby.scene.ScrapBuyer;
import dev.kizuna.meridian.passersby.scene.Stroller;
import dev.kizuna.meridian.passersby.scene.WoundedTraveler;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.fabric.FamePlaces;
import dev.kizuna.meridian.story.server.FameRules.Venue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 每秒看一遍谁身边该有人过来了：相近的玩家算一处，一处只来一拨。 */
public final class PasserSchedule {
    private static final Logger LOGGER = LoggerFactory.getLogger(PassersbyMod.MOD_ID);
    private static final int PERIOD = 20;
    /** 相距这么近的玩家算一处。 */
    private static final double TOGETHER = 96;
    /** 到时候了但这会儿不合适，或没有看不见的地方可现身，过这么久再看。 */
    private static final long RETRY = 600;
    private static final double NANOS_PER_MILLI = 1_000_000;
    private final PasserSettings settings;
    private final List<PasserGroup> groups = new ArrayList<>();

    /** 冲着这名玩家来的一拨。 */
    private record Call(ServerPlayer player, String key, String event) { }

    private final Map<PasserGroup, Call> calls = new HashMap<>();

    public PasserSchedule(PasserSettings settings) {
        this.settings = settings;
    }

    public void tick(MinecraftServer server) {
        if (server.getTickCount() % PERIOD != 0) {
            return;
        }
        groups.removeIf(group -> {
            boolean over = group.over();
            if (over && calls.containsKey(group)) {
                Call call = calls.remove(group);
                RoadCallers.release(call.player(), call.key());
            }
            return over;
        });
        groups.forEach(PasserGroup::tick);
        if (!settings.enabled() || server.getAverageTickTimeNanos() > settings.maxTickMillis() * NANOS_PER_MILLI) {
            return;
        }
        for (List<ServerPlayer> place : places(server.overworld())) {
            consider(place);
        }
    }

    /** 在场的生存玩家按远近分成几处，一处里的人首尾相接都在 {@link #TOGETHER} 格内。 */
    static List<List<ServerPlayer>> places(ServerLevel level) {
        List<ServerPlayer> left = new ArrayList<>(level.players().stream()
                .filter(player -> !player.isSpectator() && !player.isCreative() && player.isAlive()).toList());
        List<List<ServerPlayer>> places = new ArrayList<>();
        while (!left.isEmpty()) {
            List<ServerPlayer> place = new ArrayList<>(List.of(left.removeLast()));
            for (int i = 0; i < place.size(); i++) {
                ServerPlayer near = place.get(i);
                left.removeIf(player -> player.distanceTo(near) <= TOGETHER && place.add(player));
            }
            places.add(place);
        }
        return places;
    }

    private void consider(List<ServerPlayer> place) {
        // 先给没排过的人排上；这一处最早到点的那个人是由头，来过一拨以后全处一起重排。
        ServerPlayer due = null;
        Call call = null;
        for (ServerPlayer player : place) {
            var online = StoryEncounters.online(player);
            if (online.isEmpty()) {
                continue;
            }
            var record = PasserRecord.of(player);
            if (record.isEmpty()) {
                long gap = PasserRules.gap(settings, Way.FOOTPATH, player.getRandom().nextDouble());
                new PasserRecord(online.getAsLong() + gap, Optional.empty(), Map.of()).save(player);
                continue;
            }
            if (due == null && online.getAsLong() >= record.get().nextAt()) {
                due = player;
            }
            if (call == null) {
                call = record.get().callers().entrySet().stream().flatMap(caller -> caller.getValue().entrySet().stream()
                                .filter(event -> online.getAsLong() >= event.getValue())
                                .map(event -> Map.entry(event.getValue(), new Call(player, caller.getKey(), event.getKey()))))
                        // 先记的先来。
                        .min(Map.Entry.<Long, Call>comparingByKey().thenComparing(entry -> entry.getValue().key())
                                .thenComparing(entry -> entry.getValue().event()))
                        .map(Map.Entry::getValue).orElse(null);
            }
        }
        if (due == null && call == null) {
            return;
        }
        // 冲着人来的先来；他们来过一拨，寻常路过的一起往后排。
        boolean free = place.stream().noneMatch(this::unwelcome);
        boolean answered = call != null && free && onRoad(call.player()) && answer(call, place);
        if (call != null && !answered) {
            RoadCallers.expect(call.player(), call.key(), call.event(),
                    StoryEncounters.online(call.player()).orElseThrow() + RETRY);
        }
        // 他们来不成（同行里有还在保护期的新人），不耽误到了日子的寻常路人。
        if (!answered && (due == null || !free || !onRoad(due) || !come(due, PasserRoute.way(due), place))) {
            postpone(place);
            return;
        }
        if (answered) {
            due = call.player();
        }
        Way way = PasserRoute.way(due);
        long gap = PasserRules.gap(settings, way, due.getRandom().nextDouble());
        for (ServerPlayer player : place) {
            StoryEncounters.online(player).ifPresent(online -> PasserRecord.of(player)
                    .ifPresent(record -> record.next(online + gap).save(player)));
        }
    }

    private static boolean onRoad(ServerPlayer player) {
        return FamePlaces.venue(player).filter(Venue.ROAD::equals).isPresent();
    }

    private boolean unwelcome(ServerPlayer player) {
        return StoryEncounters.busy(player) || engaged(player) || RoadCallers.claimed(player);
    }

    /** 到点了却来不成：顺延一会儿，不攒着。 */
    private static void postpone(List<ServerPlayer> place) {
        for (ServerPlayer player : place) {
            StoryEncounters.online(player).ifPresent(online -> PasserRecord.of(player)
                    .filter(record -> record.nextAt() <= online)
                    .ifPresent(record -> record.next(online + RETRY).save(player)));
        }
    }

    private boolean come(ServerPlayer due, Way way, List<ServerPlayer> place) {
        if (crowded(due)) {
            return false;
        }
        boolean danger = place.stream().allMatch(player -> {
            var online = StoryEncounters.online(player);
            return online.isPresent() && PasserRules.dangerAllowed(settings, online.getAsLong(),
                    PasserRecord.of(player).flatMap(PasserRecord::lastDanger));
        });
        RandomSource random = due.getRandom();
        var weights = PasserRules.weights(settings, PasserRules.hour(due.level().getOverworldClockTime()), way, danger);
        if (RoadTimeline.quiet(due.level(), due.blockPosition())) {
            weights = PasserRules.quietened(weights);
        }
        var kind = PasserRules.draw(weights, random.nextDouble());
        if (kind.isEmpty() || send(due, kind.get()).isEmpty()) {
            return false;
        }
        if (kind.get().dangerous()) {
            endanger(place);
        }
        return true;
    }

    /** 这一处已经有人路过，等他们走完。 */
    private boolean crowded(ServerPlayer due) {
        return groups.stream().flatMap(group -> group.members().stream())
                .anyMatch(mob -> mob.level() == due.level() && mob.distanceTo(due) <= TOGETHER * 2);
    }

    private static void endanger(List<ServerPlayer> place) {
        for (ServerPlayer player : place) {
            StoryEncounters.online(player).ifPresent(online -> PasserRecord.of(player)
                    .ifPresent(record -> record.endangered(online).save(player)));
        }
    }

    /** 冲着人来的到点了。危险的只看有没有过保护期，不看离上一次危险多久：日子是当初专门定下的。 */
    private boolean answer(Call call, List<ServerPlayer> place) {
        var scene = RoadCallers.scene(call.key()).orElseThrow();
        boolean spared = scene.dangerous() && !place.stream().allMatch(player -> {
            var online = StoryEncounters.online(player);
            return online.isPresent() && PasserRules.dangerAllowed(settings, online.getAsLong(), Optional.empty());
        });
        if (spared || crowded(call.player()) || send(call.player(), call.key(), call.event()).isEmpty()) {
            return false;
        }
        if (scene.dangerous()) {
            endanger(place);
        }
        // 没照上面就走散了，过一日再来；照了面由戏里自己划掉。同一拨别的几笔也让过这一日，不接连上门。
        StoryEncounters.online(call.player()).ifPresent(online -> RoadCallers.pending(call.player(), call.key())
                .forEach((event, earliest) -> RoadCallers.expect(call.player(), call.key(), event,
                        Math.max(earliest, online + PasserRules.DAY))));
        return true;
    }

    /** 让登记过的一拨为 event 这件事冲着这名玩家来；他身边已经有一拨、超过人数上限、没有地方现身时为空。 */
    public Optional<PasserGroup> send(ServerPlayer player, String key, String event) {
        var scene = RoadCallers.scene(key).orElseThrow(() -> new IllegalArgumentException("没登记的来人：" + key));
        if (RoadCallers.claimed(player)) {
            return Optional.empty();
        }
        var group = admit(player, scene.bodies(), route -> Optional.of(scene.come(player.level(), route, player, event)));
        group.ifPresent(coming -> {
            RoadCallers.claim(player, key);
            calls.put(coming, new Call(player, key, event));
        });
        return group;
    }

    /** 让一拨人从这名玩家身边过；超过人数上限、找不到路或现身处时为空。 */
    public Optional<PasserGroup> send(ServerPlayer player, PasserKind kind) {
        return admit(player, kind.bodies(), route -> scene(player, kind, route));
    }

    private Optional<PasserGroup> admit(ServerPlayer player, int coming,
                                        Function<PasserRoute, Optional<PasserGroup>> scene) {
        int bodies = groups.stream().mapToInt(group -> group.members().size()).sum();
        if (groups.size() >= settings.maxGroups() || bodies + coming > settings.maxBodies()) {
            return Optional.empty();
        }
        Optional<PasserGroup> group = PasserRoute.plan(player, player.getRandom())
                .flatMap(scene).filter(PasserGroup::embark);
        group.ifPresent(passing -> {
            groups.add(passing);
            LOGGER.info("路过一拨 {}（{}），从 {} 起，走{}", passing.kind().key(), passing.id(),
                    passing.members().getFirst().blockPosition(), passing.route().way());
        });
        return group;
    }

    private Optional<PasserGroup> scene(ServerPlayer player, PasserKind kind, PasserRoute route) {
        ServerLevel level = player.level();
        return switch (kind) {
            case STROLLER -> Optional.of(new Stroller(level, route));
            case SCRAP_BUYER -> Optional.of(new ScrapBuyer(level, route));
            case CONVOY -> Optional.of(new Convoy(level, route));
            case WOUNDED -> Optional.of(new WoundedTraveler(level, route));
            case ROBBERS -> Optional.of(new RobberGang(level, route, player));
            case CHASE -> Optional.of(new ChaseParty(level, route,
                    ChaseRules.innocent(settings, level.getRandom().nextDouble())));
        };
    }

    private Optional<PasserGroup> group(Mob mob) {
        return groups.stream().filter(group -> group.has(mob)).findFirst();
    }

    /** 是不是正在路过的人。 */
    public boolean passing(Mob mob) {
        return group(mob).isPresent();
    }

    /** 两个人是不是同一拨的。 */
    public boolean together(Mob one, Mob other) {
        return group(one).filter(group -> group.has(other)).isPresent();
    }

    /** 这名玩家是不是正和哪一拨谈着、打着。 */
    public boolean engaged(ServerPlayer player) {
        return groups.stream().anyMatch(group -> group.engages(player));
    }

    public void talk(ServerPlayer player, Mob mob) {
        group(mob).ifPresent(group -> group.talk(player, mob));
    }

    public void struck(Mob mob, Entity attacker) {
        group(mob).ifPresent(group -> group.struck(mob, attacker));
    }

    /** 这一下由他那拨人自己的戏接手；不归这里管的人、交给通用反应的都是假。 */
    public boolean handles(Mob mob, LivingEntity attacker) {
        return group(mob).filter(group -> group.handles(mob, attacker)).isPresent();
    }

    public void slain(Mob mob, ServerPlayer killer) {
        group(mob).ifPresent(group -> group.slain(mob, killer));
    }

    public void died(Mob mob) {
        group(mob).ifPresent(group -> group.died(mob));
    }

    public void falling(ServerPlayer player) {
        groups.forEach(group -> group.falling(player));
    }

    /** 伤害结算时问：打在这名玩家身上、要他命的这一下，是不是哪一拨说好只抢钱不要命的。 */
    public boolean spares(ServerPlayer player, Entity attacker) {
        return groups.stream().anyMatch(group -> group.spares(player, attacker));
    }

    public void downed(ServerPlayer player, Entity attacker) {
        groups.stream().filter(group -> group.spares(player, attacker)).forEach(group -> group.downed(player));
    }

    public List<PasserGroup> groups() {
        return List.copyOf(groups);
    }

    public void clear() {
        groups.clear();
        calls.clear();
        RoadCallers.clear();
    }
}
