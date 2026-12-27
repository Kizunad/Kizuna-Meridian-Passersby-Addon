package dev.kizuna.meridian.passersby.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** 哪些玩家路上的劫匪不拦：交过买路钱的、和山寨有交情的。管这件事的仓在初始化时登记，劫道的认出人来就问。 */
public final class RoadPass {
    private static final List<Function<ServerPlayer, Optional<Component>>> GROUNDS = new ArrayList<>();

    private RoadPass() { }

    /**
     * 登记一条不拦的理由，只在模组初始化时调。这名玩家此刻、在这一带放得过的，给出劫匪认出他时说的那句话；不放为空。
     * 只读，会常问。来寻仇的不问。
     */
    public static void register(Function<ServerPlayer, Optional<Component>> grounds) {
        GROUNDS.add(grounds);
    }

    /** 放他过去时说的话；没有理由放过他为空。 */
    public static Optional<Component> line(ServerPlayer player) {
        return GROUNDS.stream().flatMap(grounds -> grounds.apply(player).stream()).findFirst();
    }
}
