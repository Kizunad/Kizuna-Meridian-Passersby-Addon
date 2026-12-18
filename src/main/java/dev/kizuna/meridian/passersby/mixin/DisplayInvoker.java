package dev.kizuna.meridian.passersby.mixin;

import com.mojang.math.Transformation;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 筐担落地时摆展示实体的位置；原版没有公开的设置口。 */
@Mixin(Display.class)
public interface DisplayInvoker {
    @Invoker("setTransformation")
    void meridianPassersby$setTransformation(Transformation transformation);
}
