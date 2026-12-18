package dev.kizuna.meridian.passersby;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 玩家身上记的路人账，时间都是他自己的在线刻；死后保留。老存档里没有这一份，按还没排过处理。
 *
 * @param nextAt 下一拨最早哪一刻来
 * @param lastDanger 上一次危险在哪一刻
 */
public record PasserRecord(long nextAt, Optional<Long> lastDanger) {
    private static final Codec<PasserRecord> CODEC = RecordCodecBuilder.create(fields -> fields.group(
            Codec.LONG.fieldOf("next_at").forGetter(PasserRecord::nextAt),
            Codec.LONG.optionalFieldOf("last_danger").forGetter(PasserRecord::lastDanger))
            .apply(fields, PasserRecord::new));
    private static final AttachmentType<PasserRecord> TYPE = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(PassersbyMod.MOD_ID, "record"),
            builder -> builder.persistent(CODEC).copyOnDeath());

    static void register() {
        // 让附件类型在注册表冻结前登记。
        if (TYPE == null) {
            throw new IllegalStateException("路人账附件没有登记");
        }
    }

    public static Optional<PasserRecord> of(ServerPlayer player) {
        return Optional.ofNullable(player.getAttached(TYPE));
    }

    public void save(ServerPlayer player) {
        player.setAttached(TYPE, this);
    }

    public PasserRecord next(long at) {
        return new PasserRecord(at, lastDanger);
    }

    public PasserRecord endangered(long at) {
        return new PasserRecord(nextAt, Optional.of(at));
    }
}
