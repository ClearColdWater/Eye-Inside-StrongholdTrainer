package io.github.mjtb49.strongholdtrainer.mixin;

import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideDoorRenderer;
import io.github.mjtb49.strongholdtrainer.map.MapControls;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
public abstract class MixinInGameHud {
    // Leave vanilla chat and scoreboard readable on top of a repositioned map.
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/world/ClientWorld;getScoreboard()Lnet/minecraft/scoreboard/Scoreboard;"))
    private void renderFloorMap(MatrixStack matrices, float tickDelta, CallbackInfo ci) {
        MapControls.hud(matrices);
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void renderEyeBeliefDetails(MatrixStack matrices, float tickDelta, CallbackInfo ci) {
        if (!MapControls.sightVisible()) EyeInsideDoorRenderer.renderHud(matrices);
    }
}
