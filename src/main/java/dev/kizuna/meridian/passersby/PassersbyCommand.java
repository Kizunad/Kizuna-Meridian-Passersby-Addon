package dev.kizuna.meridian.passersby;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import java.util.Arrays;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

/** 调试指令（OP）：{@code /meridian_passersby send <种类>} 立刻让一拨人过来，{@code status} 看此刻有哪几拨。 */
final class PassersbyCommand {
    private static final String KEY = "command." + PassersbyMod.MOD_ID + ".";

    private PassersbyCommand() { }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher, PasserSchedule schedule) {
        dispatcher.register(Commands.literal(PassersbyMod.MOD_ID)
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("send").then(Commands.argument("kind", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                Arrays.stream(PasserKind.values()).map(PasserKind::key), builder))
                        .executes(context -> {
                            var player = context.getSource().getPlayerOrException();
                            var group = PasserKind.of(StringArgumentType.getString(context, "kind"))
                                    .flatMap(kind -> schedule.send(player, kind));
                            if (group.isEmpty()) {
                                context.getSource().sendFailure(Component.translatable(KEY + "nobody"));
                                return 0;
                            }
                            var at = group.get().members().getFirst().blockPosition();
                            context.getSource().sendSuccess(() -> Component.translatable(KEY + "sent",
                                    at.toShortString()), false /* allowLogging */);
                            return 1;
                        })))
                .then(Commands.literal("status").executes(context -> {
                    var groups = schedule.groups();
                    for (var group : groups) {
                        group.members().forEach(mob -> context.getSource().sendSuccess(() -> Component.literal(
                                group.kind().key() + " " + mob.blockPosition().toShortString()), false));
                    }
                    context.getSource().sendSuccess(() -> Component.translatable(KEY + "status", groups.size()), false);
                    return groups.size();
                })));
    }
}
