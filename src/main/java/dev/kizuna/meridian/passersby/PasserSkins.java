package dev.kizuna.meridian.passersby;

import dev.kizuna.meridian.story.fabric.StorySkins;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Mob;

/** 有名目的路人各有一张自己的皮肤，画和存都走剧情那一套。闲路人不在这里，他们穿剧情的群演。 */
public enum PasserSkins {
    ROBBER_BOSS, ROBBER_LACKEY, ROBBER_LACKEY_2, WOUNDED, SCRAP_BUYER, RUNAWAY,
    /** 当铺护院，穿一样的号衣：追的是理亏的人。 */
    PAWNSHOP_GUARD,
    /** 东家雇的打手：追的是无辜的人。 */
    HIRED_THUG;

    private final String file = name().toLowerCase(java.util.Locale.ROOT);

    static void register() {
        for (PasserSkins skin : values()) {
            StorySkins.register(skin.id(), Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID,
                    "textures/entity/" + skin.file + ".png"));
        }
    }

    private String id() {
        return PassersbyMod.MOD_ID + ":" + file;
    }

    public void dress(Mob mob) {
        StorySkins.dress(mob, id());
    }
}
