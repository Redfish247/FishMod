package fishmod.mixin;

import fishmod.utils.config.values.VisualSettings;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Slot.class)
public abstract class HideOffhandSlotMixin {
    @Shadow @Final public Container container;
    @Shadow public abstract int getContainerSlot();

    @Inject(method = "isActive", at = @At("HEAD"), cancellable = true)
    private void fishmod$hideOffhand(CallbackInfoReturnable<Boolean> cir) {
        if (VisualSettings.renderOptimizer && VisualSettings.roHideOffhandSlot
                && container instanceof Inventory && getContainerSlot() == Inventory.SLOT_OFFHAND) cir.setReturnValue(false);
    }
}
