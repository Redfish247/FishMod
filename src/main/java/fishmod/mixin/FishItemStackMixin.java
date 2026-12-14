package fishmod.mixin;

import fishmod.features.hud.ItemCustomDataHolder;
import fishmod.features.hud.ItemCustomizationStore;
import fishmod.features.hud.RarityTier;
import fishmod.features.hud.RarityTierCache;
import fishmod.utils.data.ItemTools;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
public class FishItemStackMixin implements RarityTierCache, ItemCustomDataHolder {

    @com.llamalad7.mixinextras.injector.ModifyReturnValue(method = "getHoverName", at = @At("RETURN"))
    private Component fishmod$customItemName(Component original) {
        if (!ItemCustomizationStore.hasAny()) return original;
        try {
            String uuid = ItemTools.getUuid((ItemStack) (Object) this);
            if (uuid == null) return original;
            net.minecraft.network.chat.MutableComponent name = ItemCustomizationStore.parsedItemName(uuid);
            if (name != null) return name.setStyle(original.getStyle());
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishItemStackMixin.1", "custom item name lookup failed", t);
        }
        return original;
    }

    @Unique
    private static final java.util.Map<Item, ItemUseAnimation> fishmod$useAnimations = new java.util.IdentityHashMap<>();

    @Inject(method = "getUseAnimation", at = @At("HEAD"), cancellable = true)
    private void fishmod$useModelItemUseAction(CallbackInfoReturnable<ItemUseAnimation> cir) {
        if (!ItemCustomizationStore.hasAny()) return;
        ItemStack self = (ItemStack) (Object) this;
        try {
            Identifier modelId = self.get(DataComponents.ITEM_MODEL);
            if (modelId == null) return;

            Item modelItem = BuiltInRegistries.ITEM.getValue(modelId);
            if (modelItem == null || modelItem == Items.AIR || modelItem == self.getItem()) return;

            cir.setReturnValue(fishmod$useAnimations.computeIfAbsent(modelItem, item -> item.getDefaultInstance().getUseAnimation()));
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishItemStackMixin.2", "model use-animation lookup failed item=" + self.getItem(), t);
        }
    }

    @Unique
    private RarityTier fishmod$itemRarity = null;

    @Override
    public RarityTier fishmod$getItemRarity() { return fishmod$itemRarity; }

    @Override
    public boolean fishmod$hasItemRarity() { return fishmod$itemRarity != RarityTier.NONE; }

    @Override
    public void fishmod$setItemRarity(RarityTier itemRarity) { this.fishmod$itemRarity = itemRarity; }

    @Override
    public boolean fishmod$hasScanned() { return fishmod$itemRarity != null; }

    @Unique
    private Object fishmod$customDataSource = null;
    @Unique
    private CompoundTag fishmod$cachedCustomData = null;

    @Override
    public Object fishmod$getCustomDataSource() { return fishmod$customDataSource; }

    @Override
    public CompoundTag fishmod$getCachedCustomData() { return fishmod$cachedCustomData; }

    @Override
    public void fishmod$setCachedCustomData(Object source, CompoundTag tag) {
        fishmod$customDataSource = source;
        fishmod$cachedCustomData = tag;
    }
}
