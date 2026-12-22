package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PasserArms;
import dev.kizuna.meridian.passersby.PasserItems;
import dev.kizuna.meridian.passersby.PasserProps;
import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PasserSkins;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.RobberRules;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.server.FameRules;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * 劫道的：一个头目带两个喽啰，看见人就围上来，横刀一亮就动手，下的是死手。
 * 还没看见人的时候，头目会停下来掂刚抢来的钱袋，远远就看得出是什么人。
 * 名气大的他们认得，自己让路；甩开了不再追。头目伤重了认栽，扔下钱袋跑。
 */
public final class RobberGang extends PasserGroup {
    private static final String KEY = "passer." + PassersbyMod.MOD_ID + "." + PasserKind.ROBBERS.key() + ".";
    /** 开打走来犯的轻场，这是它认的队伍表。 */
    static final String PARTY = PassersbyMod.MOD_ID + ":road_robbers";
    private static final int LACKEYS = 2;
    private static final List<PasserSkins> SKINS = List.of(PasserSkins.ROBBER_BOSS, PasserSkins.ROBBER_LACKEY,
            PasserSkins.ROBBER_LACKEY_2);
    private static final int PURSE = 48;
    /** 看见这么近的人就围上来；走到跟前站住；人离开这么远算走了。 */
    private static final double NOTICE = 18;
    private static final double FACING = 5;
    /** 离人还有这么远、他们自己还没看见人，头目停下来掂钱袋；第 TAKES 刻钱袋到手，第 TUCKS 刻揣进腰里。 */
    private static final double SPOTTED = 34;
    private static final int TAKES = 11;
    private static final int TUCKS = 34;
    /** 喽啰不跟在头目后头，各往人的一边去，走到跟前正好散开。 */
    private static final int FLANK = 4;
    private static final double TURNED = 9;
    private static final int CLOSE_IN = 400;
    /** 横刀拦路那一下做完才动手，人有这么多刻可以跑。 */
    private static final int WARNING = 40;
    private static final int BEATEN = 2;

    private enum Stage { ROAMING, CLOSING, PROVOKED, FIGHTING, DONE }

    private final boolean strong;
    private Stage stage = Stage.ROAMING;
    private Mob boss;
    private ServerPlayer victim;
    private List<BlockPos> onward = List.of();
    private long until;
    private LightFight fight;
    private boolean weighed;

    public RobberGang(ServerLevel level, PasserRoute route, ServerPlayer due) {
        super(PasserKind.ROBBERS, level, route);
        strong = RobberRules.strong(trueQi(due), level.getRandom().nextDouble());
    }

    private static boolean trueQi(ServerPlayer player) {
        return CrisisEncounters.current(player).filter(record -> record.getTrueQi()).isPresent();
    }

    @Override
    public boolean embark() {
        var start = threshold();
        if (start.isEmpty()) {
            return false;
        }
        List<BlockPos> taken = new ArrayList<>(List.of(start.get()));
        for (int i = 0; i < LACKEYS; i++) {
            HumanoidTravels.beside(level(), start.get(), taken).ifPresent(taken::add);
        }
        for (int i = 0; i < taken.size(); i++) {
            var tier = i > 0 ? HumanoidTier.MORTAL : strong ? HumanoidTier.TRUE_QI : HumanoidTier.WANDERING_QI;
            var mob = send(taken.get(i), new HumanoidVisitors.Guest<>(EntityTypes.VINDICATOR, tier), 1);
            if (mob.isEmpty()) {
                break;
            }
            SKINS.get(i).dress(mob.get());
            (i == 0 ? PasserArms.SABER : PasserArms.STAFF).hand(mob.get());
            PasserActs.cast(mob.get());
            PasserReactions.ROBBERS.assign(mob.get(), id().toString());
            mob.get().setCustomName(Component.translatable(KEY + (i == 0 ? "name" : "lackey")));
        }
        // 三个人缺一个也不成一伙，全撤掉，这一拨当没来。
        if (members().size() <= LACKEYS) {
            dismiss();
            return false;
        }
        boss = members().getFirst();
        return true;
    }

    /** 说话的人：头目，他不在了就是还站着的随便哪个。 */
    private Mob leader() {
        return standing().getFirst();
    }

