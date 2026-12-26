package dev.kizuna.meridian.passersby;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 动手的路人手里拿什么：每人从物品标签 {@code meridian_passersby:arms/<名>} 里随手挑一件，换掉出生时发的那件，打倒了照平常掉。
 * 刀和棍两类只收认得出是刀、是棍的，和各自的动作对得上；别的仓往标签里加货就行。
 */
public enum PasserArms {
    /** 劫道的头目、当铺护院：单刀。 */
    SABER("saber"),
    /** 喽啰：棍。 */
    STAFF("staff"),
    /** 雇来的打手：斧子、短兵、长兵，有什么拿什么。 */
    THUG("thug");

    private final TagKey<Item> rack;

    PasserArms(String name) {
        rack = TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "arms/" + name));
    }

    public void hand(Mob mob) {
        mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(BuiltInRegistries.ITEM.getRandomElementOf(rack, mob.getRandom())
                .orElseThrow()));
    }

    public boolean holds(ItemStack stack) {
        return stack.is(rack);
    }
}
