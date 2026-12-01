package fishmod.mixin;

import fishmod.features.general.CompactTab;
import fishmod.utils.config.values.FishSettings;
import fishmod.utils.rendering.FishHudLayer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerTabOverlay.class)
public class PlayerListHudMixin {
    @Shadow private Component header;
    @Shadow private Component footer;
    private Component fishmod$hSrc;
    private String fishmod$hStr = "";
    private Component fishmod$fSrc;
    private String fishmod$fStr = "";

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void fishmod$compactTab(GuiGraphicsExtractor context, int scaledWindowWidth, Scoreboard scoreboard,
                                    Objective objective, CallbackInfo ci) {
        FishHudLayer.tabStart();
        if (!FishSettings.compactTabEnabled) return;
        if (!CompactTab.shouldRender()) return;
        if (header != fishmod$hSrc) { fishmod$hSrc = header; fishmod$hStr = header == null ? "" : header.getString(); }
        if (footer != fishmod$fSrc) { fishmod$fSrc = footer; fishmod$fStr = footer == null ? "" : footer.getString(); }
        try {
            fishmod.utils.debug.MixinGuard.run("PlayerListHudMixin.1", "compact tab render failed",
                    () -> CompactTab.render(context, scaledWindowWidth,
                            fishmod$hStr, fishmod$fStr));
        } finally { FishHudLayer.tabEnd(); }
        ci.cancel();
    }

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void fishmod$tabEnd(GuiGraphicsExtractor context, int scaledWindowWidth, Scoreboard scoreboard,
                                Objective objective, CallbackInfo ci) {
        FishHudLayer.tabEnd();
    }
}
