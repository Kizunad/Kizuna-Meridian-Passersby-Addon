package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PasserItems;
import dev.kizuna.meridian.passersby.PasserProps;
import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PasserSkins;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.api.StoryEncounters.Option;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 带伤赶路的：一瘸一拐往前走。给他裹伤的东西，他坐下裹好再走，脚步快些；陪他走完这一程，他欠你一份人情；
 * 也可以抢他。谢礼多半是几文钱，偶尔是一卷低档功法。
 */
public final class WoundedTraveler extends LonePasser {
    private static final String KEY = key(PasserKind.WOUNDED);
    /** 能拿来裹伤的东西。 */
    private static final TagKey<Item> DRESSINGS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "dressings"));
    /** 陪他走的人欠的人情记在这个名下。 */
    static final String FAVOR = "passersby/wounded";
    /** 跛行约每秒一格，跟剪辑的步幅对上，再快脚就打滑。 */
    private static final double LIMP = 0.25;
    private static final double BANDAGED = 0.85;
    /** 没裹伤就逃命，腿拖着跑不快；速度随它的平方走，约是好腿的一半。 */
    private static final AttributeModifier LAME = new AttributeModifier(
            Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "lame"), -0.3,
            AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    private static final int PONDER = 600;
    /** 坐下裹伤多少刻。 */
    static final int DRESSING = 80;
    /** 裹伤那一段：第几刻扯出布条、第几刻扎紧。 */
    private static final int UNROLLS = 22;
    private static final int TIED = 57;
    private static final int THANKS = 60;
    private static final int PURSE = 36;
    private static final int GIFT = 12;
    private static final double SCROLL_CHANCE = 0.1;
    private static final int TENDED = 3;
    private static final int ESCORTED = 4;
    private static final int ROBBED = -6;
    /** 陪着走时离他这么远以内都算陪着。 */
    private static final double BESIDE = 24;
    /** 前头只剩这么几个路点就算送到了。 */
    private static final int ARRIVED = 2;

    private boolean funded;
    private boolean tended;
    private boolean robbed;
    private ServerPlayer patron;
    private long dressedAt = -1;
    private ServerPlayer escort;

    public WoundedTraveler(ServerLevel level, PasserRoute route) {
        super(PasserKind.WOUNDED, level, route);
    }

    @Override
    protected PasserReactions reaction() {
        return PasserReactions.WOUNDED;
    }

    @Override
    protected double haste() {
        return LIMP;
    }

    @Override
    protected void equip(Mob mob) {
        PasserSkins.WOUNDED.dress(mob);
        PasserActs.cast(mob);
        PasserActs.gait(mob, "wounded_limp");
        mob.setCustomName(Component.translatable(KEY + "name"));
    }

    @Override
    protected void pass(Mob mob, ServerPlayer player) {
        // 名声坏的人，他不敢开口，低头快走。
        if (!robbed && escort == null && StoryEncounters.morality(player) >= 0) {
            say(mob, player, KEY + (tended ? "passing_tended" : "passing"));
        }
    }

    @Override
    protected void meet(Mob mob, ServerPlayer player) {
        // 刚现身时随身背囊还没备好，头一次有人搭话才把钱放进去。
        if (!funded) {
            funded = true;
            Purse.fill(mob, PURSE);
        }
        // 裹好了的人站得直，不用再撑着膝盖。
        PasserActs.idle(mob, tended ? "" : "wounded_brace");
        if (robbed || dressedAt >= 0) {
            say(mob, player, KEY + "wary");
            wait(THANKS);
            return;
        }
        say(mob, player, KEY + (tended ? "greet_tended" : "greet"));
        if (!tended) {
            PasserActs.gesture(mob, "wounded_reach");
        }
        List<String> choices = new ArrayList<>();
        if (!tended && !dressing(player).isEmpty()) {
            choices.add("tend");
        }
        if (escort == null) {
            choices.add("escort");
        }
        choices.add("rob");
        choices.add("leave");
        ask(mob, player, PONDER, choices.stream().map(act -> new Option(KEY + "option." + act, KEY + "option." + act
                + "_hint")).toList(), choice -> {
                    switch (choices.get(choice)) {
                        case "tend" -> tend(mob, player);
                        case "escort" -> escort(mob, player);
                        case "rob" -> rob(mob, player);
                        default -> {
                            say(mob, player, KEY + "farewell");
                            part(mob);
                        }
                    }
                });
    }

    private static ItemStack dressing(ServerPlayer player) {
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            if (player.getInventory().getItem(slot).is(DRESSINGS)) {
                return player.getInventory().getItem(slot);
            }
        }
        return ItemStack.EMPTY;
    }

    private void tend(Mob mob, ServerPlayer player) {
        ItemStack stack = dressing(player);
        if (stack.isEmpty()) {
            say(mob, player, KEY + "no_dressing");
            return;
        }
        stack.shrink(1);
        patron = player;
        dressedAt = level().getGameTime() + DRESSING;
        wait(DRESSING + THANKS);
        say(mob, player, KEY + "dressing");
        PasserActs.cue(mob, "wounded_dress", UNROLLS,
                () -> PasserProps.hold(mob, EquipmentSlot.OFFHAND, PasserItems.BANDAGE_STRIP));
        PasserActs.gesture(mob, "wounded_dress", TIED, () -> PasserProps.empty(mob, EquipmentSlot.OFFHAND));
    }

    private void escort(Mob mob, ServerPlayer player) {
        escort = player;
        say(mob, player, KEY + "escort_start");
        part(mob);
    }

    private void rob(Mob mob, ServerPlayer player) {
        robbed = true;
        escort = null;
        book(player, "robbed", ROBBED);
        Purse.give(mob, player, Purse.held(mob));
        say(mob, player, KEY + "robbed");
        part(mob);
    }

    @Override
    protected void live(Mob mob) {
        if (dressedAt >= 0 && level().getGameTime() >= dressedAt) {
            dressedAt = -1;
            tended = true;
            book(patron, "tended", TENDED);
            reward(mob, patron, "tended");
            PasserActs.idle(mob, "");
            PasserActs.gesture(mob, "wounded_thanks");
            PasserActs.gait(mob, "");
            var ahead = HumanoidTravels.ahead(mob.getUUID());
            if (ahead.size() > 1) {
                HumanoidTravels.reroute(mob.getUUID(), new HumanoidTravels.Journey(ahead, BANDAGED));
            }
        }
        if (escort != null) {
            follow(mob);
        }
    }

    private void follow(Mob mob) {
        if (escort.isRemoved() || escort.distanceTo(mob) > BESIDE) {
            escort = null;
            return;
        }
        if (HumanoidTravels.phase(mob.getUUID()).filter(HumanoidTravels.Phase.WALKING::equals).isEmpty()
                || HumanoidTravels.ahead(mob.getUUID()).size() > ARRIVED) {
            return;
        }
        ServerPlayer friend = escort;
        escort = null;
        book(friend, "escorted", ESCORTED);
        StoryEncounters.owe(friend, FAVOR);
        HumanoidTravels.pause(mob.getUUID(), friend);
        reward(mob, friend, "escorted");
        PasserActs.gesture(mob, "wounded_thanks");
        part(mob);
    }

    private void reward(Mob mob, ServerPlayer player, String line) {
        var scroll = level().getRandom().nextDouble() < SCROLL_CHANCE
                ? Scrolls.unlearned(player, level().getRandom()) : java.util.Optional.<ItemStack>empty();
        if (scroll.isPresent()) {
            say(mob, player, KEY + line + "_scroll");
            player.getInventory().placeItemBackInInventory(scroll.get());
        } else {
            say(mob, player, KEY + line);
            Purse.give(mob, player, GIFT);
        }
    }

    @Override
    protected double pace() {
        return tended ? BANDAGED : LIMP;
    }

    @Override
    protected void startled(Mob mob, LivingEntity attacker) {
        if (!tended) {
            mob.getAttribute(Attributes.MOVEMENT_SPEED).addOrUpdateTransientModifier(LAME);
        }
    }

    @Override
    protected void walking(Mob mob) {
        mob.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(LAME.id());
    }

    @Override
    public void struck(Mob mob, net.minecraft.world.entity.Entity attacker) {
        // 伤还没裹完就挨打，东西算白用了。
        dressedAt = -1;
        if (attacker == escort) {
            escort = null;
        }
        super.struck(mob, attacker);
    }
}
