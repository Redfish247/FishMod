package fishmod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import fishmod.features.hud.ItemCustomizationStore;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.resources.model.EquipmentClientInfo;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(EquipmentLayerRenderer.class)
public class ArmorDyeLayerMixin {

    @ModifyExpressionValue(
            method = "renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/layers/EquipmentLayerRenderer;getColorForLayer(Lnet/minecraft/client/resources/model/EquipmentClientInfo$Layer;I)I"),
            require = 0)
    private int fishmod$dyeAnyArmour(int color, @Local(argsOnly = true) ItemStack stack, @Local List<EquipmentClientInfo.Layer> layers) {
        if (color != -1) return color;
        try {
            for (EquipmentClientInfo.Layer layer : layers) if (layer.dyeable().isPresent()) return color;
            Integer dye = ItemCustomizationStore.dyeFor(stack);
            if (dye != null) return dye;
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("ArmorDyeLayerMixin.1", "armour dye lookup failed", t);
        }
        return color;
    }
}
