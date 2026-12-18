package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.RobberRules;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 一伙路人和一名玩家动手：走来犯的轻场；手下留不留情看各自的戏。每秒问一次 {@link #look} 打成什么样了，收场由各自的戏定。
 */
final class LightFight {
    private static final Logger LOGGER = LoggerFactory.getLogger(PassersbyMod.MOD_ID);
    /** 拉开这么远就不追了。 */
    static final double SHAKEN = 26;

    enum State {
        ONGOING,
        /** 玩家被打倒。 */
        DOWNED,
        /** 领头的伤重认栽。 */
        BROKEN,
        /** 认栽的那一下做完了，可以放他们走。 */
        YIELDED,
        /** 领头的死了，这一场已经自己了结。 */
        SLAIN,
        /** 玩家甩开了他们。 */
        SHAKEN_OFF,
        /** 玩家下线、死在别处，或者人随区块卸了；这一场已经自己了结。 */
        VOID
    }

    private final ServerPlayer player;
    private final Mob boss;
    private final List<Mob> gang;
    private final long ticket;
    private boolean downed;
    private boolean surrendered;
    private long bowedUntil;

    private LightFight(ServerPlayer player, List<Mob> gang, long ticket) {
        this.player = player;
        this.boss = gang.getFirst();
        this.gang = gang;
        this.ticket = ticket;
    }

    /** 开打；第一个是领头的。已经有别的来犯占着、打不起来时返回 null，人都自己走远。 */
    static LightFight open(ServerPlayer player, String party, List<Mob> gang) {
        // 还在赶路的人不认目标，先从路上放下来。
        gang.forEach(mob -> HumanoidTravels.release(mob.getUUID()));
        if (!CrisisEncounters.challenge(player, party, gang)) {
            gang.forEach(mob -> HumanoidVisitors.withdraw(mob, player.getUUID()));
            return null;
        }
        return new LightFight(player, gang,
                CrisisEncounters.current(player).map(record -> record.getRoadRequest()).orElse(0L));
    }

    /** 打成什么样了；不再是打着的时候记一行日志。 */
    State look() {
        State state = judge();
        if (state != State.ONGOING) {
            LOGGER.info("路人和 {} 这一场：{}，头目血 {}/{}，离 {} 格", player.getScoreboardName(), state, boss.getHealth(),
                    boss.getMaxHealth(), Math.round(boss.distanceTo(player)));
        }
        return state;
    }

    private State judge() {
        if (boss.isDeadOrDying()) {
            return State.SLAIN;
        }
        boolean ongoing = CrisisEncounters.current(player).filter(record -> record.hasPending()
                && record.getPending().getRoadRequest() == ticket).isPresent();
        if (!ongoing || boss.isRemoved()) {
            return State.VOID;
        }
        if (surrendered) {
            return boss.level().getGameTime() >= bowedUntil ? State.YIELDED : State.ONGOING;
        }
        if (downed) {
            return State.DOWNED;
        }
        List<Mob> standing = gang.stream().filter(Mob::isAlive).toList();
        if (RobberRules.broken(boss.getHealth() / boss.getMaxHealth(), standing.size() - 1)) {
            return State.BROKEN;
        }
        return standing.stream().allMatch(mob -> mob.distanceTo(player) > SHAKEN) ? State.SHAKEN_OFF : State.ONGOING;
    }

    /** 认栽：一伙人都停手，bowing 里的各做一下 gesture，做完 {@link #look} 报 {@link State#YIELDED}。 */
    void surrender(List<Mob> bowing, String gesture) {
        surrendered = true;
        for (Mob mob : gang) {
            if (mob.isAlive()) {
                mob.setTarget(null);
                HumanoidVisitors.halt(mob);
            }
        }
        bowedUntil = boss.level().getGameTime()
                + bowing.stream().filter(Mob::isAlive).mapToInt(mob -> PasserActs.bow(mob, gesture)).max().orElse(0);
    }

    /** 不打了：他们停手走远。 */
    void close() {
        gang.stream().filter(Mob::isAlive).forEach(mob -> mob.setNoAi(false /* noAi */));
        CrisisEncounters.leaveRoad(player, ticket);
    }

    boolean spares(ServerPlayer hurt, Entity attacker) {
        return hurt == player && attacker instanceof Mob mob && gang.contains(mob);
    }

    void down() {
        downed = true;
    }
}
