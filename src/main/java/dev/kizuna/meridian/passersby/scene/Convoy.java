package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.merchants.api.TravellingStalls;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PasserArms;
import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.api.StoryEncounters.Option;
import dev.kizuna.meridian.story.fabric.StorySkins;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.equine.Mule;
import net.minecraft.world.entity.monster.Enemy;

/**
 * 走官道的镖队：一名镖师在前，商人牵着驮货的骡子走中间，另一名镖师押后。叫住商人能看货、能搭伴同走一段；
 * 同走时有怪打你，镖师会帮手。动了他们任何一个，连同那匹骡子，镖师就还手，商人护着货求饶、再打就跑。
 */
public final class Convoy extends PasserGroup {
    private static final String KEY = "passer." + PassersbyMod.MOD_ID + "." + PasserKind.CONVOY.key() + ".";
    private static final Identifier WARES = Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "convoy");
    /** 这匹骡子是镖队的；重进服后没人认领就收掉。 */
    private static final String MULE_TAG = PassersbyMod.MOD_ID + ".convoy_mule";
    private static final List<String> GUARDS = List.of("escort_guard_2", "escort_guard_3");
    /** 约每秒 1.25 格，牵着牲口走不快；步子和 idle_passer_convoy_lead 的步速对上。 */
    private static final double PACE = 0.3125;
    /** 前后两人隔这么远：头一个数是商人跟领头的，后一个是押后的跟商人，中间还走着骡子。近了一格就站住等，拉开了再走。 */
    private static final double MERCHANT_GAP = 4;
    private static final double REAR_GAP = 6.5;
    private static final double NEAR = 8;
    private static final double GONE = 8;
    private static final int PONDER = 600;
    /** 看货再久也不过这么多刻。 */
    private static final int BROWSE = 2_400;
    /** 绳子够得着、绷断以前。 */
    private static final double ROPE = 7;
    private static final double TAUT = 10;
    /** 离牵它的人这么远，骡子自己迈步跟上：绳子绷紧以后原版只硬拖，不转身，会倒着被拖走。 */
    private static final double SLACK = 3.5;
    private static final double TROT = 1.2;
    /** 骡子没人管了，离人这么远又没人看见才收。 */
    private static final double FORGOTTEN = 24;
    /** 同走的人在这么近才说话，落下这么远满 LAGGED 秒就算散了。 */
    private static final double BESIDE = 12;
    private static final double BEHIND = 24;
    private static final int LAGGED = 10;
    private static final int CHAT_EVERY = 400;
    private static final int CHATS = 5;
    /** 同走的人挨打以后这么多刻内，镖师会过去。 */
    private static final int FRESH = 60;
    private static final int SLAIN = -12;

    /** 在场的骡子，和它是哪一队的。 */
    private static final Map<UUID, Convoy> MULES = new HashMap<>();
    private static final List<Mule> STRAYS = new ArrayList<>();

    private final Set<UUID> seen = new HashSet<>();
    private Mob front;
    private Mob merchant;
    private Mob rear;
    private Mule mule;
    /** 离前头的人太近、站着等他走远的。 */
    private final Set<Mob> waiting = new HashSet<>();
    /** 商人动过身了。 */
    private boolean underway;
    private ServerPlayer company;
    private long leaveAt;
    private boolean browsing;
    private ServerPlayer companion;
    private int chats;
    private long chatAt;
    private int lagged;

    public Convoy(ServerLevel level, PasserRoute route) {
        super(PasserKind.CONVOY, level, route);
    }

    public static void register() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            // 加载回调里不直接删实体，本刻末尾再清。
            if (entity instanceof Mule stray && stray.entityTags().contains(MULE_TAG) && !MULES.containsKey(stray.getUUID())) {
                STRAYS.add(stray);
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            MULES.remove(entity.getUUID());
            // 牵绳的人走远消失了：先解开，不然原版会把拴绳掉在地上。
            MULES.values().stream().filter(convoy -> convoy.mule.getLeashHolder() == entity).toList()
                    .forEach(convoy -> convoy.mule.removeLeash());
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            STRAYS.forEach(Convoy::remove);
            STRAYS.clear();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            MULES.clear();
            STRAYS.clear();
        });
    }

    private static void remove(Mule mule) {
        mule.removeLeash();
        mule.discard();
    }

    @Override
    public boolean embark() {
        var start = threshold();
        if (start.isEmpty()) {
            return false;
        }
        List<BlockPos> taken = new ArrayList<>(List.of(start.get()));
        for (int i = 0; i < PasserKind.CONVOY.bodies() - 1; i++) {
            HumanoidTravels.beside(level(), start.get(), taken).ifPresent(taken::add);
        }
        if (taken.size() < PasserKind.CONVOY.bodies()) {
            return false;
        }
        var guard = new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, HumanoidTier.WANDERING_QI);
        front = send(taken.get(0), guard, PACE).orElse(null);
        merchant = front == null ? null
                : send(taken.get(1), new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, null), PACE).orElse(null);
        rear = merchant == null ? null : send(taken.get(2), guard, PACE).orElse(null);
        mule = rear == null ? null : EntityTypes.MULE.create(level(), EntitySpawnReason.EVENT);
        if (mule == null) {
            dismiss();
            return false;
        }
        dress(front, GUARDS.getFirst(), "guard", PasserReactions.CONVOY_GUARD);
        dress(merchant, "traveling_merchant", "name", PasserReactions.CONVOY);
        dress(rear, GUARDS.getLast(), "guard", PasserReactions.CONVOY_GUARD);
        PasserArms.SABER.hand(front);
        PasserArms.SABER.hand(rear);
        load(taken.get(3));
        // 领头的先走，后面的一个接一个跟上，队伍才拉得开。
        HumanoidTravels.pause(merchant.getUUID(), front);
        HumanoidTravels.pause(rear.getUUID(), front);
        waiting.addAll(List.of(merchant, rear));
        return true;
    }

    private void dress(Mob mob, String skin, String name, PasserReactions reaction) {
        StorySkins.dress(mob, skin);
        PasserActs.cast(mob);
        reaction.assign(mob, id().toString());
        mob.setCustomName(Component.translatable(KEY + name));
    }

    private void load(BlockPos feet) {
        mule.snapTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, merchant.getYRot(), 0);
        mule.setTamed(true);
        mule.setChest(true);
        mule.setPersistenceRequired();
        mule.addTag(MULE_TAG);
        MULES.put(mule.getUUID(), this);
        level().addFreshEntity(mule);
        rope();
    }

    @Override
    public boolean has(Mob mob) {
        return super.has(mob) || mob == mule;
    }

    @Override
    protected boolean lingering() {
        if (mule == null || !mule.isAlive()) {
            return false;
        }
        boolean near = level().players().stream().anyMatch(player -> player.distanceTo(mule) < FORGOTTEN);
        if (near || !HumanoidTravels.unseen(level(), mule.blockPosition())) {
            return true;
        }
        remove(mule);
        return false;
    }

    @Override
    protected void dismissed() {
        if (mule != null && !mule.isRemoved()) {
            remove(mule);
        }
    }

    private Stream<Mob> people() {
        return Stream.of(front, merchant, rear).filter(Mob::isAlive);
    }

    private Stream<Mob> guards() {
        return Stream.of(front, rear).filter(Mob::isAlive);
    }

    @Override
    protected void step() {
        march();
        rope();
        if (company != null) {
            converse();
            return;
        }
        if (companion != null) {
            accompany();
        }
        if (!merchant.isAlive() || straying(merchant) || companion != null) {
            return;
        }
        for (ServerPlayer player : level().players()) {
            if (front.isAlive() && !player.isSpectator() && player.distanceTo(front) <= NEAR
                    && front.hasLineOfSight(player) && seen.add(player.getUUID())) {
                say(front, player, KEY + "passing");
            }
        }
    }

    private void march() {
        if (company != null) {
            return;
        }
        follow(merchant, front, MERCHANT_GAP);
        follow(rear, merchant.isAlive() ? merchant : front, REAR_GAP);
        underway |= !waiting.contains(merchant);
    }

    /** mob 跟在 ahead 后头，隔着 gap 走。前头的人没了、跑开了，就自己走自己的。 */
    private void follow(Mob mob, Mob ahead, double gap) {
        if (!mob.isAlive() || straying(mob)) {
            waiting.remove(mob);
            return;
        }
        boolean alone = !ahead.isAlive() || ahead.isRemoved() || straying(ahead)
                || HumanoidTravels.phase(ahead.getUUID()).isEmpty();
        double apart = mob.distanceTo(ahead);
        if (waiting.contains(mob)) {
            if (alone || apart >= gap) {
                waiting.remove(mob);
                HumanoidTravels.resume(mob.getUUID());
            }
        } else if (!alone && apart < gap - 1) {
            waiting.add(mob);
            HumanoidTravels.pause(mob.getUUID(), ahead);
        }
    }

    /** 谁牵骡子：商人；他没了、正躲着，换押后的、领头的。 */
    private Optional<Mob> leader() {
        return Stream.of(merchant, rear, front).filter(mob -> mob.isAlive() && !straying(mob)
                && !HumanoidVisitors.withdrawing(mob)).findFirst();
    }

    private void rope() {
        if (!mule.isAlive()) {
            people().forEach(mob -> PasserActs.gait(mob, ""));
            return;
        }
        Mob leader = leader().orElse(null);
        people().filter(mob -> mob != leader).forEach(mob -> PasserActs.gait(mob, ""));
        if (leader == null) {
            mule.removeLeash();
            return;
        }
        double distance = mule.distanceTo(leader);
        if (mule.getLeashHolder() == leader) {
            // 绷断了拴绳会掉在地上，所以赶在前头自己松手。
            if (distance > TAUT) {
                mule.removeLeash();
            } else if (distance > SLACK) {
                mule.getNavigation().moveTo(leader, TROT);
            }
        } else if (distance <= ROPE) {
            mule.setLeashedTo(leader, true /* broadcast */);
        } else {
            mule.removeLeash();
            mule.getNavigation().moveTo(leader, TROT);
        }
        PasserActs.gait(leader, mule.isLeashed() ? "convoy_lead" : "");
    }

    @Override
    public void talk(ServerPlayer player, Mob mob) {
        if (mob == front || mob == rear) {
            say(mob, player, KEY + (!merchant.isAlive() ? "guard.bereft" : mob == front ? "guard.front" : "guard.rear"));
            return;
        }
        if (company != null || !merchant.isAlive() || !underway
                || people().anyMatch(this::straying) || HumanoidTravels.phase(merchant.getUUID()).isEmpty()) {
            return;
        }
        seen.add(player.getUUID());
        waiting.clear();
        people().forEach(each -> {
            PasserActs.stay(each);
            HumanoidTravels.pause(each.getUUID(), player);
        });
        PasserActs.idle(merchant, "convoy_rest");
        company = player;
        browsing = false;
        leaveAt = level().getGameTime() + PONDER;
        say(merchant, player, KEY + "greet");
        List<String> choices = companion == null ? List.of("goods", "join", "leave") : List.of("goods", "leave");
        StoryEncounters.offer(player, choices.stream().map(act -> new Option(KEY + "option." + act,
                KEY + "option." + act + "_hint")).toList(), choice -> {
                    if (company == player && merchant.isAlive() && player.distanceTo(merchant) <= GONE) {
                        act(player, choices.get(choice));
                    }
                });
    }

    private void act(ServerPlayer player, String act) {
        switch (act) {
            case "goods" -> {
                if (!TravellingStalls.greet(player, merchant, WARES)) {
                    part();
                    return;
                }
                browsing = true;
                leaveAt = level().getGameTime() + BROWSE;
                PasserActs.gesture(merchant, "convoy_show");
            }
            case "join" -> {
                say(merchant, player, KEY + "join");
                companion = player;
                chats = 0;
                lagged = 0;
                chatAt = level().getGameTime() + CHAT_EVERY;
                part();
            }
            case "leave" -> {
                say(merchant, player, KEY + "farewell");
                part();
            }
            default -> throw new IllegalStateException("没有这个选项：" + act);
        }
    }

    /** 站着说话、看货：说完了、走开了、等久了就接着赶路。 */
    private void converse() {
        boolean left = company.isRemoved() || !company.isAlive() || !merchant.isAlive()
                || company.distanceTo(merchant) > GONE || level().getGameTime() >= leaveAt;
        if (left || browsing && !TravellingStalls.trading(company, merchant)) {
            part();
        }
    }

    private void part() {
        hush();
        PasserActs.then(merchant, this::walkOn);
    }

    /** 话头断了：没点的按钮收回。 */
    private void hush() {
        if (company == null) {
            return;
        }
        StoryEncounters.withdraw(company);
        TravellingStalls.close(company, merchant);
        company = null;
        browsing = false;
    }

    private void walkOn() {
        waiting.clear();
        people().filter(mob -> !straying(mob)).forEach(mob -> {
            PasserActs.idle(mob, "");
            HumanoidTravels.resume(mob.getUUID());
        });
    }

    /** 搭伴走着：隔一阵闲聊一句，有怪打他就帮手，聊完了道声谢各走各的。 */
    private void accompany() {
        ServerPlayer friend = companion;
        lagged = friend.distanceTo(merchant) > BEHIND ? lagged + 1 : 0;
        if (friend.isRemoved() || !friend.isAlive() || !merchant.isAlive() || lagged >= LAGGED) {
            companion = null;
            return;
        }
        protect(friend);
        long now = level().getGameTime();
        if (now < chatAt || people().anyMatch(this::straying) || friend.distanceTo(merchant) > BESIDE) {
            return;
        }
        chatAt = now + CHAT_EVERY;
        if (chats == CHATS) {
            say(merchant, friend, KEY + "thanks");
            companion = null;
            return;
        }
        chats++;
        Mob speaker = chats % 2 == 1 ? merchant : guards().findFirst().orElse(merchant);
        say(speaker, friend, KEY + "chat." + chats);
    }

    private void protect(ServerPlayer friend) {
        LivingEntity foe = friend.getLastHurtByMob();
        if (!(foe instanceof Enemy) || !foe.isAlive() || foe.distanceTo(merchant) > BEHIND
                || friend.tickCount - friend.getLastHurtByMobTimestamp() > FRESH) {
            return;
        }
        List<Mob> idle = guards().filter(guard -> !straying(guard)).toList();
        if (!idle.isEmpty()) {
            say(idle.getFirst(), friend, KEY + "protect");
            idle.forEach(guard -> HumanoidReactions.provoke(guard, foe));
        }
    }

    @Override
    public void struck(Mob mob, Entity attacker) {
        if (!(attacker instanceof LivingEntity foe) || foe instanceof Mob other && has(other)) {
            return;
        }
        if (foe == companion) {
            companion = null;
        }
        if (company != null) {
            hush();
            walkOn();
        }
        // 骡子自己没有反应，打它就是打镖队。
        if (mob == mule) {
            guards().filter(guard -> !straying(guard)).toList().forEach(guard -> HumanoidReactions.provoke(guard, foe));
        }
    }

    @Override
    protected void startled(Mob mob, LivingEntity attacker) {
        PasserActs.gait(mob, "");
        if (mule.getLeashHolder() == mob) {
            mule.removeLeash();
        }
    }

    @Override
    protected double pace() {
        return PACE;
    }

    @Override
    public void slain(Mob mob, ServerPlayer killer) {
        if (mob != mule) {
            StoryEncounters.book(killer, new StoryEncounters.Deed("passerby/" + mob.getUUID(), "slain", SLAIN,
                    "passerby.slain_convoy", ""));
        }
    }

    @Override
    public void died(Mob mob) {
        // 牵着的人倒了，原版下一刻会把拴绳掉在地上。
        if (mule.getLeashHolder() == mob || mob == mule) {
            mule.removeLeash();
        }
    }

    @Override
    public boolean engages(ServerPlayer player) {
        return company == player;
    }
}
