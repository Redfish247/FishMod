package fishmod.mixin;

import fishmod.utils.debug.DevReload;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = KeyMappingHelper.class, remap = false)
public class DevReloadKeyMixin {
    @Inject(method = "registerKeyMapping", at = @At("HEAD"), cancellable = true, remap = false)
    private static void fishmod$reuseKey(KeyMapping key, CallbackInfoReturnable<KeyMapping> cir) {
        KeyMapping old = DevReload.existingKey(key.getName());
        if (old != null) cir.setReturnValue(old);
    }

    @Inject(method = "registerKeyMapping", at = @At("RETURN"), remap = false)
    private static void fishmod$rememberKey(KeyMapping key, CallbackInfoReturnable<KeyMapping> cir) {
        DevReload.rememberKey(cir.getReturnValue());
    }
}