    private List<Mob> standing() {
        return members().stream().filter(Mob::isAlive).toList();
    }

    @Override
    protected void step() {
        if (stage == Stage.FIGHTING) {
            fight();
            return;
        }
        // 有人正跟别的什么打着，等他打完再说。
        if (standing().isEmpty() || stage == Stage.DONE || standing().stream().anyMatch(this::straying)) {
            return;
        }
        if (stage != Stage.ROAMING && (victim.isRemoved() || !victim.isAlive())) {
            walkOn();
            return;
        }
        switch (stage) {
            case ROAMING -> look();
            case CLOSING -> close();
            case PROVOKED -> {
                if (level().getGameTime() >= until) {
                    strike();
                }
            }
            default -> { }
        }
    }

    private void look() {
        Mob leader = leader();
        if (PasserActs.busy(leader)) {
            return;
        }
        for (ServerPlayer player : level().players()) {
            if (player.isSpectator() || player.isCreative() || player.distanceTo(leader) > NOTICE
                    || !leader.hasLineOfSight(player) || StoryEncounters.busy(player)) {
                continue;
            }
            if (RobberRules.dreads(StoryEncounters.morality(player))) {
                say(leader, player, KEY + "recognized");
                stage = Stage.DONE;
                return;
            }
            victim = player;
            onward = HumanoidTravels.ahead(leader.getUUID());
            stage = Stage.CLOSING;
            until = level().getGameTime() + CLOSE_IN;
            say(leader, player, KEY + "hail");
            close();
            return;
        }
        if (!weighed && leader == boss && level().players().stream().anyMatch(player -> !player.isSpectator()
                && player.distanceTo(boss) <= SPOTTED && boss.hasLineOfSight(player))) {
            weigh();
        }
    }

    /** 喽啰围着看，头目把刚抢来的钱袋掂一掂、揣好，再一起往前走。认栽时扔下的就是这些钱。 */
    private void weigh() {
        weighed = true;
        float heading = boss.getYRot();
        for (Mob mob : standing()) {
            HumanoidTravels.pause(mob.getUUID(), mob == boss ? standing().getLast() : boss);
            PasserActs.idle(mob, mob == boss ? "robber" : "lackey");
        }
        // 头目还朝着走的方向：转过去对着喽啰，前头的人只看得见他的背，看不见钱袋。
        boss.setYRot(heading);
        boss.setYHeadRot(heading);
        boss.setYBodyRot(heading);
        PasserActs.cue(boss, "robber_weigh", TAKES,
                () -> PasserProps.hold(boss, EquipmentSlot.OFFHAND, PasserItems.MONEY_POUCH));
        PasserActs.gesture(boss, "robber_weigh", TUCKS, () -> PasserProps.empty(boss, EquipmentSlot.OFFHAND));
        PasserActs.then(boss, () -> standing().forEach(mob -> {
            PasserActs.idle(mob, "");
            HumanoidTravels.resume(mob.getUUID());
        }));
    }

    private void close() {
        double distance = leader().distanceTo(victim);
        if (distance <= FACING) {
            for (Mob mob : standing()) {
                HumanoidTravels.pause(mob.getUUID(), victim);
                PasserActs.idle(mob, mob == boss ? "robber" : "lackey");
            }
            confront();
            return;
        }
        if (distance > LightFight.SHAKEN || level().getGameTime() >= until) {
            say(leader(), victim, KEY + "gave_up");
            walkOn();
            return;
        }
        // 朝人走过去；这时人没了，他们就接着走原来的路。
        int side = 1;
        for (Mob mob : standing()) {
            BlockPos goal = victim.blockPosition();
            if (mob != leader()) {
                goal = flank(leader(), victim, side, FLANK);
                side = -side;
            }
            HumanoidTravels.detour(mob.getUUID(), goal, new HumanoidTravels.Journey(rest(), 1));
        }
    }

    private void confront() {
        if (StoryEncounters.renown(victim) >= FameRules.Tier.FAMED.floor) {
            say(leader(), victim, KEY + "heard_of");
            wave();
            return;
        }
        standing().forEach(mob -> PasserActs.gesture(mob, mob == boss ? "robber_block" : "lackey_jeer"));
        say(leader(), victim, KEY + "strike");
        provoke(WARNING);
    }

