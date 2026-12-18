package dev.kizuna.meridian.passersby;

import java.util.List;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 路人手里的道具。只进调试创造栏；路人死了、被缴械都不掉，玩家拿不到。 */
public final class PasserItems {
    /** 贴着当铺封条的包袱，理亏的逃犯抱着它，是看得出来的线索。 */
    public static final Item SEALED_BUNDLE = register("sealed_bundle");
    /** 收旧货的挑在肩上的扁担和两只筐。 */
    public static final Item SCRAP_LOAD = register("scrap_load");
    /** 同一副担子落在地上、开着前头那只筐的样子。 */
    static final Item SCRAP_LOAD_DOWN = register("scrap_load_down");
    /** 带伤赶路的往腿上缠的布条。 */
    public static final Item BANDAGE_STRIP = register("bandage_strip");
    /** 劫道的头目刚抢来、拿在手里掂的钱袋。 */
    public static final Item MONEY_POUCH = register("money_pouch");
    /** 收旧货的估价时举在手里看的那件，外观照玩家拿出来的那件借。 */
    static final Item OLD_WARE = register("old_ware");
    private static final List<Item> PROPS = List.of(SEALED_BUNDLE, SCRAP_LOAD, SCRAP_LOAD_DOWN, BANDAGE_STRIP,
            MONEY_POUCH, OLD_WARE);

    private PasserItems() { }

    static void register() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:op_blocks"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> PROPS.forEach(output::accept));
    }

    static boolean isProp(ItemStack stack) {
        return PROPS.contains(stack.getItem());
    }

    private static Item register(String path) {
        var key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, path));
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(new Item.Properties().setId(key).stacksTo(1)));
    }
}
