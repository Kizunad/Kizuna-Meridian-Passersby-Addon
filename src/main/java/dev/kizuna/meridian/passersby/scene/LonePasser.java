package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.social.Social;
import dev.kizuna.meridian.story.api.StoryEncounters;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntConsumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;

/**
 * 独自赶路、不动手的人：走近了也许说一句，被叫住就站下来谈，谈完、等久了、人走开了就接着走。
 * 杀了他记一笔恶。
 */
abstract class LonePasser extends PasserGroup {
    /** 走到这么近时开口。 */
    private static final double NEAR = 6;
    /** 谈着的人走开这么远就不等了。 */
    private static final double GONE = 8;
    static final int SLAIN = -12;
    /** 路上的小事共用一个同类键：三个在线日内只计一次分，免得在路上刷名声。 */
    static final String SMALL_DEED = "passerby";
    private final Set<UUID> seen = new HashSet<>();
    private ServerPlayer company;
    private long leaveAt;

    protected LonePasser(PasserKind kind, ServerLevel level, PasserRoute route) {
        super(kind, level, route);
    }

    /** 挨了打怎么办。 */
    protected abstract PasserReactions reaction();

    /** 走多快，1 是常人步行。 */
    protected abstract double haste();

    /** 现身时穿什么、叫什么、带什么。 */
    protected abstract void equip(Mob mob);

    /** 头一次从这名玩家身边过。 */
    protected abstract void pass(Mob mob, ServerPlayer player);

    /** 已经站住、转向这名玩家，开口。 */
    protected abstract void meet(Mob mob, ServerPlayer player);

    /** 叫住他以后归江湖往来的搭话窗管：站住、答话、放他走都在那边，这里不再留人。 */
    protected boolean social() {
        return false;
    }

    /** 没等到回话就要走了，说一句；不说就什么也不做。 */
    protected void unanswered(Mob mob, ServerPlayer player) { }

    /** 谈完正要动身，还有什么手势要做。 */
    protected void leaving(Mob mob) { }

    /** 这一刻就迈步；手势做完的、被打断的都会走到这里。 */
    protected void walking(Mob mob) { }

    /** 每秒一次，走着、站着都调。 */
    protected void live(Mob mob) { }

    @Override
    public final boolean embark() {
        var mob = threshold().flatMap(feet -> send(feet, new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, null), haste()));
        if (mob.isEmpty()) {
            return false;
        }
        equip(mob.get());
        reaction().assign(mob.get(), "");
        return true;
    }

    @Override
    protected final void step() {
        for (Mob mob : members()) {
            live(mob);
            if (company != null) {
                if (level().getGameTime() >= leaveAt || company.isRemoved() || company.distanceTo(mob) > GONE) {
                    unanswered(mob, company);
                    part(mob);
                }
                continue;
            }
            if (HumanoidTravels.phase(mob.getUUID()).isEmpty()) {
                continue;
            }
            // 正在搭话窗里谈着：谈着的这位已经算见过，别再对他说路过的那句。
            var talk = Social.talk(mob);
            if (talk.isPresent()) {
                seen.add(talk.get().player().getUUID());
                continue;
            }
            for (ServerPlayer player : level().players()) {
                if (!player.isSpectator() && player.distanceTo(mob) <= NEAR && mob.hasLineOfSight(player)
                        && seen.add(player.getUUID())) {
                    pass(mob, player);
                }
            }
        }
    }

    @Override
    public final void talk(ServerPlayer player, Mob mob) {
        if (social()) {
            Social.approach(player, mob);
            return;
        }
        if (company != null || HumanoidTravels.phase(mob.getUUID()).isEmpty()) {
            return;
        }
        seen.add(player.getUUID());
        PasserActs.stay(mob);
        HumanoidTravels.pause(mob.getUUID(), player);
        company = player;
        leaveAt = level().getGameTime();
        meet(mob, player);
    }

    /** 再等他这么多刻；{@link #meet} 里没调过的，说完这句下一秒就走。 */
    protected final void wait(int ticks) {
        leaveAt = level().getGameTime() + ticks;
    }

    /** 给谈着的这名玩家几个选项；人走了、换了人谈、离远了，点了不算。 */
    protected final void ask(Mob mob, ServerPlayer player, int ticks, List<StoryEncounters.Option> options,
                             IntConsumer taken) {
        wait(ticks);
        StoryEncounters.offer(player, options, choice -> {
            if (company == player && mob.isAlive() && player.distanceTo(mob) <= GONE) {
                taken.accept(choice);
            }
        });
    }

    /** 不谈了，手势做完接着赶路。 */
    protected final void part(Mob mob) {
        dismissCompany();
        leaving(mob);
        PasserActs.then(mob, () -> walk(mob));
    }

    private void dismissCompany() {
        if (company != null) {
            StoryEncounters.withdraw(company);
            company = null;
        }
    }

    /** 放他接着走；已经在走的再叫一次不碍事。 */
    protected final void walk(Mob mob) {
        PasserActs.idle(mob, "");
        walking(mob);
        HumanoidTravels.resume(mob.getUUID());
    }

    /** 往品德账里入一笔路上的小事；act 也是「江湖」窗里缘由键的末段。 */
    protected final void book(ServerPlayer player, String act, int delta) {
        StoryEncounters.book(player, new StoryEncounters.Deed("passerby/" + id(), act, delta, "passerby." + act, SMALL_DEED));
    }

    protected static String key(PasserKind kind) {
        return "passer." + PassersbyMod.MOD_ID + "." + kind.key() + ".";
    }

    @Override
    public final boolean engages(ServerPlayer player) {
        return company == player;
    }

    @Override
    public void struck(Mob mob, Entity attacker) {
        // 被人打的，怎么躲、喊什么由通用反应接手；摔着、烫着的只是不谈了，接着走。
        dismissCompany();
        if (!straying(mob)) {
            PasserActs.rattle(mob);
            walk(mob);
        }
    }

    @Override
    protected double pace() {
        return haste();
    }

    @Override
    protected final void rejoined(Mob mob) {
        walking(mob);
    }

    @Override
    public final void slain(Mob mob, ServerPlayer killer) {
        StoryEncounters.book(killer, new StoryEncounters.Deed("passerby/" + id(), "slain", SLAIN, "passerby.slain", ""));
    }
}
