package dev.kizuna.meridian.passersby;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/**
 * 路人的动作。站着的活计和手势给 PA-Mobs 打标签，由它接平和待机；走路时自己那套步子 PA-Mobs 不管，这里跟着走、停挂上和撤下。
 * 刚打完架的人 PA-Mobs 还按打斗算、不接手势，认输收兵那几下用 {@link #bow} 直接播。只在服务端主线程用。
 */
public final class PasserActs {
    private static final String IDLE = MobIdlePoses.TAG_PREFIX + "passer_";
    private static final String GESTURE = MobIdlePoses.GESTURE_PREFIX + "passer_";
    /** 水平速度超过每刻这么多格算在走，和 PA-Mobs 的算法一致。 */
    private static final double MOVING = 0.02;
    /** 停下这么多刻才撤步子：拐弯、等寻路时的一顿不算停。 */
    private static final int STILL = 4;
    /** 挨了打以后这么久不摆自己的步子，让逃跑的样子露出来。 */
    private static final int RATTLED = 200;
    /** 手势无论如何最多等这么久，免得人一直站在那儿。 */
    private static final int LIMIT = 300;
    private static final double SINK = 0.1;

    /** 剪辑自己没有位移、身子却在往后退的手势：从第 from 刻到第 to 刻匀着退出 blocks 格，脚才踩得实。 */
    private record Retreat(int from, int to, double blocks) { }

    private static final Map<String, Retreat> RETREATS = Map.of("lackey_limp_off", new Retreat(8, 36, 0.5));

    private static final class Act {
        private final Mob mob;
        private final Deque<String> gestures = new ArrayDeque<>();
        private final List<Cue> cues = new ArrayList<>();
        private String gait;
        private boolean striding;
        private long movedAt;
        private long rattledUntil;
        /** 手势标签这一刻刚打上，PA-Mobs 下一刻才读。 */
        private long calledAt = -1;
        private Runnable then;
        private long deadline;
        private long bowedUntil = -1;
        private long bowedAt;
        private Retreat retreat;

        private Act(Mob mob) {
            this.mob = mob;
        }
    }

    /** 一段手势起播后第 at 刻要做的事，比如钱到了手里。 */
    private record Cue(String clip, long since, int at, Runnable prop) { }

    private static final Map<UUID, Act> ACTS = new HashMap<>();

