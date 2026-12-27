package dev.kizuna.meridian.passersby.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** 玩家身上劫匪看得上的货。带货的仓在初始化时登记，劫道的来问；没人登记、没带货时他们和平常一样。 */
public final class RoadCargo {
    /** 货是怎么没的。 */
    public enum Loss {
        /** 自己放下的。 */
        HANDED_OVER,
        /** 被他们打死了。 */
        KILLED
    }

    /** 一种货。 */
    public interface Source {
        /** 这人此刻带着的货，没有为空；只读，会常问。 */
        Optional<ItemStack> carried(ServerPlayer player);

        /** 把货从玩家身上取走，交回原物；取不到为空，这时身上什么都不能动。 */
        Optional<ItemStack> surrender(ServerPlayer player, UUID robber, Loss how);

        /** 抢了货的头目被打倒，原物落在了地上；owner 是当初丢货的人，不在线时不调。 */
        void dropped(ServerPlayer owner, ItemStack cargo);
    }

    /** 从玩家身上取走的一件，和它归哪个仓管。 */
    public record Taken(Source source, ItemStack cargo) { }

    private static final List<Source> SOURCES = new ArrayList<>();

    private RoadCargo() { }

    /** 只在模组初始化时登记。 */
    public static void register(Source source) {
        SOURCES.add(source);
    }

    public static boolean carrying(ServerPlayer player) {
        return SOURCES.stream().anyMatch(source -> source.carried(player).isPresent());
    }

    /** 取走他带着的头一件货。 */
    public static Optional<Taken> take(ServerPlayer player, UUID robber, Loss how) {
        for (Source source : SOURCES) {
            if (source.carried(player).isPresent()) {
                Optional<ItemStack> cargo = source.surrender(player, robber, how).filter(stack -> !stack.isEmpty());
                if (cargo.isPresent()) {
                    return Optional.of(new Taken(source, cargo.get()));
                }
            }
        }
        return Optional.empty();
    }
}
