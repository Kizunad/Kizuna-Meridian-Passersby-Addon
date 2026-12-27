package dev.kizuna.meridian.passersby.mixin;

import dev.kizuna.meridian.passersby.PassersbyMod;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 死在劫匪手里的，货要赶在身上东西掉一地之前到头目手里。这时已经死定了，不会被救回来。 */
@Mixin(ServerPlayer.class)
abstract class PlayerDeathMixin {
    @Inject(method = "die", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;"
            + "dropAllDeathLoot(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/world/damagesource/DamageSource;)V"))
    private void meridian_passersby$loot(DamageSource source, CallbackInfo callback) {
        PassersbyMod.FALLING.invoker().falling((ServerPlayer) (Object) this);
    }
}
