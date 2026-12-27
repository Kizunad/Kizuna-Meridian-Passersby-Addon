package dev.kizuna.meridian.passersby.world;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * 一拨路人：谁在、走哪条路。每种人的戏写在子类里；子类只管自己的人，什么时候来由 {@link PasserSchedule} 定。
 * 人走远消失由走路那一层负责，全走光了这一拨就散。
 */
public abstract class PasserGroup {
    private final UUID id = UUID.randomUUID();
    private final PasserKind kind;
    private final ServerLevel level;
    private final PasserRoute route;
    private final List<Mob> members = new ArrayList<>();
    /** 挨了打、脚下交给通用反应的人，和他们还没走的路。 */
    private final Map<Mob, List<BlockPos>> strays = new HashMap<>();

    protected PasserGroup(PasserKind kind, ServerLevel level, PasserRoute route) {
        this.kind = kind;
        this.level = level;
        this.route = route;
    }

    /** 让这拨人现身上路；站不下返回 false，什么也不留。 */
    public abstract boolean embark();

    /** 每秒一次。 */
    public final void tick() {
        gather();
        step();
    }

    /** 每秒一次，演这拨人自己的戏。 */
    protected abstract void step();

    /** 这一下是不是由自己的戏接手；不接的交给通用反应（逃、求饶、还手）。 */
    protected boolean defends(Mob mob, LivingEntity attacker) {
        return false;
    }

    /** 他从路上放下来了，马上要逃、要还手。 */
    protected void startled(Mob mob, LivingEntity attacker) { }

    /** 事情过去了、没跑掉的人接着上路。 */
    protected void rejoined(Mob mob) { }

    /** 重新上路走多快，1 是常人步行。 */
    protected double pace() {
        return 1;
    }

    /** 挨打的反应动手以前问：真是自己的戏接手，假是把他从路上放下来，脚下归通用反应。 */
    public final boolean handles(Mob mob, LivingEntity attacker) {
        if (defends(mob, attacker)) {
            return true;
        }
        if (!strays.containsKey(mob)) {
            strays.put(mob, HumanoidTravels.ahead(mob.getUUID()));
            // 不放下来的话，赶路那一层每一步都把他领回路上，跑不开，也盯不上人。
            HumanoidTravels.release(mob.getUUID());
            PasserActs.rattle(mob);
            startled(mob, attacker);
        }
        return false;
    }

    /** 脚下正归通用反应管。 */
    protected final boolean straying(Mob mob) {
        return strays.containsKey(mob);
    }

    /** 反应收了场的：跑远的由撤走那一层收，还站着的（打他的没了、打赢了）接着走原来的路。 */
    private void gather() {
        for (Mob mob : List.copyOf(strays.keySet())) {
            if (mob.isRemoved() || !mob.isAlive() || HumanoidVisitors.withdrawing(mob)) {
                strays.remove(mob);
            } else if (!HumanoidReactions.busy(mob)) {
                List<BlockPos> rest = strays.remove(mob);
                if (rest.size() > 1 && HumanoidTravels.take(mob, new HumanoidTravels.Journey(rest, pace()))) {
                    rejoined(mob);
                } else {
                    HumanoidVisitors.withdraw(mob, mob.getUUID());
                }
            }
        }
    }

    /** 玩家右键了其中一个。 */
    public abstract void talk(ServerPlayer player, Mob mob);

    /** 其中一个挨了打；attacker 可能为空。 */
    public abstract void struck(Mob mob, Entity attacker);

    /** 其中一个死在这名玩家手里。 */
    public abstract void slain(Mob mob, ServerPlayer killer);

    /** 其中一个死了，不论死在谁手里；东西已经落地。 */
    public void died(Mob mob) { }

    /** 这名玩家死定了，身上的东西还没掉。 */
    public void falling(ServerPlayer player) { }

    /** 这名玩家是不是正和这拨人谈着、打着；是的话别的来客先不来。 */
    public boolean engages(ServerPlayer player) {
        return false;
    }

    /** 这一下是不是点到为止：打死人的一击会被拦下，改由 {@link #downed} 收场。 */
    public boolean spares(ServerPlayer player, Entity attacker) {
        return false;
    }

    /** 这名玩家挨了被拦下的那一击，算打输了。这时还在结算伤害，只记下，收场放到下一次 {@link #tick}。 */
    public void downed(ServerPlayer player) { }

    public final UUID id() {
        return id;
    }

    public final PasserKind kind() {
        return kind;
    }

    public final ServerLevel level() {
        return level;
    }

    public final PasserRoute route() {
        return route;
    }

    public final List<Mob> members() {
        return List.copyOf(members);
    }

    /** 是不是这一拨的，跟着走的牲口也算。 */
    public boolean has(Mob mob) {
        return members.contains(mob);
    }

    /** 人都走光了，还有没有留在场上要收拾的。 */
    protected boolean lingering() {
        return false;
    }

    /** 人刚被 {@link #dismiss} 撤掉，跟着的一并收掉。 */
    protected void dismissed() { }

    /** 人都不在了。 */
    public final boolean over() {
        members.removeIf(Entity::isRemoved);
        return members.isEmpty() && !lingering();
    }

    /** 让一个人在 feet 现身，从这一趟的现身处起沿路走；站不下、走不通时为空。 */
    protected final <T extends Mob> Optional<T> send(BlockPos feet, HumanoidVisitors.Guest<T> form, double haste) {
        Optional<T> mob = HumanoidTravels.embark(level, feet, UUID.randomUUID(), Component.empty(), form,
                new HumanoidTravels.Journey(route.points(), haste), route.start());
        mob.ifPresent(members::add);
        return mob;
    }

    /** 这一趟的现身处。 */
    protected final Optional<BlockPos> threshold() {
        return HumanoidTravels.ground(level, route.points().get(route.start()));
    }

    /** 一伙人别挤在一处：照 leader 走来的方向，target 左手边或右手边 wide 格；那里站不住就还是他跟前。 */
    protected final BlockPos flank(Mob leader, Entity target, int side, int wide) {
        BlockPos at = target.blockPosition();
        double dx = target.getX() - leader.getX();
        double dz = target.getZ() - leader.getZ();
        double length = Math.max(1, Math.hypot(dx, dz));
        return HumanoidTravels.ground(level, at.offset((int) Math.round(-dz / length * side * wide), 0,
                (int) Math.round(dx / length * side * wide))).orElse(at);
    }

    /** 把人全撤掉；停服和现身到一半失败时用，平时让他们自己走远。 */
    public final void dismiss() {
        for (Mob mob : members) {
            HumanoidTravels.release(mob.getUUID());
            HumanoidVisitors.depart(level, mob.getUUID());
        }
        members.clear();
        strays.clear();
        dismissed();
    }

    protected final void say(Mob speaker, ServerPlayer player, String key, Object... words) {
        say(speaker, player, Component.translatable(key, words));
    }

    protected final void say(Mob speaker, ServerPlayer player, Component line) {
        HumanoidSpeech.SPOKE.invoker().spoke(speaker, player, line);
    }
}
