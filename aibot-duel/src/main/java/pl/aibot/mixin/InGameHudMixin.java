package pl.aibot.mixin;

import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.aibot.core.BotController;

/** Przekazuje duże napisy z ekranu do ./aiauto. */
@Mixin(InGameHud.class)
public class InGameHudMixin {
    @Inject(method = "setTitle", at = @At("HEAD"))
    private void aibot$title(Text title, CallbackInfo ci) {
        BotController.INSTANCE.toggle.onTitle(BotController.INSTANCE, title.getString());
    }

    @Inject(method = "setSubtitle", at = @At("HEAD"))
    private void aibot$subtitle(Text subtitle, CallbackInfo ci) {
        BotController.INSTANCE.toggle.onTitle(BotController.INSTANCE, subtitle.getString());
    }
}
