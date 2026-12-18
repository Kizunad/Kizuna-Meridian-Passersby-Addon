package dev.kizuna.meridian.passersby;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/** 动手的路人手里拿什么，和各自的动作对得上；都是世上本来就有的兵器，换掉出生时随手发的那件。 */
public enum PasserArms {
    /** 劫道的头目、当铺护院：单刀。 */
    SABER("meridian_story:broad_tipped_steel_saber"),
    /** 喽啰：白蜡棍。 */
    STAFF("meridian_story:white_wax_staff"),
    /** 雇来的打手：斧子。 */
    AXE("minecraft:iron_axe");

    private final Identifier item;

    PasserArms(String item) {
        this.item = Identifier.parse(item);
    }

    public void hand(Mob mob) {
        mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(BuiltInRegistries.ITEM.getOptional(item).orElseThrow()));
    }
}
