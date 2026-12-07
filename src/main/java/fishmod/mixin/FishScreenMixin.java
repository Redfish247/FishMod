package fishmod.mixin;

import fishmod.features.dungeon.trackers.SessionStats;
import fishmod.features.inventory.InvSearchBar;
import fishmod.features.inventory.WardrobeHotkeys;
import fishmod.utils.config.values.FishSettings;
import fishmod.utils.debug.FishDiag;
import fishmod.utils.rendering.DrawHooks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = AbstractContainerScreen.class, priority = 1100)
public abstract class FishScreenMixin<T extends AbstractContainerMenu> extends Screen {

    protected FishScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void fishmod$drawOverlays(GuiGraphicsExtractor context, int mouseX, int mouseY, float deltaTicks, CallbackInfo ci) {
        AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
        try {
            Slot hs = ((fishmod.mixin.accessors.HandledScreenAccessor) (Object) this).fishmod$getHoveredSlot();
            fishmod.features.hud.ScrollableTooltip.trackHoveredSlot(hs != null && !hs.getItem().isEmpty() ? hs.index : -1);
        } catch (Throwable t) { FishDiag.fail("FishScreenMixin.9", "hovered slot tracking failed", t); }
        if (FishSettings.inventorySearchEnabled) {
            try { InvSearchBar.render(context, mouseX, mouseY, deltaTicks); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.1", "InvSearchBar.render failed", t); }
        }
        if (FishSettings.leapMenuEnabled) {
            try { fishmod.features.dungeon.LeapMenu.render(context, mouseX, mouseY, self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.2", "LeapMenu.render failed", t); }
        }
        try { fishmod.features.party.PartyFinderPanel.render(context, mouseX, mouseY, self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.3", "PartyFinderPanel.render failed", t); }
        if (FishSettings.storageFeatureEnabled && FishSettings.storageOverlayEnabled) {
            try { fishmod.features.inventory.StorageOverlay.render(context, mouseX, mouseY, self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.4", "StorageOverlay.render failed", t); }
        }
        if (FishSettings.croesusProfitEnabled || FishSettings.croesusHighlightEnabled) {
            try { fishmod.features.dungeon.trackers.CroesusProfit.render(context, self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.5", "CroesusProfit.render failed", t); }
        }
        if (FishSettings.anitaProfitEnabled) {
            try { fishmod.features.hud.AnitaShop.render(context, self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.20", "AnitaShop.render failed", t); }
        }
        if (FishSettings.containerValueEnabled) {
            try { fishmod.features.inventory.ContainerValue.render(context, self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.6", "ContainerValue.render failed", t); }
        }
        try { fishmod.features.garden.visitors.Visitors.renderShopping(context, self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.16", "Visitors.renderShopping failed", t); }
        if (FishSettings.auctionPriceAutofillEnabled) {
            try { fishmod.features.hud.AuctionPriceAutofill.trackScreen(self); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.7", "AuctionPriceAutofill.trackScreen failed", t); }
        }
        if (FishSettings.terminalRenderMode == 1) {
            try {
                if (fishmod.features.dungeon.floor7.terminal.TermCustomGui.suppressVanilla(self)) {
                    fishmod.features.dungeon.floor7.terminal.TermCustomGui.render(context, this.width, this.height);
                }
            } catch (Throwable t) { FishDiag.fail("FishScreenMixin.8", "TermCustomGui.render failed", t); }
        }
        if (self instanceof fishmod.features.dungeon.floor7.terminal.TermSimScreen ts) {
            try { ts.overlay(context); } catch (Throwable t) { FishDiag.fail("FishScreenMixin.10", "term sim overlay failed", t); }
        }
    }

    @Inject(method = "extractSlots", at = @At("HEAD"), cancellable = true)
    private void fishmod$customTermHideSlots(GuiGraphicsExtractor context, int mouseX, int mouseY, CallbackInfo ci) {
        if (fishmod.features.dungeon.floor7.terminal.TermCustomGui.suppressVanilla(this)) { ci.cancel(); return; }
        if (fishmod.features.inventory.StorageOverlay.isActive((AbstractContainerScreen<?>) (Object) this)) { ci.cancel(); return; }
        if (fishmod.features.dungeon.LeapMenu.isActive((AbstractContainerScreen<?>) (Object) this)) ci.cancel();
    }

    @Inject(method = "extractLabels", at = @At("HEAD"), cancellable = true)
    private void fishmod$hideLeapMenuLabels(GuiGraphicsExtractor context, int mouseX, int mouseY, CallbackInfo ci) {
        if (fishmod.features.dungeon.LeapMenu.isActive((AbstractContainerScreen<?>) (Object) this)) ci.cancel();
    }

    @Inject(method = "extractTooltip", at = @At("HEAD"), cancellable = true)
    private void fishmod$hideTooltipInCustomTermGui(GuiGraphicsExtractor context, int mouseX, int mouseY, CallbackInfo ci) {
        if (fishmod.features.dungeon.floor7.terminal.TermCustomGui.suppressVanilla(this)) { ci.cancel(); return; }
        if (fishmod.features.inventory.StorageOverlay.isActive((AbstractContainerScreen<?>) (Object) this)) { ci.cancel(); return; }
        ItemStack seen = fishmod.features.general.ExperimentSolver.tooltipFor(((fishmod.mixin.accessors.HandledScreenAccessor) (Object) this).fishmod$getHoveredSlot());
        if (seen != null) {
            context.setTooltipForNextFrame(net.minecraft.client.Minecraft.getInstance().font, seen, mouseX, mouseY);
            ci.cancel();
        }
    }

    @Inject(method = "extractSlot", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;item(Lnet/minecraft/world/item/ItemStack;III)V"))
    public void fishmod$slotBackground(GuiGraphicsExtractor context, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        if (DrawHooks.INVENTORY_SLOT_BEFORE.isEmpty()) return;
        ItemStack stack = slot.getItem();
        DrawHooks.currentSlot = slot;
        try {
            DrawHooks.INVENTORY_SLOT_BEFORE.invoke(event -> event.draw(context, stack, slot.x, slot.y));
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.11", "slot before-draw event failed slot=" + slot.index, t);
        }
        DrawHooks.currentSlot = null;
    }

    @com.llamalad7.mixinextras.injector.WrapWithCondition(method = "extractSlot", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;itemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V"))
    private boolean fishmod$hideClickedNumbers(GuiGraphicsExtractor context, net.minecraft.client.gui.Font font, ItemStack stack, int x, int y, String text, GuiGraphicsExtractor ctx, Slot slot, int mouseX, int mouseY) {
        try {
            return !fishmod.features.dungeon.floor7.terminal.TerminalSolver.hideSlotCount(slot);
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.18", "terminal slot count hide check failed", t);
            return true;
        }
    }

    @Inject(method = "extractSlot", at = @At(value = "TAIL"))
    public void drawAfter(GuiGraphicsExtractor context, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        if (DrawHooks.INVENTORY_SLOT_AFTER.isEmpty()) return;
        ItemStack stack = slot.getItem();
        DrawHooks.currentSlot = slot;
        try {
            DrawHooks.INVENTORY_SLOT_AFTER.invoke(event -> event.draw(context, stack, slot.x, slot.y));
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.12", "slot after-draw event failed slot=" + slot.index, t);
        }
        DrawHooks.currentSlot = null;
    }

    @Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V", at = @At("HEAD"), cancellable = true)
    private void fishmod$slotLock(Slot slot, int slotId, int button, net.minecraft.world.inventory.ContainerInput input, CallbackInfo ci) {
        try {
            fishmod.features.general.ExperimentSolver.onSlotClicked(slotId);
            if (fishmod.features.inventory.SlotLocking.onSlotClicked(slot, slotId, input)) ci.cancel();
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.13", "slot lock click check failed slotId=" + slotId, t);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void fishmod$screenKey(KeyEvent input, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (fishmod.features.extras.ResourceList.keyPressed(input)) { cir.setReturnValue(true); return; }
            if (fishmod.features.hud.SkyItemList.keyPressed(input)) { cir.setReturnValue(true); return; }
            if (fishmod.features.inventory.StorageOverlay.searchKeyPressed(input, (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }
            if (InvSearchBar.keyPressed(input)) { cir.setReturnValue(true); return; }
            if (fishmod.features.inventory.SlotLocking.keyPressed(input, (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }
            if (fishmod.features.inventory.StorageOverlay.keyPressed(input, (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }
            if (fishmod.features.dungeon.LeapMenu.keyPressed(input.key(), (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }
            if (fishmod.features.inventory.PetKeybinds.keyPressed(input, (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }
            if (WardrobeHotkeys.keyPressed(input, (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.14", "container keyPressed hooks failed key=" + input.key(), t);
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void fishmod$screenClick(MouseButtonEvent click, boolean doubled, CallbackInfoReturnable<Boolean> cir) {
        try {
            double cx = click.x(), cy = click.y();

            if (fishmod.features.hud.SkyItemList.onClick(click, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.extras.ResourceList.onClick(click)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.dungeon.floor7.terminal.TermCustomGui.suppressVanilla(this)) {
                int idx = fishmod.features.dungeon.floor7.terminal.TermCustomGui.slotAt((int) cx, (int) cy);
                fishmod.features.dungeon.floor7.terminal.TermCustomGui.handleClick(
                        (AbstractContainerScreen<?>) (Object) this, idx, fishmod.compat.GLFW.btn(click));
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.dungeon.floor7.terminal.TerminalSolver.onMouseClick(
                    fishmod.compat.GLFW.btn(click), (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.inventory.StorageOverlay.onOverlayClick(click, doubled, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.inventory.SlotBinds.onMouseClick(click, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.dungeon.LeapMenu.mouseClicked(fishmod.compat.GLFW.btn(click), cx, cy, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.party.PartyFinderPanel.mouseClicked(fishmod.compat.GLFW.btn(click), cx, cy, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.garden.visitors.Visitors.mouseClicked(click, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }

            if (SessionStats.handleScreenClick(cx, cy)) {
                cir.setReturnValue(true);
                return;
            }

            if (fishmod.features.inventory.PetKeybinds.mouseClicked(click, (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }
            if (WardrobeHotkeys.mouseClicked(click, (AbstractContainerScreen<?>) (Object) this)) { cir.setReturnValue(true); return; }

            InvSearchBar.onMouseClick(click);
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.15", "container mouseClicked hooks failed button=" + fishmod.compat.GLFW.btn(click), t);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void fishmod$storageScroll(double mx, double my, double hz, double vt, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (fishmod.features.hud.SkyItemList.onScroll(mx, my, vt, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }
            if (fishmod.features.inventory.StorageOverlay.mouseScrolled(vt, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }
            if (fishmod.features.party.PartyFinderPanel.mouseScrolled(mx, my, vt, (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
                return;
            }
            if (fishmod.features.hud.ScrollableTooltip.isEnabled()) {
                Slot hs = ((fishmod.mixin.accessors.HandledScreenAccessor) (Object) this).fishmod$getHoveredSlot();
                if (hs != null && !hs.getItem().isEmpty()) {
                    long win = net.minecraft.client.Minecraft.getInstance().getWindow().handle();
                    boolean shift = fishmod.compat.GLFW.glfwGetKey(win, fishmod.compat.GLFW.GLFW_KEY_LEFT_SHIFT) == fishmod.compat.GLFW.GLFW_PRESS
                            || fishmod.compat.GLFW.glfwGetKey(win, fishmod.compat.GLFW.GLFW_KEY_RIGHT_SHIFT) == fishmod.compat.GLFW.GLFW_PRESS;
                    boolean ctrl = fishmod.compat.GLFW.glfwGetKey(win, fishmod.compat.GLFW.GLFW_KEY_LEFT_CONTROL) == fishmod.compat.GLFW.GLFW_PRESS
                            || fishmod.compat.GLFW.glfwGetKey(win, fishmod.compat.GLFW.GLFW_KEY_RIGHT_CONTROL) == fishmod.compat.GLFW.GLFW_PRESS;
                    if (fishmod.features.hud.ScrollableTooltip.onScroll(vt, hs.index, shift, ctrl)) {
                        cir.setReturnValue(true);
                    }
                }
            }
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.21", "container mouseScrolled hooks failed", t);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void fishmod$storageRelease(MouseButtonEvent click, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (fishmod.features.hud.SkyItemList.onRelease()) {
                cir.setReturnValue(true);
                return;
            }
            if (fishmod.features.inventory.StorageOverlay.mouseReleased((AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
            }
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.22", "container mouseReleased hooks failed", t);
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void fishmod$storageDrag(MouseButtonEvent click, double dx, double dy, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (fishmod.features.hud.SkyItemList.onDrag(click.y())) {
                cir.setReturnValue(true);
                return;
            }
            if (fishmod.features.inventory.StorageOverlay.mouseDragged(click.x(), click.y(), (AbstractContainerScreen<?>) (Object) this)) {
                cir.setReturnValue(true);
            }
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.23", "container mouseDragged hooks failed", t);
        }
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void fishmod$storageClosed(CallbackInfo ci) {
        try {
            fishmod.features.inventory.StorageOverlay.onClosed();
            fishmod.features.hud.SkyItemList.onClosed();
            fishmod.features.hud.ScrollableTooltip.resetScroll();
            fishmod.features.dungeon.floor7.terminal.TerminalSolver.onScreenClosed();
            fishmod.features.inventory.SlotBinds.onClose();
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishScreenMixin.17", "container close hooks failed", t);
        }
    }
}
