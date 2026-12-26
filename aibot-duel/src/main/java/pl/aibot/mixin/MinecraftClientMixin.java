package pl.aibot.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.aibot.core.BotController;

/**
 * Vanilla w każdym ticku przerywa kopanie, jeśli gracz nie trzyma LPM.
 * Gdy kopie bot, wyłączamy tę metodę, żeby nie zerowała postępu.
 */
@Mixin(MinecraftClient.class)
public class MinecraftClientMixin {
    @Inject(method = "handleBlockBreaking", at = @At("HEAD"), cancellable = true)
    private void aibot$keepBotBreaking(boolean breaking, CallbackInfo ci) {
        if (BotController.INSTANCE.breaker.isBreaking()) ci.cancel();
    }
}
