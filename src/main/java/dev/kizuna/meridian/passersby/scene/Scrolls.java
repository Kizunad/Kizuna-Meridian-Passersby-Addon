package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.story.fabric.FameVisits;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 路人拿得出的功法卷：都是低档的，列在物品标签 {@code meridian_passersby:road_scrolls} 里。 */
public final class Scrolls {
    private static final TagKey<Item> ROAD_SCROLLS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "road_scrolls"));

    private Scrolls() { }

    /** 挑一卷这名玩家没学全、又学得了的（和慕名行商同一套规矩：经脉没开的不给）；一卷都没有就为空，由别的谢礼顶上。 */
    public static Optional<ItemStack> unlearned(ServerPlayer player, RandomSource random) {
        List<TechniqueScrollItem> fits = FameVisits.stockable(player).stream()
                .filter(item -> new ItemStack(item).is(ROAD_SCROLLS)).toList();
        return fits.isEmpty() ? Optional.empty() : Optional.of(new ItemStack(fits.get(random.nextInt(fits.size()))));
    }
}
