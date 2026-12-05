package fishmod.mixin;

import fishmod.utils.debug.DevReload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "net.fabricmc.fabric.impl.base.event.ArrayBackedEvent", remap = false)
public class DevReloadEventMixin {
    @ModifyVariable(method = "register*", at = @At("HEAD"), argsOnly = true, ordinal = 0, remap = false)
    private Object fishmod$wrapListener(Object listener) {
        return DevReload.wrap(this, listener);
    }
}
