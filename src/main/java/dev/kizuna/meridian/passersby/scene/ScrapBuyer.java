package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.passersby.PasserActs;
import dev.kizuna.meridian.passersby.PasserItems;
import dev.kizuna.meridian.passersby.PasserProps;
import dev.kizuna.meridian.passersby.PasserProps.Ground;
import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PasserSkins;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.ScrapRules;
import dev.kizuna.meridian.passersby.rules.ScrapRules.Grade;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.story.api.StoryEncounters.Option;
import dev.kizuna.meridian.story.fabric.MerchantStandings;
import dev.kizuna.meridian.story.server.MerchantStanding.Leaning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 收旧货的：挑担走村，叫住他就落担，一件一件看你包里的旧兵器旧衣甲，给现钱；有时带着一卷功法，肯拿几件旧货换。 */
public final class ScrapBuyer extends LonePasser {
    private static final String KEY = key(PasserKind.SCRAP_BUYER);
    private static final Identifier SALE = Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "scrap_sale");
    /** 约每秒两格，跟挑担走的步幅对上。 */
    private static final double PACE = 0.5;
    private static final int PONDER = 900;
    private static final int PURSE = 256;
    private static final double SCROLL_CHANCE = 0.5;
    /** 各段手势起播后第几刻换手，跟着剪辑走。 */
    private static final int LANDS = 12;
    private static final int OPENS = 28;
    private static final int SHOULDERS = 20;
    /** 起担收尾就迈步，接着挑担走；等做完再走，中间会垂一下手，担子跟着翻。 */
    private static final int STEPS_OFF = 37;
    private static final int PICKS = 10;
    private static final int PUTS_BACK = 48;

    /** 包里一格旧货。 */
    private record Goods(int slot, ItemStack one, long worth) { }

    private final boolean carriesScroll;
    private Optional<ItemStack> scroll = Optional.empty();
    private boolean looked;
    private boolean funded;
    /** 担子落在地上。 */
    private boolean unloaded;
    /** 挨打时担子还在地上，他扔下担子跑了。 */
    private boolean abandoned;
    private int sales;

    public ScrapBuyer(ServerLevel level, PasserRoute route) {
        super(PasserKind.SCRAP_BUYER, level, route);
        carriesScroll = level.getRandom().nextDouble() < SCROLL_CHANCE;
    }

    @Override
    protected PasserReactions reaction() {
        return PasserReactions.SCRAP_BUYER;
    }

    @Override
    protected double haste() {
        return PACE;
    }

    @Override
    protected void equip(Mob mob) {
        PasserSkins.SCRAP_BUYER.dress(mob);
        PasserActs.cast(mob);
        PasserActs.gait(mob, "scrap_carry");
        PasserProps.hold(mob, EquipmentSlot.MAINHAND, PasserItems.SCRAP_LOAD);
        mob.setCustomName(Component.translatable(KEY + "name"));
    }

    @Override
    protected void pass(Mob mob, ServerPlayer player) {
        say(mob, player, KEY + "passing");
    }

    @Override
    protected void meet(Mob mob, ServerPlayer player) {
        // 刚现身时随身背囊还没备好，头一次有人搭话才把钱放进去。
        if (!funded) {
            funded = true;
            Purse.fill(mob, PURSE);
        }
        if (abandoned) {
            say(mob, player, KEY + "abandoned");
            part(mob);
            return;
        }
        if (!MerchantStandings.judge(player, Leaning.NEUTRAL).serves()) {
            // 担子都不落，边走边回一句。
            say(mob, player, KEY + "refuse");
            part(mob);
            return;
        }
        if (carriesScroll && !looked) {
            // 头一个叫住他的人没学过哪卷，他担子里就是哪卷；这一趟不再换。
            scroll = Scrolls.unlearned(player, level().getRandom());
            looked = true;
        }
        say(mob, player, KEY + "greet");
        PasserActs.idle(mob, "scrap");
        if (!unloaded) {
            unloaded = true;
            // 先让担子着地，等右手松开扁担再换成靠在左肩、开着筐的样子。
            PasserActs.cue(mob, "scrap_set_down", LANDS, () -> {
                PasserProps.empty(mob, EquipmentSlot.MAINHAND);
                PasserProps.ground(mob, Ground.LANDED);
            });
            PasserActs.gesture(mob, "scrap_set_down", OPENS, () -> PasserProps.ground(mob, Ground.SPREAD));
        }
        choose(mob, player);
    }

    @Override
    protected void leaving(Mob mob) {
        if (unloaded) {
            unloaded = false;
            PasserActs.cue(mob, "scrap_shoulder", STEPS_OFF, () -> walk(mob));
            PasserActs.gesture(mob, "scrap_shoulder", SHOULDERS, () -> load(mob));
        }
    }

    @Override
    protected void walking(Mob mob) {
        // 手势没做成也不把担子丢在路上。
        load(mob);
    }

    @Override
    public void struck(Mob mob, Entity attacker) {
        // 担子落着就顾不上了，空着手跑；挑着的照样挑着。
        if (PasserProps.grounded(mob)) {
            abandoned = true;
            PasserActs.gait(mob, "");
        }
        super.struck(mob, attacker);
    }

    private void load(Mob mob) {
        if (!abandoned) {
            PasserProps.lift(mob);
            PasserProps.hold(mob, EquipmentSlot.MAINHAND, PasserItems.SCRAP_LOAD);
        }
    }

    private void choose(Mob mob, ServerPlayer player) {
        List<Goods> goods = goods(player);
        List<String> choices = new ArrayList<>();
        if (!goods.isEmpty()) {
            choices.add("sell");
            if (scroll.isPresent() && !barter(goods).isEmpty()) {
                choices.add("barter");
            }
        }
        choices.add("leave");
        if (goods.isEmpty()) {
            say(mob, player, KEY + "nothing");
        }
        offer(mob, player, choices);
    }

    private void offer(Mob mob, ServerPlayer player, List<String> choices) {
        ask(mob, player, PONDER, choices.stream().map(act -> new Option(KEY + "option." + act, KEY + "option." + act
                + "_hint")).toList(), choice -> act(mob, player, choices.get(choice)));
    }

    private void act(Mob mob, ServerPlayer player, String act) {
        switch (act) {
            case "sell" -> quote(mob, player, 0);
            case "barter" -> proposeBarter(mob, player);
            case "leave" -> {
                say(mob, player, KEY + "farewell");
                part(mob);
            }
            default -> throw new IllegalStateException("没有这个选项：" + act);
        }
    }

    /** 拿第 at 件出来估价；翻完一遍从头再来。 */
    private void quote(Mob mob, ServerPlayer player, int at) {
        List<Goods> goods = goods(player);
        if (goods.isEmpty()) {
            choose(mob, player);
            return;
        }
        Goods shown = goods.get(at % goods.size());
        long bid = MerchantStandings.judge(player, Leaning.NEUTRAL).bid(shown.worth());
        if (Purse.held(mob) < bid) {
            say(mob, player, KEY + "broke");
            offer(mob, player, List.of("leave"));
            return;
        }
        say(mob, player, KEY + "appraise", shown.one().getHoverName());
        PasserActs.cue(mob, "scrap_appraise", PICKS, () -> PasserProps.show(mob, EquipmentSlot.MAINHAND, shown.one()));
        PasserActs.gesture(mob, "scrap_appraise", PUTS_BACK, () -> PasserProps.empty(mob, EquipmentSlot.MAINHAND));
        PasserActs.gesture(mob, "scrap_haggle");
        player.sendSystemMessage(Component.translatable(KEY + "bid", shown.one().getHoverName(), Purse.format(bid)));
        List<String> choices = goods.size() > 1 ? List.of("take", "next", "leave") : List.of("take", "leave");
        ask(mob, player, PONDER, choices.stream().map(act -> new Option(KEY + "option." + act, KEY + "option." + act
                + "_hint")).toList(), choice -> {
                    switch (choices.get(choice)) {
                        case "take" -> sell(mob, player, shown, bid);
                        case "next" -> quote(mob, player, at + 1);
                        default -> act(mob, player, "leave");
                    }
                });
    }

    private void sell(Mob mob, ServerPlayer player, Goods goods, long bid) {
        var money = CurrencyService.get(level().getServer());
        var operation = CurrencyService.operationId(player.getUUID(), mob.getUUID(), SALE, sales++);
        try {
            money.settle(operation, money.quote(money.merchant(mob), money.player(player), Purse.price(bid), goods.one()));
            say(mob, player, KEY + "bought");
        } catch (TradeRejected rejected) {
            // 报价以后那件东西被挪走、丢掉了，或者玩家包里放不下钱。
            say(mob, player, KEY + "cannot");
        }
        choose(mob, player);
    }

    private static List<Goods> barter(List<Goods> goods) {
        return ScrapRules.barter(goods.stream().map(Goods::worth).toList(), ScrapRules.SCROLL_WORTH).stream()
                .map(goods::get).toList();
    }

    private void proposeBarter(Mob mob, ServerPlayer player) {
        List<Goods> wanted = barter(goods(player));
        if (wanted.isEmpty() || scroll.isEmpty()) {
            choose(mob, player);
            return;
        }
        MutableComponent list = Component.empty();
        for (int i = 0; i < wanted.size(); i++) {
            list.append(i == 0 ? Component.empty() : Component.translatable(KEY + "and")).append(wanted.get(i).one().getHoverName());
        }
        say(mob, player, KEY + "propose", scroll.get().getHoverName());
        player.sendSystemMessage(Component.translatable(KEY + "barter", list, scroll.get().getHoverName()));
        List<String> choices = List.of("swap", "leave");
        ask(mob, player, PONDER, choices.stream().map(act -> new Option(KEY + "option." + act, KEY + "option." + act
                + "_hint")).toList(), choice -> {
                    if (choice == 0) {
                        swap(mob, player, wanted);
                    } else {
                        act(mob, player, "leave");
                    }
                });
    }

    private void swap(Mob mob, ServerPlayer player, List<Goods> wanted) {
        Inventory bag = player.getInventory();
        boolean kept = wanted.stream().allMatch(goods ->
                ItemStack.isSameItemSameComponents(bag.getItem(goods.slot()), goods.one()));
        if (!kept || scroll.isEmpty()) {
            say(mob, player, KEY + "cannot");
            choose(mob, player);
            return;
        }
        for (Goods goods : wanted) {
            bag.getItem(goods.slot()).shrink(1);
            MobInventories.open(mob).insert(goods.one().copy());
        }
        bag.placeItemBackInInventory(scroll.get().copy());
        scroll = Optional.empty();
        say(mob, player, KEY + "swapped");
        choose(mob, player);
    }

    /** 包里他肯收的：每格算一件；起过名字、附了魔的不碰，免得把要紧的东西误卖了。 */
    private static List<Goods> goods(ServerPlayer player) {
        List<Goods> goods = new ArrayList<>();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            Optional<Grade> grade = grade(stack);
            if (grade.isEmpty() || stack.isEnchanted() || stack.has(DataComponents.CUSTOM_NAME)) {
                continue;
            }
            double left = stack.isDamageableItem()
                    ? 1 - (double) stack.getDamageValue() / stack.getMaxDamage() : 1;
            goods.add(new Goods(slot, stack.copyWithCount(1), ScrapRules.worth(grade.get(), left)));
        }
        return goods;
    }

    private static Optional<Grade> grade(ItemStack stack) {
        for (Grade grade : Grade.values()) {
            TagKey<Item> tag = TagKey.create(Registries.ITEM,
                    Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "scrap/" + grade.key()));
            if (!stack.isEmpty() && stack.is(tag)) {
                return Optional.of(grade);
            }
        }
        return Optional.empty();
    }
}
