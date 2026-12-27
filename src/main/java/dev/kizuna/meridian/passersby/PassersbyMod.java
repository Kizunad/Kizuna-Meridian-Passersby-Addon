package dev.kizuna.meridian.passersby;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.passersby.api.RoadCallers;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.scene.Convoy;
import dev.kizuna.meridian.passersby.scene.RobberGang;
import dev.kizuna.meridian.passersby.scene.Stroller;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.vanilla.fabric.LethalHitVeto;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;

/** 路过的江湖人：路上时不时有人走过，各有各的事。 */
public final class PassersbyMod implements ModInitializer {
    public static final String MOD_ID = "meridian_passersby";
    /** 玩家死定了、身上的东西还没掉的那一刻。 */
    @FunctionalInterface
    public interface Falling {
        void falling(ServerPlayer player);
    }

    public static final Event<Falling> FALLING = EventFactory.createArrayBacked(Falling.class, listeners -> player -> {
        for (Falling listener : listeners) {
            listener.falling(player);
        }
    });
    private static final String CONFIG = "meridian-passersby.toml";

    @Override
    public void onInitialize() {
        PasserRecord.register();
        PasserItems.register();
        PasserProps.register();
        PasserSkins.register();
        PasserActs.register();
        PasserReactions.register();
        Stroller.register();
        Convoy.register();
        var settings = PasserSettings.load(FabricLoader.getInstance().getConfigDir().resolve(CONFIG));
        RobberGang.define();
        RoadTimeline.register();
        var schedule = new PasserSchedule(settings);
        ServerTickEvents.END_SERVER_TICK.register(schedule::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> RoadCallers.settle());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> schedule.clear());
        attend(schedule);
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                PassersbyCommand.register(dispatcher, schedule));
    }

    /** 这份调度放出去的人挨打、倒下、被搭话，都接回它那里；什么时候放人不在这里管。 */
    static void attend(PasserSchedule schedule) {
        // 兵器抡开了会带到旁边的人：同一拨的互相不伤，不然护着的人会先死在追他的人手里。
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(entity instanceof Mob mob && source.getEntity() instanceof Mob other && schedule.together(mob, other)));
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (entity instanceof Mob mob) {
                schedule.struck(mob, source.getEntity());
            }
        });
        // 通用反应动手以前先问：这一下归不归他们自己的戏接（劫道的、追兵和玩家打的那一场）。
        HumanoidReactions.STRUCK.register((mob, attacker, source) -> schedule.handles(mob, attacker));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof Mob mob) {
                if (source.getEntity() instanceof ServerPlayer killer) {
                    schedule.slain(mob, killer);
                }
                schedule.died(mob);
            }
        });
        FALLING.register(schedule::falling);
        LethalHitVeto.register(new LethalHitVeto() {
            @Override
            public boolean protects(Hit hit) {
                return hit.target() instanceof ServerPlayer player && schedule.spares(player, hit.attacker());
            }

            @Override
            public void spared(Hit hit) {
                schedule.downed((ServerPlayer) hit.target(), hit.attacker());
            }
        });
        // 右键路人是搭话，不弹原版村民的交易界面。闲路人登记成了江湖往来的人物，那边排在前面先接走，到不了这里。
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(entity instanceof Mob mob) || !schedule.passing(mob)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer server && hand == InteractionHand.MAIN_HAND) {
                schedule.talk(server, mob);
            }
            return InteractionResult.SUCCESS;
        });
        StoryEncounters.occupying(schedule::engaged);
    }
}
