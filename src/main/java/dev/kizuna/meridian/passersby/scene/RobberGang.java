package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PasserArms;
import dev.kizuna.meridian.passersby.PasserItems;
import dev.kizuna.meridian.passersby.PasserProps;
import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PasserSkins;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.RoadTimeline;
import dev.kizuna.meridian.passersby.api.RoadCallers;
import dev.kizuna.meridian.passersby.api.RoadCargo;
import dev.kizuna.meridian.passersby.api.RoadPass;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.RobberRules;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.meridian.story.server.FameRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/**
 * 劫道的：一个头目带两个喽啰，看见人就围上来，横刀一亮就动手，下的是死手。
 * 还没看见人的时候，头目会停下来掂刚抢来的钱袋，远远就看得出是什么人。
 * 名气大的他们认得，自己让路；甩开了不再追。头目伤重了认栽，扔下钱袋跑。
 * 跑掉的头目记着是谁打的他，过几日多带两个人回来堵一次，不看名气；只这一次，再输了不再来，那一带也不再拦这个人。
 * 求了饶还被杀的，有人看见，过几日他兄弟带人来寻仇。哪一日来、杀了头目以后路上清静多久，由 {@link RoadTimeline} 记着。
 * 人带着别的仓登记过的货（{@link RoadCargo}），先开口要货，放下就不打；人死了、货放下了都归头目，打倒他能拿回来。
 */
public final class RobberGang extends PasserGroup {
    private static final String KEY = "passer." + PassersbyMod.MOD_ID + "." + PasserKind.ROBBERS.key() + ".";
    /** 开打走来犯的轻场，这是它认的队伍表。 */
    static final String PARTY = PassersbyMod.MOD_ID + ":road_robbers";
    private static final int LACKEYS = 2;
    /** 回来堵人时带的。 */
    private static final int BACKERS = 4;
    private static final List<PasserSkins> SKINS = List.of(PasserSkins.ROBBER_BOSS, PasserSkins.ROBBER_LACKEY,
            PasserSkins.ROBBER_LACKEY_2);
    /** 回来时多带的两个，穿剧情那边的贼。 */
    private static final List<String> EXTRAS = List.of("bandit_5", "bandit_6");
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
    private static final int SPREAD = 2;
    private static final double TURNED = 9;
    private static final int CLOSE_IN = 400;
    /** 横刀拦路那一下做完才动手，人有这么多刻可以跑。 */
    private static final int WARNING = 40;
    private static final int BEATEN = 2;
    /** 开口要货，等这么久没回话就当不给。 */
    private static final int PONDER = 200;

    private enum Stage { ROAMING, CLOSING, PARLEY, PROVOKED, FIGHTING, DONE }

    private final boolean strong;
    /** 冲着谁来的哪一拨；平常过路的为空。 */
    private final String call;
    /** 为哪一件事来的。 */
    private final String event;
    private final ServerPlayer sought;
    private RoadCargo.Taken loot;
    private UUID owner;
    private Stage stage = Stage.ROAMING;
    private Mob boss;
    private ServerPlayer victim;
    private List<BlockPos> onward = List.of();
    private long until;
    private LightFight fight;
    private boolean weighed;
    /** 头目已经求了饶。 */
    private boolean begged;
    /** 头目死在冲着的那个人手里。 */
    private boolean slayer;

    public RobberGang(ServerLevel level, PasserRoute route, ServerPlayer due) {
        this(level, route, due, "", "");
    }

    private RobberGang(ServerLevel level, PasserRoute route, ServerPlayer due, String call, String event) {
        super(PasserKind.ROBBERS, level, route);
        this.call = call;
        this.event = event;
        sought = call.isEmpty() ? null : due;
        strong = RobberRules.strong(trueQi(due), level.getRandom().nextDouble());
    }

    /** 登记冲着人来的三拨：回来堵人的、替兄弟寻仇的、冲着货来的。 */
    public static void define() {
        RoadCallers.define(RoadCallers.ROBBER_RETURN, scene(RoadCallers.ROBBER_RETURN, BACKERS + 1));
        RoadCallers.define(RoadCallers.ROBBER_KIN, scene(RoadCallers.ROBBER_KIN, BACKERS + 1));
        RoadCallers.define(RoadCallers.CARGO_ROBBERS, scene(RoadCallers.CARGO_ROBBERS, LACKEYS + 1));
    }

    private static RoadCallers.Scene scene(String key, int bodies) {
        return new RoadCallers.Scene() {
            @Override
            public PasserGroup come(ServerLevel level, PasserRoute route, ServerPlayer player, String event) {
                return new RobberGang(level, route, player, key, event);
            }

            @Override
            public int bodies() {
                return bodies;
            }

            @Override
            public boolean dangerous() {
                return true;
            }
        };
    }

    /** 是不是上回跑掉的那个带人回来了。 */
    private boolean avenging() {
        return call.equals(RoadCallers.ROBBER_RETURN);
    }

    /** 是不是死了的头目的兄弟。 */
    private boolean kin() {
        return call.equals(RoadCallers.ROBBER_KIN);
    }

