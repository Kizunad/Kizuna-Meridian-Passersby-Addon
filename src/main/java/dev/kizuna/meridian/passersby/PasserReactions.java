package dev.kizuna.meridian.passersby;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.Kind;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.Profile;
import net.minecraft.world.entity.Mob;

/**
 * 路人挨打的反应，每种人一条配置，动起来归类人那边的 {@link HumanoidReactions}：不会武的跑，收旧货的先护着担子求，再打才跑，
 * 拿兵器的还手。路人都是一次性的，没有岗位，跑远了就消失。
 */
public enum PasserReactions {
    STROLLER("stroller", Kind.FLEE),
    SCRAP_BUYER("scrap_buyer", Kind.GUARD_PLEAD),
    CONVOY("convoy", Kind.GUARD_PLEAD),
    CONVOY_GUARD("convoy_guard", Kind.FIGHT),
    WOUNDED("wounded", Kind.FLEE),
    /** 被追杀的那个；他挨了玩家的打，连玩家一起躲。 */
    RUNAWAY("runaway", Kind.FLEE),
    ROBBERS("robbers", Kind.FIGHT),
    CHASERS("chasers", Kind.FIGHT);

    private final String id;
    private final Profile profile;

    PasserReactions(String key, Kind kind) {
        id = PassersbyMod.MOD_ID + ":" + key;
        profile = new Profile(kind, "passer." + PassersbyMod.MOD_ID + "." + key + ".react", 0 /* returnAfterTicks */,
                0 /* fleeBelow */, false /* guard */);
    }

    static void register() {
        for (PasserReactions reaction : values()) {
            HumanoidReactions.define(reaction.id, reaction.profile);
        }
    }

    /** 现身时挂上；side 相同的人互相帮手，独自一人的给空串。 */
    public void assign(Mob mob, String side) {
        HumanoidReactions.assign(mob, id, side, null /* home */);
    }
}
