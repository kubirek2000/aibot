package pl.aibot.mixin;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import pl.aibot.core.BotController;

/**
 * Bot obraca kamerę 20 razy na sekundę (co tick), a vanilla nie wygładza
 * obrotu lokalnego gracza. Gdy bot jest włączony, płynnie przechodzimy
 * w każdej klatce od kąta z poprzedniego ticku do aktualnego.
 */
@Mixin(ClientPlayerEntity.class)
public class ClientPlayerEntityMixin {
    @Inject(method = "getYaw(F)F", at = @At("HEAD"), cancellable = true)
    private void aibot$smoothYaw(float tickProgress, CallbackInfoReturnable<Float> cir) {
        Entity self = (Entity) (Object) this;
        if (BotController.INSTANCE.isEnabled() && !self.hasVehicle()) {
            cir.setReturnValue(MathHelper.lerpAngleDegrees(tickProgress, self.lastYaw, self.getYaw()));
        }
    }

    @Inject(method = "getPitch(F)F", at = @At("HEAD"), cancellable = true)
    private void aibot$smoothPitch(float tickProgress, CallbackInfoReturnable<Float> cir) {
        Entity self = (Entity) (Object) this;
        if (BotController.INSTANCE.isEnabled()) {
            cir.setReturnValue(MathHelper.lerp(tickProgress, self.lastPitch, self.getPitch()));
        }
    }
}
