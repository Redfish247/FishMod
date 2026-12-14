package fishmod.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fishmod.utils.config.values.FishSettings;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
public class PerspectiveToggleMixin {

    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/CameraType;cycle()Lnet/minecraft/client/CameraType;"))
    private CameraType fishmod$cycleSkippingFrontFacing(CameraType type, Operation<CameraType> original) {
        if (FishSettings.disableFrontFacingCamera && type == CameraType.THIRD_PERSON_BACK) {
            return CameraType.FIRST_PERSON;
        }
        return original.call(type);
    }
}
