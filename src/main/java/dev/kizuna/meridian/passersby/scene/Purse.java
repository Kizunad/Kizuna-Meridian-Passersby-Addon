package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.currency.Price;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 路人身上的钱：真的放在他随身背囊里的铜钱，给出去就是从他包里到玩家包里。 */
final class Purse {
    private static final Identifier CASH = Identifier.parse("meridian_currency:copper_cash");
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper");

    private Purse() { }

    private static Item cash() {
        return BuiltInRegistries.ITEM.getOptional(CASH).orElseThrow();
    }

    static Price price(long copper) {
        return new Price(COPPER, copper);
    }

    /** 写给玩家看的钱数。 */
    static Component format(long copper) {
        return CurrencyMod.catalog().format(price(copper));
    }

    static void fill(Mob mob, int copper) {
        MobInventory bag = MobInventories.open(mob);
        int left = copper;
        while (left > 0) {
            int count = Math.min(left, new ItemStack(cash()).getMaxStackSize());
            if (bag.insert(new ItemStack(cash(), count)) == 0) {
                return;
            }
            left -= count;
        }
    }

    static int held(Mob mob) {
        return MobInventories.open(mob).snapshot().stream().filter(stack -> stack.is(cash()))
                .mapToInt(ItemStack::getCount).sum();
    }

    /** 从他包里拿出至多 copper 文塞给玩家，返回给了几文。 */
    static int give(Mob mob, ServerPlayer player, int copper) {
        MobInventory bag = MobInventories.open(mob);
        int left = copper;
        for (int slot = 0; slot < MobInventory.SIZE && left > 0; slot++) {
            if (bag.peek(slot).is(cash())) {
                ItemStack taken = bag.extract(slot, left);
                left -= taken.getCount();
                player.getInventory().placeItemBackInInventory(taken);
            }
        }
        return copper - left;
    }

    /** 把包里的铜钱扔在脚下。 */
    static void drop(Mob mob) {
        MobInventory bag = MobInventories.open(mob);
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            if (bag.peek(slot).is(cash())) {
                mob.spawnAtLocation((ServerLevel) mob.level(), bag.extract(slot, bag.peek(slot).getCount()));
            }
        }
    }
}
