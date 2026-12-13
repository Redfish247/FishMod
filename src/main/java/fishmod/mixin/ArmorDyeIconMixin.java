package fishmod.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import fishmod.features.hud.ItemCustomizationStore;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CuboidItemModelWrapper.class)
public class ArmorDyeIconMixin {

    @Inject(method = "update", at = @At("TAIL"), require = 0)
    private void fishmod$dyeIcon(ItemStackRenderState state, ItemStack stack, ItemModelResolver resolver, ItemDisplayContext context, ClientLevel level, ItemOwner owner, int seed, CallbackInfo ci, @Local ItemStackRenderState.LayerRenderState layer) {
        try {
            if (!layer.tintLayers().isEmpty()) return;
            Integer dye = ItemCustomizationStore.dyeFor(stack);
            if (dye == null) return;
            layer.tintLayers().add(dye.intValue());
            state.appendModelIdentityElement(dye);
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("ArmorDyeIconMixin.1", "armour icon dye failed", t);
        }
    }
}
