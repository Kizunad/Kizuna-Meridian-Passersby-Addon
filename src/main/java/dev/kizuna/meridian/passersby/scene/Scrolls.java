package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 路人拿得出的功法卷：都是低档的，列在物品标签 {@code meridian_passersby:road_scrolls} 里。 */
final class Scrolls {
    private static final TagKey<Item> ROAD_SCROLLS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "road_scrolls"));

    private Scrolls() { }

    /** 挑一卷这名玩家还没学全的；都学过了为空。 */
    static Optional<ItemStack> unlearned(ServerPlayer player, RandomSource random) {
        var known = TechniqueFabric.service().known(player.getUUID()).stream()
                .map(entry -> entry.technique()).collect(Collectors.toSet());
        List<TechniqueScrollItem> fits = TechniqueScrollItems.scrolls().values().stream()
                .filter(item -> new ItemStack(item).is(ROAD_SCROLLS))
                .filter(item -> !known.containsAll(item.scroll().volume().getTechniquesList()))
                .sorted(Comparator.comparing(item -> item.scroll().volume().getId().toString())).toList();
        return fits.isEmpty() ? Optional.empty() : Optional.of(new ItemStack(fits.get(random.nextInt(fits.size()))));
    }
}
