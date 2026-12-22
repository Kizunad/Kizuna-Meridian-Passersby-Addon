package dev.kizuna.meridian.passersby.world;

import dev.kizuna.meridian.passersby.PasserRecord;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.ChaseRules;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.PasserRules;
import dev.kizuna.meridian.passersby.rules.PasserRules.Way;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.scene.ChaseParty;
import dev.kizuna.meridian.passersby.scene.RobberGang;
import dev.kizuna.meridian.passersby.scene.ScrapBuyer;
import dev.kizuna.meridian.passersby.scene.Stroller;
import dev.kizuna.meridian.passersby.scene.WoundedTraveler;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.fabric.FamePlaces;
import dev.kizuna.meridian.story.server.FameRules.Venue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

    public PasserSchedule(PasserSettings settings) {
        this.settings = settings;
    }

    public void tick(MinecraftServer server) {
        if (server.getTickCount() % PERIOD != 0) {
            return;
        }
        groups.removeIf(PasserGroup::over);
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
        for (ServerPlayer player : place) {
            var online = StoryEncounters.online(player);
            if (online.isEmpty()) {
                continue;
            }
            var record = PasserRecord.of(player);
            if (record.isEmpty()) {
                long gap = PasserRules.gap(settings, Way.FOOTPATH, player.getRandom().nextDouble());
                new PasserRecord(online.getAsLong() + gap, Optional.empty()).save(player);
            } else if (due == null && online.getAsLong() >= record.get().nextAt()) {
                due = player;
            }
        }
        if (due == null) {
            return;
        }
        boolean welcome = place.stream().noneMatch(this::unwelcome) && FamePlaces.venue(due)
                .filter(Venue.ROAD::equals).isPresent();
        Way way = PasserRoute.way(due);
        if (!welcome || !come(due, way, place)) {
            postpone(place);
            return;
        }
        long gap = PasserRules.gap(settings, way, due.getRandom().nextDouble());
        for (ServerPlayer player : place) {
            StoryEncounters.online(player).ifPresent(online -> PasserRecord.of(player)
                    .ifPresent(record -> record.next(online + gap).save(player)));
        }
    }

    private boolean unwelcome(ServerPlayer player) {
        return StoryEncounters.busy(player) || engaged(player);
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
        // 这一处已经有人路过就等他们走完。
        if (groups.stream().flatMap(group -> group.members().stream())
                .anyMatch(mob -> mob.level() == due.level() && mob.distanceTo(due) <= TOGETHER * 2)) {
            return false;
        }
        boolean danger = place.stream().allMatch(player -> {
            var online = StoryEncounters.online(player);
            return online.isPresent() && PasserRules.dangerAllowed(settings, online.getAsLong(),
                    PasserRecord.of(player).flatMap(PasserRecord::lastDanger));
        });
        RandomSource random = due.getRandom();
        var weights = PasserRules.weights(settings, PasserRules.hour(due.level().getOverworldClockTime()), way, danger);
        var kind = PasserRules.draw(weights, random.nextDouble());
        if (kind.isEmpty() || send(due, kind.get()).isEmpty()) {
            return false;
        }
        if (kind.get().dangerous()) {
            for (ServerPlayer player : place) {
                StoryEncounters.online(player).ifPresent(online -> PasserRecord.of(player)
                        .ifPresent(record -> record.endangered(online).save(player)));
            }
        }
        return true;
    }

    /** 让一拨人从这名玩家身边过；超过人数上限、找不到路或现身处时为空。 */
    public Optional<PasserGroup> send(ServerPlayer player, PasserKind kind) {
        int bodies = groups.stream().mapToInt(group -> group.members().size()).sum();
        if (groups.size() >= settings.maxGroups() || bodies + kind.bodies() > settings.maxBodies()) {
            return Optional.empty();
        }
        Optional<PasserGroup> group = PasserRoute.plan(player, player.getRandom())
                .flatMap(route -> scene(player, kind, route)).filter(PasserGroup::embark);
        group.ifPresent(passing -> {
            groups.add(passing);
            LOGGER.info("路过一拨 {}（{}），从 {} 起，走{}", kind.key(), passing.id(),
                    passing.members().getFirst().blockPosition(), passing.route().way());
        });
        return group;
    }

    private Optional<PasserGroup> scene(ServerPlayer player, PasserKind kind, PasserRoute route) {
        ServerLevel level = player.level();
        return switch (kind) {
            case STROLLER -> Optional.of(new Stroller(level, route));
            case SCRAP_BUYER -> Optional.of(new ScrapBuyer(level, route));
            case WOUNDED -> Optional.of(new WoundedTraveler(level, route));
            case ROBBERS -> Optional.of(new RobberGang(level, route, player));
            case CHASE -> Optional.of(new ChaseParty(level, route,
                    ChaseRules.innocent(settings, level.getRandom().nextDouble())));
        };
    }

    private Optional<PasserGroup> group(Mob mob) {
        return groups.stream().filter(group -> group.members().contains(mob)).findFirst();
    }

    /** 是不是正在路过的人。 */
    public boolean passing(Mob mob) {
        return group(mob).isPresent();
    }

    /** 两个人是不是同一拨的。 */
    public boolean together(Mob one, Mob other) {
        return group(one).filter(group -> group.members().contains(other)).isPresent();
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
    }
}
