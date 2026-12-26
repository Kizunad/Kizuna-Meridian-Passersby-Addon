package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PasserArms;
import dev.kizuna.meridian.passersby.PasserItems;
import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PasserSkins;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.ChaseRules;
import dev.kizuna.meridian.passersby.rules.ChaseRules.Act;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserGroup;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.api.StoryEncounters.Option;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 被追杀的：一个人跑在前头，两个人在后面追。他有理还是理亏开场就定下；理亏的抱着带封条的包袱，追的人喊得出失主。
 * 玩家可以护着他、替他指错路、把他交出去，或者不管；不管的话追上了他挨一顿，之后还能去扶他，或者趁机搜他的身。
 */
public final class ChaseParty extends PasserGroup {
    private static final String KEY = "passer." + PassersbyMod.MOD_ID + "." + PasserKind.CHASE.key() + ".";
    private static final String PARTY = PassersbyMod.MOD_ID + ":road_chasers";
    /** 救下的人欠的人情记在这个名下。 */
    static final String FAVOR = "passersby/fugitive";
    /** 理亏的人分给帮手的东西。 */
    private static final TagKey<Item> STOLEN = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "stolen_goods"));
    private static final Logger LOGGER = LoggerFactory.getLogger(PassersbyMod.MOD_ID);
    private static final int CHASERS = 2;
    /** 收兵作罢那一段第几刻兵器插回腰里。 */
    private static final int SHEATHES = 19;
    /** 约每秒五格，跟回头跑的步幅对上。 */
    private static final double RUN = 1.25;
    /** 追的人一路辨脚印，比逃的慢，玩家才来得及听他把话说完。 */
    private static final double TRACK = 0.5;
    private static final double SAUNTER = 0.8;
    private static final double NOTICE = 16;
    private static final double CLUTCH = 4;
    private static final double CAUGHT = 7;
    /** 拿人、搜东西要走到这么近；这么久还走不到就不走了，就地了结。 */
    private static final double GRAB = 3.2;
    private static final int FLANK = 3;
    private static final int CLOSE_IN = 200;
    /** 等回话的时候，隔这么久再扯一次袖子。 */
    private static final int TUG = 120;
    private static final double LEFT = 14;
    private static final int PONDER = 600;
    /** 挨完打在地上歇这么久。 */
    private static final int SPRAWLED = 700;
    /** 指错路时，逃的人和追的人各往路的一边走出这么远。 */
    private static final int ASTRAY = 56;
    private static final int ASTRAY_STEP = 8;
    /** 追的人这么久还没走到玩家跟前，就不问了。 */
    private static final int COME_ASKING = 1200;
    /** 追杀单独算一类，不和路上的小事抢同一个名额。 */
    private static final String KIND = "passerby_chase";
    private static final int PURSE = 40;
    private static final int THANKS = 20;
    private static final int BOUNTY = 30;
    private static final double SCROLL_CHANCE = 0.1;

    private enum Stage {
        /** 还没求到人。 */
        FLEEING,
        /** 往玩家身边跑。 */
        TURNING,
        /** 停在玩家跟前，等追的人赶到。 */
        PLEADING,
        /** 逃的人已经往岔路去了，追的人正过来问。 */
        ASTRAY,
        /** 追的人到了，等玩家一句话。 */
        CONFRONTED,
        /** 没人拦了，追的人正朝他走过去。 */
        ARRESTING,
        FIGHTING,
        /** 追上了，打完走人，他坐在地上。 */
        SPRAWLED,
        DONE
    }

    private final boolean innocent;
    private final Set<UUID> refused = new HashSet<>();
    private Stage stage = Stage.FLEEING;
    private Mob fugitive;
    private ServerPlayer patron;
    private List<BlockPos> onward = List.of();
    /** 逃的人已经把追的人甩开过一段：两边从同一处现身，没拉开以前不算被追上。 */
    private boolean ahead;
    private boolean explained;
    private boolean betrayed;
    private boolean provoked;
    private boolean searched;
    private long until;
    private long tugAt;
    private Runnable arrested;
    private LightFight fight;

    public ChaseParty(ServerLevel level, PasserRoute route, boolean innocent) {
        super(PasserKind.CHASE, level, route);
        this.innocent = innocent;
    }

    @Override
    public boolean embark() {
        var start = threshold();
        if (start.isEmpty()) {
            return false;
        }
        List<BlockPos> taken = new ArrayList<>(List.of(start.get()));
        for (int i = 0; i < CHASERS; i++) {
            HumanoidTravels.beside(level(), start.get(), taken).ifPresent(taken::add);
        }
        // 最靠前的那处给逃的人：追的人走得慢，挡在他前头的话会被他一路顶着走。
        BlockPos lead = foremost(taken);
        taken.remove(lead);
        var runner = send(lead, new HumanoidVisitors.Guest<>(EntityTypes.VILLAGER, null), RUN);
        if (runner.isEmpty()) {
            return false;
        }
        fugitive = runner.get();
        PasserSkins.RUNAWAY.dress(fugitive);
        PasserActs.cast(fugitive);
        PasserActs.gait(fugitive, "runaway");
        PasserReactions.RUNAWAY.assign(fugitive, "");
        fugitive.setCustomName(Component.translatable(KEY + "name"));
        if (!innocent) {
            fugitive.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(PasserItems.SEALED_BUNDLE));
            fugitive.setDropChance(EquipmentSlot.OFFHAND, 0);
        }
        for (int i = 0; i < taken.size(); i++) {
            var tier = i == 0 ? HumanoidTier.WANDERING_QI : HumanoidTier.MORTAL;
            send(taken.get(i), new HumanoidVisitors.Guest<>(EntityTypes.VINDICATOR, tier), TRACK).ifPresent(mob -> {
                (innocent ? PasserSkins.HIRED_THUG : PasserSkins.PAWNSHOP_GUARD).dress(mob);
                (innocent ? PasserArms.THUG : PasserArms.SABER).hand(mob);
                PasserActs.cast(mob);
                PasserReactions.CHASERS.assign(mob, id().toString());
                mob.setCustomName(Component.translatable(KEY + (innocent ? "thug" : "guard")));
            });
        }
        if (members().size() <= CHASERS) {
            dismiss();
            return false;
        }
        return true;
    }

    /** 这几处里沿路最靠前的一处；一样靠前的取头一个。 */
    private BlockPos foremost(List<BlockPos> spots) {
        BlockPos from = route().points().get(route().start());
        BlockPos to = route().points().get(route().start() + 1);
        BlockPos best = spots.getFirst();
        for (BlockPos spot : spots) {
            if (along(from, to, spot) > along(from, to, best)) {
                best = spot;
            }
        }
        return best;
    }

    private static long along(BlockPos from, BlockPos to, BlockPos spot) {
        return (long) (to.getX() - from.getX()) * (spot.getX() - from.getX())
                + (long) (to.getZ() - from.getZ()) * (spot.getZ() - from.getZ());
    }

    private List<Mob> chasers() {
        return members().stream().filter(mob -> mob != fugitive && mob.isAlive()).toList();
    }

    private long now() {
        return level().getGameTime();
    }

    /** 有理没理说的话不一样的，键后面带上这一段。 */
    private String side(String line) {
        return KEY + line + (innocent ? ".innocent" : ".guilty");
    }

    @Override
    protected void step() {
        if (stage == Stage.FIGHTING) {
            fight();
            return;
        }
        if (stage == Stage.DONE) {
            return;
        }
        if (stage == Stage.SPRAWLED) {
            if (now() >= until) {
                getUp();
            }
            return;
        }
        // 追的人正跟别的什么打着，等他们打完再说。
        if (chasers().stream().anyMatch(this::straying)) {
            return;
        }
        // 往岔路去的那个早走没影了，追的人照样要来问一句。
        if (stage != Stage.ASTRAY && !fugitive.isAlive() || chasers().isEmpty()
                || stage == Stage.ASTRAY && now() >= until) {
            // 人没了，或者追的人都不在了：剩下的各走各的。
            part();
            return;
        }
        if (patron != null && (patron.isRemoved() || !patron.isAlive() || patron.distanceTo(fugitive) > LEFT
                && stage != Stage.ASTRAY && stage != Stage.TURNING && stage != Stage.ARRESTING)) {
            abandon();
        }
        if (provoked) {
            strike();
            return;
        }
        switch (stage) {
            case FLEEING -> look();
            case TURNING -> turn();
            case PLEADING -> {
                if (now() >= tugAt) {
                    tug();
                }
                track(fugitive, this::confront);
            }
            case ASTRAY -> track(patron, this::mislead);
            case CONFRONTED -> {
                if (now() >= until) {
                    seize();
                }
            }
            case ARRESTING -> closeIn();
            default -> { }
        }
    }

    private void look() {
        for (ServerPlayer player : level().players()) {
            if (!player.isSpectator() && !player.isCreative() && player.distanceTo(fugitive) <= NOTICE
                    && fugitive.hasLineOfSight(player) && !refused.contains(player.getUUID())
                    && !StoryEncounters.busy(player)) {
                patron = player;
                onward = HumanoidTravels.ahead(fugitive.getUUID());
                stage = Stage.TURNING;
                until = now() + PONDER;
                say(fugitive, player, side("cry"));
                turn();
                return;
            }
        }
        track(fugitive, this::seize);
    }

    private void turn() {
        if (fugitive.distanceTo(patron) <= CLUTCH) {
            HumanoidTravels.pause(fugitive.getUUID(), patron);
            stage = Stage.PLEADING;
            say(fugitive, patron, side("plea"));
            // 两次扯袖子之间缩着身，不垂手干站。
            PasserActs.idle(fugitive, "runaway_hide");
            tug();
            plead();
            return;
        }
        if (now() >= until || fugitive.distanceTo(patron) > LightFight.SHAKEN) {
            abandon();
            return;
        }
        toward(fugitive, patron.blockPosition(), RUN);
        track(fugitive, this::seize);
    }

    private void tug() {
        PasserActs.gesture(fugitive, "runaway_clutch");
        tugAt = now() + TUG;
    }

    /** 不求了，缩着身子等。 */
    private void cower() {
        tugAt = Long.MAX_VALUE;
        PasserActs.idle(fugitive, "runaway_hide");
    }

    private void plead() {
        List<String> acts = new ArrayList<>(List.of("protect"));
        if (!explained) {
            acts.add("ask");
        }
        acts.addAll(List.of("mislead", "hand", "ignore"));
        offer(acts, Stage.PLEADING, act -> {
            switch (act) {
                case "protect" -> {
                    say(fugitive, patron, KEY + "sheltered");
                    cower();
                }
                case "ask" -> {
                    explained = true;
                    say(fugitive, patron, side("explain"));
                    plead();
                }
                case "mislead" -> {
                    say(fugitive, patron, KEY + "slips_off");
                    PasserActs.drop(fugitive);
                    astray(fugitive, 1, RUN);
                    stage = Stage.ASTRAY;
                    until = now() + COME_ASKING;
                }
                case "hand" -> {
                    betrayed = true;
                    say(fugitive, patron, side("betrayed"));
                    cower();
                }
                default -> abandon();
            }
        });
    }

    private void offer(List<String> acts, Stage during, Consumer<String> taken) {
        ServerPlayer asked = patron;
        StoryEncounters.offer(asked, acts.stream().map(act -> new Option(KEY + "option." + act, KEY + "option." + act
                + "_hint")).toList(), choice -> {
                    if (stage == during && patron == asked && fugitive.isAlive()) {
                        taken.accept(acts.get(choice));
                    }
                });
    }

    /** 追的人往 quarry 那里赶，领头的到了跟前就都站住，接着演 then。 */
    private void track(Entity quarry, Runnable then) {
        List<Mob> chasers = chasers();
        boolean running = stage == Stage.FLEEING || stage == Stage.TURNING;
        if (chasers.getFirst().distanceTo(quarry) <= CAUGHT) {
            if (ahead || !running) {
                then.run();
            }
            return;
        }
        ahead |= running;
        // 求到人以前追的人照走原路，逃的人一停，他们也就寻着过来了。
        if (stage != Stage.FLEEING) {
            surround(chasers, quarry);
        }
    }

    /** 领头的直奔过去，另一个从边上兜过来，免得两个人叠在一处。 */
    private void surround(List<Mob> chasers, Entity quarry) {
        Mob chief = chasers.getFirst();
        toward(chief, quarry.blockPosition(), TRACK);
        chasers.stream().skip(1).forEach(mob -> toward(mob, flank(chief, quarry, 1, FLANK), TRACK));
    }

    private void toward(Mob mob, BlockPos goal, double haste) {
        HumanoidTravels.detour(mob.getUUID(), goal, new HumanoidTravels.Journey(rest(mob), haste));
    }

    /** 离开大路往一边走：side 取 1 或 −1。 */
    private void astray(Mob mob, int side, double haste) {
        BlockPos from = mob.blockPosition();
        BlockPos ahead = onward.isEmpty() ? from.east() : onward.getLast();
        double dx = ahead.getX() - from.getX();
        double dz = ahead.getZ() - from.getZ();
        double length = Math.max(1, Math.hypot(dx, dz));
        List<BlockPos> points = new ArrayList<>();
        for (int step = 1; step <= ASTRAY / ASTRAY_STEP; step++) {
            points.add(from.offset((int) Math.round(-dz / length * side * step * ASTRAY_STEP), 0,
                    (int) Math.round(dx / length * side * step * ASTRAY_STEP)));
        }
        HumanoidTravels.reroute(mob.getUUID(), new HumanoidTravels.Journey(points, haste));
        HumanoidTravels.resume(mob.getUUID());
    }

    private void mislead() {
        Mob chief = chasers().getFirst();
        say(chief, patron, side("misled"));
        chasers().forEach(mob -> astray(mob, -1, SAUNTER));
        book(Act.MISLED);
        finish();
    }

    private void confront() {
        Mob chief = chasers().getFirst();
        chasers().forEach(mob -> HumanoidTravels.pause(mob.getUUID(), fugitive));
        if (betrayed) {
            arrest(this::handOver);
            return;
        }
        stage = Stage.CONFRONTED;
        until = now() + PONDER;
        say(chief, patron, side("demand"));
        PasserActs.gesture(chief, "chaser_demand");
        offer(List.of("fight", "hand", "aside"), Stage.CONFRONTED, act -> {
            switch (act) {
                case "fight" -> {
                    say(chasers().getFirst(), patron, side("strike"));
                    provoked = true;
                }
                case "hand" -> {
                    say(fugitive, patron, side("betrayed"));
                    arrest(this::handOver);
                }
                default -> {
                    say(fugitive, patron, KEY + "forsaken");
                    seize();
                }
            }
        });
    }

    /** 追的人走到他跟前，再演 then。 */
    private void arrest(Runnable then) {
        stage = Stage.ARRESTING;
        arrested = then;
        until = now() + CLOSE_IN;
        cower();
        chasers().forEach(mob -> HumanoidTravels.resume(mob.getUUID()));
        closeIn();
    }

    private void closeIn() {
        List<Mob> chasers = chasers();
        if (chasers.getFirst().distanceTo(fugitive) <= GRAB || now() >= until) {
            chasers.forEach(mob -> HumanoidTravels.pause(mob.getUUID(), fugitive));
            arrested.run();
        } else {
            surround(chasers, fugitive);
        }
    }

    private void handOver() {
        Mob chief = chasers().getFirst();
        say(chief, patron, side("handed"));
        if (!innocent) {
            Purse.fill(chief, BOUNTY);
            Purse.give(chief, patron, BOUNTY);
        }
        book(Act.HANDED_OVER);
        finish();
        PasserActs.gait(fugitive, "");
        PasserActs.gesture(chief, "chaser_stand_down", SHEATHES, () -> relieve(chief));
        PasserActs.then(chief, this::leaveTogether);
    }

    /** 押着人走：三个人一道接着赶路。 */
    private void leaveTogether() {
        for (Mob mob : members()) {
            PasserActs.drop(mob);
            if (onward.size() > 1) {
                HumanoidTravels.reroute(mob.getUUID(), new HumanoidTravels.Journey(onward, SAUNTER));
            }
            HumanoidTravels.resume(mob.getUUID());
        }
    }

    /** 没人管，追上了：挨一顿，东西被拿走，追的人接着走，他坐在地上。 */
    private void seize() {
        if (patron != null) {
            StoryEncounters.withdraw(patron);
            patron = null;
        }
        HumanoidTravels.pause(fugitive.getUUID(), chasers().getFirst());
        PasserActs.drop(fugitive);
        arrest(this::rob);
    }

    private void rob() {
        Mob chief = chasers().getFirst();
        PasserActs.drop(chief);
        PasserActs.gesture(chief, "chaser_stand_down", SHEATHES, () -> relieve(chief));
        PasserActs.then(chief, this::moveOn);
        sprawl();
    }

    /** 兵器归腰，手里就空了；后面只是赶路，不再拿出来。 */
    private static void sheathe(Mob chief) {
        chief.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    /** 收了兵器，顺手把他的包袱拿过来。 */
    private void relieve(Mob chief) {
        sheathe(chief);
        ItemStack bundle = fugitive.getItemBySlot(EquipmentSlot.OFFHAND);
        // 半道上挨了打跑掉的，包袱还在他自己怀里。
        if (!bundle.isEmpty() && !bolted()) {
            chief.setItemSlot(EquipmentSlot.OFFHAND, bundle.copy());
            chief.setDropChance(EquipmentSlot.OFFHAND, 0);
            fugitive.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        }
    }

    private void moveOn() {
        chasers().forEach(mob -> {
            HumanoidTravels.resume(mob.getUUID());
            HumanoidTravels.reroute(mob.getUUID(), new HumanoidTravels.Journey(rest(mob), SAUNTER));
        });
    }

    /** 东西没了，抱着头缩在地上，过一阵才爬起来。 */
    private void sprawl() {
        PasserActs.drop(fugitive);
        PasserActs.gait(fugitive, "");
        PasserActs.idle(fugitive, "runaway_hide");
        stage = Stage.SPRAWLED;
        until = now() + SPRAWLED;
    }

    private List<BlockPos> rest(Mob mob) {
        List<BlockPos> ahead = onward.size() > 1 ? onward : HumanoidTravels.ahead(mob.getUUID());
        return ahead.size() > 1 ? ahead : route().points();
    }

    private void getUp() {
        if (patron != null) {
            StoryEncounters.withdraw(patron);
        }
        PasserActs.drop(fugitive);
        HumanoidTravels.reroute(fugitive.getUUID(), new HumanoidTravels.Journey(rest(fugitive), TRACK));
        HumanoidTravels.resume(fugitive.getUUID());
        finish();
    }

    private void strike() {
        provoked = false;
        StoryEncounters.withdraw(patron);
        // 打的时候逃的人缩在原地，不跟着跑。
        HumanoidTravels.pause(fugitive.getUUID(), patron);
        PasserActs.idle(fugitive, "runaway_hide");
        chasers().forEach(PasserActs::drop);
        fight = LightFight.open(patron, PARTY, chasers());
        stage = Stage.FIGHTING;
        if (fight == null) {
            thank(false);
        }
    }

    private void fight() {
        switch (fight.look()) {
            case ONGOING -> { }
            case BROKEN -> {
                Mob chief = chasers().getFirst();
                say(chief, patron, side("yield"));
                fight.surrender(List.of(chief), "chaser_stand_down");
                PasserActs.cue(chief, "chaser_stand_down", SHEATHES, () -> sheathe(chief));
            }
            case YIELDED -> {
                fight.close();
                thank(true);
            }
            case SLAIN -> thank(true);
            case DOWNED -> {
                say(chasers().getFirst(), patron, side("beaten"));
                fight.close();
                lost();
            }
            case SHAKEN_OFF -> {
                fight.close();
                lost();
            }
            case VOID -> lost();
        }
    }

    /** 逃的人已经不在这场戏里了：挨了打自己跑了，或者没了。 */
    private boolean bolted() {
        return !fugitive.isAlive() || HumanoidTravels.phase(fugitive.getUUID()).isEmpty();
    }

    /** 没护住：他挨了打，坐在原地。追的人已经自己走远。 */
    private void lost() {
        if (bolted()) {
            finish();
            return;
        }
        patron = null;
        fugitive.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        sprawl();
    }

    private void thank(boolean won) {
        if (!fugitive.isAlive()) {
            LOGGER.info("追杀 {}：打完的时候逃的人已经不在了", id());
            finish();
            return;
        }
        if (bolted()) {
            // 打的时候带到了他，他自己跑了：追的人照样是玩家打退的，谢就没人谢了。
            if (won) {
                book(Act.DROVE_OFF);
            }
            finish();
            return;
        }
        if (won) {
            book(Act.DROVE_OFF);
            say(fugitive, patron, side("saved"));
            if (innocent) {
                StoryEncounters.owe(patron, FAVOR);
                var scroll = level().getRandom().nextDouble() < SCROLL_CHANCE
                        ? Scrolls.unlearned(patron, level().getRandom()) : Optional.<ItemStack>empty();
                scroll.ifPresentOrElse(patron.getInventory()::placeItemBackInInventory, () -> {
                    Purse.fill(fugitive, PURSE);
                    Purse.give(fugitive, patron, THANKS);
                });
            } else {
                stolen().ifPresent(patron.getInventory()::placeItemBackInInventory);
            }
        }
        PasserActs.drop(fugitive);
        HumanoidTravels.reroute(fugitive.getUUID(), new HumanoidTravels.Journey(rest(fugitive), RUN));
        HumanoidTravels.resume(fugitive.getUUID());
        finish();
    }

    private Optional<ItemStack> stolen() {
        return BuiltInRegistries.ITEM.getRandomElementOf(STOLEN, level().getRandom()).map(ItemStack::new);
    }

    private void book(Act act) {
        StoryEncounters.book(patron, new StoryEncounters.Deed("passerby/" + id(), act.key(), act.delta(innocent),
                "passerby." + act.key() + (innocent ? ".innocent" : ".guilty"), KIND));
    }

    /** 求的这个人不管：接着跑，碰上别人再求。 */
    private void abandon() {
        StoryEncounters.withdraw(patron);
        refused.add(patron.getUUID());
        patron = null;
        betrayed = false;
        explained = false;
        provoked = false;
        stage = Stage.FLEEING;
        members().forEach(PasserActs::drop);
        if (onward.size() > 1) {
            HumanoidTravels.reroute(fugitive.getUUID(), new HumanoidTravels.Journey(onward, RUN));
            chasers().forEach(mob -> HumanoidTravels.reroute(mob.getUUID(), new HumanoidTravels.Journey(onward, TRACK)));
        }
        members().forEach(mob -> HumanoidTravels.resume(mob.getUUID()));
    }

    private void part() {
        members().forEach(PasserActs::drop);
        members().forEach(mob -> HumanoidTravels.resume(mob.getUUID()));
        finish();
    }

    private void finish() {
        if (patron != null) {
            StoryEncounters.withdraw(patron);
        }
        stage = Stage.DONE;
    }

    @Override
    public void talk(ServerPlayer player, Mob mob) {
        if (mob != fugitive) {
            return;
        }
        if (stage == Stage.PLEADING && player == patron) {
            plead();
        } else if (stage == Stage.SPRAWLED && !searched && !StoryEncounters.busy(player)) {
            patron = player;
            say(fugitive, player, side("sprawled"));
            offer(List.of("help_up", "search"), Stage.SPRAWLED, act -> {
                searched = true;
                if (act.equals("search")) {
                    Purse.fill(fugitive, PURSE);
                    Purse.give(fugitive, patron, PURSE);
                    book(Act.LOOTED);
                    say(fugitive, patron, KEY + "searched");
                } else {
                    say(fugitive, patron, side("helped_up"));
                }
                getUp();
            });
        }
    }

    @Override
    public void struck(Mob mob, Entity attacker) {
        // 打追的人就是站在逃的人这边。
        if (takesOn(mob, attacker)) {
            var player = (ServerPlayer) attacker;
            if (patron != null && patron != player) {
                StoryEncounters.withdraw(patron);
            }
            if (onward.isEmpty()) {
                onward = HumanoidTravels.ahead(fugitive.getUUID());
            }
            patron = player;
            provoked = true;
        }
    }

    /** 戏还没演完，玩家来打追的人：两边正经打一场。演完了的、被怪打的各自还手。 */
    private boolean takesOn(Mob mob, Entity attacker) {
        boolean open = stage == Stage.FLEEING || stage == Stage.TURNING || stage == Stage.PLEADING
                || stage == Stage.CONFRONTED || stage == Stage.ARRESTING;
        return open && mob != fugitive && fugitive.isAlive() && attacker instanceof ServerPlayer player
                && !player.isCreative() && HumanoidTravels.phase(mob.getUUID()).isPresent();
    }

    @Override
    protected boolean defends(Mob mob, LivingEntity attacker) {
        return mob != fugitive && stage == Stage.FIGHTING || takesOn(mob, attacker);
    }

    @Override
    protected void startled(Mob mob, LivingEntity attacker) {
        // 逃的人挨了打就谁也不信了，自己跑；追的人丢了人，接着走他们的路。打着的那一场照旧打完。
        if (mob == fugitive && stage != Stage.FIGHTING && stage != Stage.DONE) {
            chasers().forEach(PasserActs::drop);
            chasers().forEach(chaser -> HumanoidTravels.resume(chaser.getUUID()));
            finish();
        }
    }

    @Override
    public void slain(Mob mob, ServerPlayer killer) {
        if (mob == fugitive) {
            StoryEncounters.book(killer, new StoryEncounters.Deed("passerby/" + id(), "slain", LonePasser.SLAIN,
                    "passerby.slain", ""));
        }
    }

    @Override
    public boolean engages(ServerPlayer player) {
        return player == patron && stage != Stage.DONE && stage != Stage.FLEEING;
    }

    @Override
    public boolean spares(ServerPlayer player, Entity attacker) {
        return stage == Stage.FIGHTING && fight.spares(player, attacker);
    }

    @Override
    public void downed(ServerPlayer player) {
        fight.down();
    }
}
