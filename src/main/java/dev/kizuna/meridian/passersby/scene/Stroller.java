package dev.kizuna.meridian.passersby.scene;

import dev.kizuna.meridian.passersby.PasserReactions;
import dev.kizuna.meridian.passersby.PassersbyMod;
import dev.kizuna.meridian.passersby.RoadTimeline;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserRoute;
import dev.kizuna.meridian.social.Social;
import dev.kizuna.meridian.social.person.Person;
import dev.kizuna.meridian.social.person.Voice;
import dev.kizuna.meridian.social.rules.Fact;
import dev.kizuna.meridian.social.rules.Leaning;
import dev.kizuna.meridian.social.rules.Temper;
import dev.kizuna.meridian.story.fabric.StorySkins;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/**
 * 闲路人：从身边走过，多半不开口，有的路过时说一句。叫住他归江湖往来的搭话窗：他站下答一句，
 * 玩家告辞、走开或久不理他，他就接着走。
 */
public final class Stroller extends LonePasser {
    /** 搭话窗里的人物名。 */
    public static final Identifier PERSON = Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "stroller");
    private static final String KEY = key(PasserKind.STROLLER);
    private static final String NAME = ".name";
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
        mob.setCustomName(Component.translatable(KEY + look + NAME));
        Social.assign(mob, PERSON);
    }

    /** 各行当的闲路人共用一位人物；被叫住时说一件附近的新鲜事，没有就答他这一行自己的那句，别的时候不多话。品性中立，见了兵器也不躲。 */
    public static void register() {
        Social.define(new Person(PERSON, Optional.empty(), Leaning.NEUTRAL, Temper.PLAIN, List.of(),
                (speaker, listener, fact, attitude, pick, args) -> fact == Fact.GREET ? answer(speaker) : Voice.SILENT));
    }

    /**
     * 他是哪一行，记在名字的语言键里。头目刚除掉的那几日，叫住谁都先说这件新鲜事；再就是附近正传着的，
     * 例如哪把神兵换了主。
     */
    private static Component answer(Mob speaker) {
        if (speaker.getCustomName() != null && speaker.getCustomName().getContents() instanceof TranslatableContents name
                && name.getKey().endsWith(NAME)) {
            String trade = name.getKey().substring(0, name.getKey().length() - NAME.length());
            var level = (ServerLevel) speaker.level();
            if (RoadTimeline.quiet(level, speaker.blockPosition())) {
                return Component.translatable(trade + ".quiet_road");
            }
            return RoadTimeline.news(level, speaker.blockPosition())
                    .orElseGet(() -> Component.translatable(trade + ".answer"));
        }
        return Voice.SILENT;
    }

    @Override
    protected boolean social() {
        return true;
    }

    @Override
    protected void pass(Mob mob, ServerPlayer player) {
        if (talkative) {
            say(mob, player, KEY + look + ".passing");
        }
    }

    @Override
    protected void meet(Mob mob, ServerPlayer player) {
        // 叫住以后的话在搭话窗里说，不走这里。
    }
}
