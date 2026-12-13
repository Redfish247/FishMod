package fishmod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import fishmod.features.hud.ItemCustomizationStore;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DyedItemColor.class)
public class DyedItemColorMixin {

    @ModifyReturnValue(method = "getOrDefault", at = @At("RETURN"), require = 0)
    private static int fishmod$customDyeColor(int originalColor, ItemStack stack, int defaultColor) {
        try {
            Integer dye = ItemCustomizationStore.dyeFor(stack);
            if (dye != null) return dye;
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("DyedItemColorMixin.1", "custom dye color lookup failed", t);
        }
        return originalColor;
    }
}