    private PasserActs() { }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(PasserActs::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> ACTS.clear());
    }

    private static Act act(Mob mob) {
        return ACTS.computeIfAbsent(mob.getUUID(), id -> new Act(mob));
    }

    /** 现身时调一次：不打架时垂手站着，不摆拳架；手势做完直接接自己的活计。 */
    public static void cast(Mob mob) {
        mob.addTag(MobIdlePoses.CALM_TAG);
        mob.addTag(MobIdlePoses.WORK_AFTER_GESTURE_TAG);
        act(mob);
    }

    /** 走路时用自己的步子：剪辑 {@code idle_passer_<名>}；空串是改回公共的走路。 */
    public static void gait(Mob mob, String name) {
        Act act = act(mob);
        String clip = name.isEmpty() ? null : "idle_passer_" + name;
        if (clip == null || !clip.equals(act.gait)) {
            stand(act);
            act.gait = clip;
        }
    }

    /** 站住时一直做的事：剪辑 {@code idle_passer_<名>}；一次只有一样，空串是什么也不做。 */
    public static void idle(Mob mob, String name) {
        List.copyOf(mob.entityTags()).stream().filter(tag -> tag.startsWith(IDLE)).forEach(mob::removeTag);
        if (!name.isEmpty()) {
            mob.addTag(IDLE + name);
        }
    }

    /** 排一段手势：剪辑 {@code gesture_passer_<名>}，按排的先后播，已经排着的不重复排。人要先站住。 */
    public static void gesture(Mob mob, String name) {
        Act act = act(mob);
        if (!act.gestures.contains(name)) {
            act.gestures.add(name);
        }
    }

    /** 同上，起播后第 at 刻再做 prop。手势没播成就不做，免得凭空多出东西。 */
    public static void gesture(Mob mob, String name, int at, Runnable prop) {
        cue(mob, name, at, prop);
        gesture(mob, name);
    }

    /** 给已经排上的手势再加一处换手。 */
    public static void cue(Mob mob, String name, int at, Runnable prop) {
        act(mob).cues.add(new Cue("gesture_passer_" + name, mob.level().getGameTime(), at, prop));
    }

    /** 手里的手势都做完了再做 then；没有手势就立刻做。后排的顶掉先排的。 */
    public static void then(Mob mob, Runnable then) {
        Act act = act(mob);
        act.then = then;
        act.deadline = mob.level().getGameTime() + LIMIT;
        finish(act);
    }

    /**
     * 刚打完就停手做一段手势，不等 PA-Mobs 的打斗状态过去。返回要做多少刻；剪辑还没交付时是 0，什么也不播。
     * 人停着不动，什么时候放他走由调用方定。
     */
    public static int bow(Mob mob, String name) {
        Act act = act(mob);
        clear(act);
        String clip = "gesture_passer_" + name;
        if (!MobAnimationServer.hasAnimation(clip)) {
            return 0;
        }
        HumanoidVisitors.halt(mob);
        MobAnimationServer.play(mob, clip);
        int ticks = MobClipIndex.ticks(clip).orElse(0);
        act.bowedAt = mob.level().getGameTime();
        act.bowedUntil = act.bowedAt + ticks;
        act.retreat = RETREATS.get(name);
        // 有几段停在末帧等人接，不撤会一直摆着那个样子走路。
        act.then = () -> MobAnimationServer.stop(mob, clip);
        act.deadline = act.bowedUntil;
        return ticks;
    }

    /** 先不走了：{@link #then} 里排着的不做，手势照播。 */
    public static void stay(Mob mob) {
        act(mob).then = null;
    }

    /** 不等手势了：排着的、要接着做的都不算数，活计也收起来。 */
    public static void drop(Mob mob) {
        clear(act(mob));
        idle(mob, "");
    }

    /** 挨了打：手头的全停，自己那套步子也先不走。 */
    public static void rattle(Mob mob) {
        drop(mob);
        Act act = act(mob);
        act.rattledUntil = mob.level().getGameTime() + RATTLED;
        stand(act);
    }

    /** 还有手势没做完。 */
    public static boolean busy(Mob mob) {
        Act act = ACTS.get(mob.getUUID());
        return act != null && busy(act);
    }

    private static boolean busy(Act act) {
        long now = act.mob.level().getGameTime();
        return !act.gestures.isEmpty() || act.calledAt >= now - 1 && act.calledAt >= 0 || now < act.bowedUntil
                || MobIdlePoses.gesturing(act.mob)
                || act.mob.entityTags().stream().anyMatch(tag -> tag.startsWith(MobIdlePoses.GESTURE_PREFIX));
    }

    private static void clear(Act act) {
        act.gestures.clear();
        act.cues.clear();
        act.then = null;
        act.bowedUntil = -1;
        act.retreat = null;
        List.copyOf(act.mob.entityTags()).stream().filter(tag -> tag.startsWith(GESTURE)).forEach(act.mob::removeTag);
    }

    private static void tick(MinecraftServer server) {
        for (Act act : List.copyOf(ACTS.values())) {
            if (act.mob.isRemoved() || !act.mob.isAlive()) {
                ACTS.remove(act.mob.getUUID());
                // 领头的手势做到一半没了，等着他的同伙照样要动身。
                if (act.then != null) {
                    act.then.run();
                }
                continue;
            }
            long now = act.mob.level().getGameTime();
            call(act, now);
            retreat(act, now);
            props(act, now);
            stride(act, now);
            finish(act);
        }
    }

    /** 同一刻打的几个手势 PA-Mobs 按名字排，所以一刻只打一个，等它读走再打下一个。 */
    private static void call(Act act, long now) {
        if (!act.gestures.isEmpty() && act.calledAt < now
                && act.mob.entityTags().stream().noneMatch(tag -> tag.startsWith(GESTURE))) {
            String name = act.gestures.poll();
            if (MobAnimationServer.hasAnimation("gesture_passer_" + name)) {
                act.mob.addTag(GESTURE + name);
                act.calledAt = now;
            }
        }
    }

    private static void props(Act act, long now) {
        for (Cue cue : List.copyOf(act.cues)) {
            long start = started(act.mob, cue.clip(), cue.since());
            if (start >= 0 && now >= start + cue.at()) {
                act.cues.remove(cue);
                cue.prop().run();
            } else if (start < 0 && !busy(act)) {
                act.cues.remove(cue);
            }
        }
    }

    private static long started(Mob mob, String clip, long since) {
        return MobAnimationServer.snapshot(mob).stream().filter(request -> request.hasPlay()
                        && request.getPlay().getAnimationId().equals(clip) && request.getPlay().getStartTick() >= since)
                .mapToLong(request -> request.getPlay().getStartTick()).max().orElse(-1);
    }

    private static void retreat(Act act, long now) {
        if (act.retreat == null) {
            return;
        }
        long passed = now - act.bowedAt;
        if (passed >= act.retreat.to()) {
            act.retreat = null;
        } else if (passed >= act.retreat.from()) {
            // 顺着身子的朝向往后挪，碰到墙就停在墙边；关着 AI 的人自己不落地，一并往下带一点。
            double step = act.retreat.blocks() / (act.retreat.to() - act.retreat.from());
            Vec3 back = Vec3.directionFromRotation(0, act.mob.yBodyRot).scale(-step);
            act.mob.move(MoverType.SELF, back.add(0, -SINK, 0));
        }
    }

    private static void stride(Act act, long now) {
        Mob mob = act.mob;
        boolean moving = !mob.isNoAi() && mob.getDeltaMovement().horizontalDistanceSqr() > MOVING * MOVING;
        if (moving) {
            act.movedAt = now;
        }
        boolean wanted = act.gait != null && now >= act.rattledUntil && mob.getTarget() == null && !mob.isInWater()
                && !HumanoidReactions.busy(mob) && !HumanoidVisitors.fleeing(mob)
                && (moving || act.striding && !mob.isNoAi() && now - act.movedAt < STILL);
        if (!wanted) {
            stand(act);
        } else if (!act.striding && MobAnimationServer.hasAnimation(act.gait)) {
            act.striding = true;
            MobAnimationServer.repeat(mob, act.gait);
        }
    }

    private static void stand(Act act) {
        if (act.striding) {
            act.striding = false;
            MobAnimationServer.stop(act.mob, act.gait);
        }
    }

    private static void finish(Act act) {
        if (act.then != null && (!busy(act) || act.mob.level().getGameTime() >= act.deadline)) {
            Runnable then = act.then;
            act.then = null;
            then.run();
        }
    }
}
