package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.story.fabric.StorySkins;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/** 闲路人：从身边走过，多半不开口，有的路过时说一句；叫住他就站下答一句话，接着走。 */
public final class Stroller extends LonePasser {
    private static final String KEY = key(PasserKind.STROLLER);
    /** 叫住以后站多少刻。 */
    private static final int STAY = 80;
    private static final double TALKATIVE = 0.4;
    private static final double SLOWEST = 0.85;
    private static final double PACE_SPAN = 0.3;
    private final boolean talkative;
    private String look = "";

    public Stroller(ServerLevel level, PasserRoute route) {
        super(PasserKind.STROLLER, level, route);
        talkative = level.getRandom().nextDouble() < TALKATIVE;
    }

    @Override
    protected PasserReactions reaction() {
        return PasserReactions.STROLLER;
    }

    @Override
    protected double haste() {
        return SLOWEST + level().getRandom().nextDouble() * PACE_SPAN;
    }

    @Override
    protected void equip(Mob mob) {
        look = StorySkins.dressPasserby(mob);
        mob.setCustomName(Component.translatable(KEY + look + ".name"));
    }

    @Override
    protected void pass(Mob mob, ServerPlayer player) {
        if (talkative) {
            say(mob, player, KEY + look + ".passing");
        }
    }

    @Override
    protected void meet(Mob mob, ServerPlayer player) {
        wait(STAY);
        say(mob, player, KEY + look + ".answer");
    }
}