    /** 过 delay 刻动手。 */
    private void provoke(int delay) {
        standing().forEach(PasserActs::stay);
        stage = Stage.PROVOKED;
        until = level().getGameTime() + delay;
    }

    private void strike() {
        List<Mob> gang = standing();
        gang.forEach(PasserActs::drop);
        PasserProps.empty(boss, EquipmentSlot.OFFHAND);
        // 头目先倒了，剩下的不再动手，各自走远。
        if (gang.getFirst() != boss) {
            stage = Stage.DONE;
            gang.forEach(mob -> HumanoidTravels.resume(mob.getUUID()));
            return;
        }
        if (leader().distanceTo(victim) > TURNED) {
            say(leader(), victim, KEY + "chase");
        }
        fight = LightFight.open(victim, PARTY, gang);
        stage = fight == null ? Stage.DONE : Stage.FIGHTING;
    }

    private void fight() {
        switch (fight.look()) {
            case ONGOING -> { }
            case BROKEN -> {
                say(boss, victim, KEY + "yield");
                Purse.drop(boss);
                // 喽啰捂着肋往后退几步，然后一伙人一起走远。
                fight.surrender(members().stream().filter(mob -> mob != boss).toList(), "lackey_limp_off");
            }
            case YIELDED -> {
                finish();
                won();
            }
            case SHAKEN_OFF -> {
                say(boss, victim, KEY + "gave_up");
                finish();
            }
            case SLAIN -> won();
            // 人死在他们手里、下线了：来犯那一层已经让他们撤了。
            case VOID, DOWNED -> stage = Stage.DONE;
        }
    }

    private void finish() {
        fight.close();
        stage = Stage.DONE;
    }

    private void won() {
        stage = Stage.DONE;
        StoryEncounters.book(victim, new StoryEncounters.Deed("passerby/" + id(), "robbers_beaten", BEATEN,
                "passerby.robbers_beaten", LonePasser.SMALL_DEED));
    }

    /** 头目把手一挥放行，挥完三个人一起走。 */
    private void wave() {
        PasserActs.gesture(leader(), "robber_wave");
        stage = Stage.DONE;
        PasserActs.then(leader(), this::walkOn);
    }

    /** 前头还没走的路；只剩一个路点时从头算，走到头他们自己会散。 */
    private List<BlockPos> rest() {
        return onward.size() > 1 ? onward : route().points();
    }

    /** 不找他了，接着走原来的路。 */
    private void walkOn() {
        stage = Stage.DONE;
        for (Mob mob : standing()) {
            PasserActs.drop(mob);
            HumanoidTravels.reroute(mob.getUUID(), new HumanoidTravels.Journey(rest(), 1));
            HumanoidTravels.resume(mob.getUUID());
        }
    }

    @Override
    public void talk(ServerPlayer player, Mob mob) {
        // 劫道的没什么好谈。
    }

    @Override
    public void struck(Mob mob, Entity attacker) {
        // 谁先动手就跟谁打，亮相做到一半也不等了；已经打着、已经在撤的不重来。
        if (stage != Stage.FIGHTING && takesOn(mob, attacker)) {
            victim = (ServerPlayer) attacker;
            provoke(0);
        }
    }

    /** 头目还在，又是玩家动的手：一伙人正经跟他打一场。头目没了的、被怪打的各自还手。 */
    private boolean takesOn(Mob mob, Entity attacker) {
        return attacker instanceof ServerPlayer player && !player.isCreative() && boss.isAlive()
                && HumanoidTravels.phase(mob.getUUID()).isPresent();
    }

    @Override
    protected boolean defends(Mob mob, LivingEntity attacker) {
        return stage == Stage.FIGHTING || takesOn(mob, attacker);
    }

    @Override
    public void slain(Mob mob, ServerPlayer killer) {
        // 拦路抢钱的，杀了不记恶。人都倒光了这一拨就散，等不到下一秒，头目一倒当场记账。
        if (mob == boss && stage == Stage.FIGHTING) {
            won();
        }
    }

    @Override
    public boolean engages(ServerPlayer player) {
        return player == victim && stage != Stage.ROAMING && stage != Stage.DONE;
    }
}