    /** 为仇来的，不为钱：不怕名气，不停下来数钱。 */
    private boolean vengeful() {
        return avenging() || kin();
    }

    /** 这一拨自己的话写在哪一段。 */
    private String lines() {
        return KEY + (avenging() ? "return." : kin() ? "kin." : "");
    }

    private int lackeys() {
        if (vengeful()) {
            return BACKERS;
        }
        // 新来的一伙人手还没凑齐。
        return RoadTimeline.thin(level(), route().points().getFirst()) ? LACKEYS - 1 : LACKEYS;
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
        int lackeys = lackeys();
        for (int i = 0; i < lackeys; i++) {
            HumanoidTravels.beside(level(), start.get(), taken).ifPresent(taken::add);
        }
        for (int i = 0; i < taken.size(); i++) {
            var tier = i > 0 ? HumanoidTier.MORTAL : strong ? HumanoidTier.TRUE_QI : HumanoidTier.WANDERING_QI;
            var mob = send(taken.get(i), new HumanoidVisitors.Guest<>(EntityTypes.VINDICATOR, tier), 1);
            if (mob.isEmpty()) {
                break;
            }
            if (i < SKINS.size()) {
                SKINS.get(i).dress(mob.get());
            } else {
                StorySkins.dress(mob.get(), EXTRAS.get(i - SKINS.size()));
            }
            (i == 0 ? PasserArms.SABER : PasserArms.STAFF).hand(mob.get());
            PasserActs.cast(mob.get());
            PasserReactions.ROBBERS.assign(mob.get(), id().toString());
            mob.get().setCustomName(Component.translatable(KEY + (i == 0 ? "name" : "lackey")));
        }
        // 缺一个也不成一伙，全撤掉，这一拨当没来。
        if (members().size() <= lackeys) {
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
            case PARLEY -> {
                if (level().getGameTime() >= until || leader().distanceTo(victim) > LightFight.SHAKEN) {
                    refused();
                }
            }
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
            // 冲着谁来的只找谁。
            if (sought != null && !sought.getUUID().equals(player.getUUID())) {
                continue;
            }
            if (!vengeful() && RoadTimeline.truce(player)) {
                say(leader, player, KEY + "truce");
                stage = Stage.DONE;
                return;
            }
            var pass = vengeful() ? Optional.<Component>empty() : RoadPass.line(player);
            if (pass.isPresent()) {
                say(leader, player, pass.get());
                stage = Stage.DONE;
                return;
            }
            if (!vengeful() && RobberRules.dreads(StoryEncounters.morality(player))) {
                say(leader, player, KEY + "recognized");
                stage = Stage.DONE;
                return;
            }
            victim = player;
            onward = HumanoidTravels.ahead(leader.getUUID());
            stage = Stage.CLOSING;
            until = level().getGameTime() + CLOSE_IN;
            if (sought != null) {
                RoadCallers.met(player, call, event, culprit());
            }
            say(leader, player, lines() + "hail");
            close();
            return;
        }
        // 专程来堵人的不会停下来数钱。
        if (sought == null && !weighed && leader == boss && level().players().stream().anyMatch(player -> !player.isSpectator()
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
        int rank = 0;
        for (Mob mob : standing()) {
            BlockPos goal = victim.blockPosition();
            if (mob != leader()) {
                goal = flank(leader(), victim, side, FLANK + rank++ / 2 * SPREAD);
                side = -side;
            }
            HumanoidTravels.detour(mob.getUUID(), goal, new HumanoidTravels.Journey(rest(), 1));
        }
    }

    private void confront() {
        if (!vengeful() && StoryEncounters.renown(victim) >= FameRules.Tier.FAMED.floor) {
            say(leader(), victim, KEY + "heard_of");
            outcome(RoadCallers.AWED);
            wave();
            return;
        }
        if (boss.isAlive() && RoadCargo.carrying(victim)) {
            demand();
            return;
        }
        threaten();
    }

    private void threaten() {
        standing().forEach(mob -> PasserActs.gesture(mob, mob == boss ? "robber_block" : "lackey_jeer"));
        say(leader(), victim, lines() + "strike");
        provoke(WARNING);
    }

    /** 看见货了：先要货。 */
    private void demand() {
        stage = Stage.PARLEY;
        until = level().getGameTime() + PONDER;
        PasserActs.gesture(boss, "robber_eye_cargo");
        say(boss, victim, KEY + "cargo.demand");
        StoryEncounters.offer(victim, List.of(option("hand_over"), option("refuse")), choice -> {
            if (stage != Stage.PARLEY) {
                return;
            }
            if (choice == 0 && boss.isAlive() && boss.distanceTo(victim) <= LightFight.SHAKEN) {
                seize();
            } else {
                refused();
            }
        });
    }

    private static StoryEncounters.Option option(String act) {
        return new StoryEncounters.Option(KEY + "option." + act, KEY + "option." + act + "_hint");
    }

    private void refused() {
        StoryEncounters.withdraw(victim);
        threaten();
    }

    /** 他把货放下了：头目收进背囊，一伙人走，不打。 */
    private void seize() {
        if (!loot(victim, RoadCargo.Loss.HANDED_OVER)) {
            threaten();
            return;
        }
        stage = Stage.DONE;
        say(boss, victim, KEY + "cargo.taken");
        outcome(RoadCallers.PAID);
        PasserActs.gesture(boss, "robber_seize_crate");
        PasserActs.then(boss, this::walkOn);
    }

    /** 把货从他身上拿到头目背囊里；他身上没有了、头目装不下时为假。 */
    private boolean loot(ServerPlayer player, RoadCargo.Loss how) {
        var bag = MobInventories.open(boss);
        if (loot != null || bag.snapshot().stream().noneMatch(ItemStack::isEmpty)) {
            return false;
        }
        loot = RoadCargo.take(player, boss.getUUID(), how).orElse(null);
        if (loot == null) {
            return false;
        }
        owner = player.getUUID();
        bag.insert(loot.cargo().copy());
        return true;
    }

    /** 认栽时连货一起放下。 */
    private void unload() {
        if (loot == null) {
            return;
        }
        var bag = MobInventories.open(boss);
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            if (ItemStack.isSameItemSameComponents(bag.peek(slot), loot.cargo())) {
                boss.spawnAtLocation(level(), bag.extract(slot, loot.cargo().getCount()));
                fallen();
                return;
            }
        }
        throw new IllegalStateException("头目背囊里没有抢来的货：" + loot.cargo());
    }

    /** 货落地了，告诉它归的那个仓。 */
    private void fallen() {
        ServerPlayer player = level().getServer().getPlayerList().getPlayer(owner);
        if (player != null) {
            loot.source().dropped(player, loot.cargo());
        }
        loot = null;
    }

    @Override
    public void falling(ServerPlayer player) {
        if (player != victim || stage != Stage.FIGHTING) {
            return;
        }
        outcome(RoadCallers.LOST);
        if (boss.isAlive()) {
            loot(player, RoadCargo.Loss.KILLED);
        }
    }

    @Override
    public void died(Mob mob) {
        if (mob != boss) {
            return;
        }
        // 背囊里的东西随他一起落地。
        if (loot != null) {
            fallen();
        }
        if (sought != null) {
            // 杀他的是不是冲着的那个人；还没照面就死了的，上回的仇也作废。
            RoadCallers.outcome(sought, call, slayer ? RoadCallers.SLAIN : RoadCallers.FELL, boss.blockPosition());
            if (vengeful()) {
                RoadCallers.forget(present(sought), call, event);
            }
        }
        RoadTimeline.died(level().getServer(), culprit());
    }

    /** 他现在的身体；死过一回换了身体、又没下线的话不是手里这份。 */
    private ServerPlayer present(ServerPlayer player) {
        ServerPlayer now = level().getServer().getPlayerList().getPlayer(player.getUUID());
        return now == null ? player : now;
    }

    /** 和冲着的那个人有了结果；跟旁人打出来的不算。 */
    private void outcome(String outcome) {
        if (sought != null && sought.getUUID().equals(victim.getUUID())) {
            RoadCallers.outcome(victim, call, outcome, boss.blockPosition());
        }
    }

    /** 领头的是谁：带人回来的用上回那个头目的编号，写在事件编号中间那段；别的就是眼前这个。 */
    private UUID culprit() {
        String[] parts = event.split("/");
        if (avenging() && parts.length == 3) {
            try {
                return UUID.fromString(parts[1]);
            } catch (IllegalArgumentException notHim) {
                // 别的仓为别的事派他来的，案号不是人。
            }
        }
        return boss.getUUID();
    }

    /** 头目带伤跑了，记住这个人。为仇来过的不再记；几个头目各记各的。 */
    private void resent() {
        if (!vengeful()) {
            RoadTimeline.spared(victim, boss.getUUID(), boss.blockPosition());
        }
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
                begged = true;
                say(boss, victim, lines() + "yield");
                Purse.drop(boss);
                unload();
                // 喽啰捂着肋往后退几步，然后一伙人一起走远。
                fight.surrender(members().stream().filter(mob -> mob != boss).toList(), "lackey_limp_off");
            }
            case YIELDED -> {
                finish();
                won();
                resent();
                outcome(RoadCallers.SPARED);
            }
            case SHAKEN_OFF -> {
                say(boss, victim, KEY + "gave_up");
                finish();
            }
            case SLAIN -> won();
            // 人死在他们手里、下线了：来犯那一层已经让他们撤了。
            case VOID -> stage = Stage.DONE;
            case DOWNED -> {
                outcome(RoadCallers.LOST);
                stage = Stage.DONE;
            }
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
            if (stage == Stage.PARLEY) {
                StoryEncounters.withdraw(victim);
            }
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
        slayer |= mob == boss && sought != null && killer.getUUID().equals(sought.getUUID());
        if (mob == boss) {
            List<String> saw = standing().stream().filter(other -> other != boss).map(Mob::getStringUUID).toList();
            RoadTimeline.slain(killer, culprit(), boss.blockPosition(), begged, saw, call, event);
        }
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
