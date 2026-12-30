package io.github.mjtb49.strongholdtrainer.mixin;

import io.github.mjtb49.strongholdtrainer.map.MapControls;
import net.minecraft.client.options.GameOptions;
import net.minecraft.client.options.KeyBinding;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameOptions.class)
public class MixinMapKeys {
    @Shadow @Final @Mutable public KeyBinding[] keysAll;

    @Inject(method = "load", at = @At("HEAD"))
    private void registerMapKeys(CallbackInfo ci) {
        keysAll = MapControls.register(keysAll);
    }
}
