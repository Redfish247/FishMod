package fishmod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.platform.FramerateLimitTracker;
import fishmod.features.extras.ExtrasSettings;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FramerateLimitTracker.class)
public class UnfocusedFpsMixin {
    @ModifyReturnValue(method = "getFramerateLimit", at = @At("RETURN"))
    private int fishmod$unfocusedCap(int original) {
        if (!ExtrasSettings.unfocusedFps || Minecraft.getInstance().isWindowActive()) return original;
        return Math.min(original, Math.max(1, ExtrasSettings.unfocusedFpsLimit));
    }
}
