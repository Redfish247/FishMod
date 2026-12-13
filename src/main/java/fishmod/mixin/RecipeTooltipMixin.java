package fishmod.mixin;

import fishmod.features.hud.RecipeScreen;
import fishmod.utils.config.values.FishSettings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TooltipRenderUtil.class)
public abstract class RecipeTooltipMixin {
    @Inject(method = "extractTooltipBackground", at = @At("HEAD"), cancellable = true, require = 0)
    private static void fishmod$recipeTooltip(GuiGraphicsExtractor ctx, int x, int y, int w, int h, Identifier style, CallbackInfo ci) {
        if (!FishSettings.recipeStyleTooltips) return;
        RecipeScreen.tooltipBackground(ctx, x, y, w, h);
        ci.cancel();
    }
}
