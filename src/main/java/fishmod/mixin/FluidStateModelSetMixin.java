package fishmod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import fishmod.features.visuals.LavaToWater;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FluidStateModelSet.class)
public abstract class FluidStateModelSetMixin {

    @ModifyReturnValue(method = "get", at = @At("RETURN"))
    private FluidModel fishmod$lavaToWater(FluidModel original, FluidState state) {
        try {
            return LavaToWater.modelHook((FluidStateModelSet) (Object) this, state, original);
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FluidStateModelSetMixin.1", "lava-to-water model hook failed", t);
            return original;
        }
    }
}
