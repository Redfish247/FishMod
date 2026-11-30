package fishmod.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import fishmod.cosmetic.NametagStatsHolder;
import fishmod.utils.SkyblockLocation;
import fishmod.utils.config.values.DungeonSettings;
import fishmod.utils.config.values.FishSettings;
import fishmod.utils.config.values.VisualSettings;
import fishmod.utils.data.EntityTools;
import fishmod.utils.dungeon.DungeonRole;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import fishmod.cosmetic.NameRewriter;
import fishmod.cosmetic.NickState;
import fishmod.cosmetic.prestige.PrestigeLevelColors;
import net.minecraft.ChatFormatting;
import net.minecraft.world.entity.decoration.ArmorStand;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

@Mixin(EntityRenderer.class)
public class FishEntityRenderMixin<T extends Entity, S extends EntityRenderState> {

    @org.spongepowered.asm.mixin.Unique
    //? if <26.3 {
    private static final float[] IDENTITY_SCALE = {1.0f, 1.0f, 1.0f};

    @Inject(method = "extractRenderState", at = @At("TAIL"), order = 2000)
    public void fishmod$noMenuPreviewTag(T entity, S state, float tickProgress, CallbackInfo ci) {
        if (fishmod.cosmetic.PlayerModel.menuPreview) {
            state.nameTag = null;
            state.scoreText = null;
            ((NametagStatsHolder) state).fishmod$setNametagStats(null);
        }
    }
    //?}

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    public void fishmod$adjustNameTag(T entity, S state, float tickProgress, CallbackInfo ci) {
        if (fishmod.utils.debug.FishDebug.skipExtract) return;
        try {
            if (DungeonSettings.hideBlazeTags && state.nameTag != null && SkyblockLocation.inDungeon()
                    && !(entity instanceof net.minecraft.world.entity.player.Player)) {
                String nameTagText = state.nameTag.getString();
                if (nameTagText.contains("Blaze")) {
                    state.nameTag = null;
                }
            }
            if (entity instanceof RemotePlayer player && DungeonSettings.roleNameTags && SkyblockLocation.inDungeon()) {
                if (DungeonRole.isTeammate(player)) {
                    state.nameTag = null;
                }
            }

            if (entity instanceof Player sized) {
                //? if <26.3 {
                float[] sc = (FishSettings.playerSizeEnabled || FishSettings.forceOthersSizeEnabled || FishSettings.playerSizeShared)
                        ? fishmod.cosmetic.PlayerSize.scaleFor(sized) : IDENTITY_SCALE;
                //?} else {
                /*float[] sc = fishmod.cosmetic.PlayerSize.scaleFor(sized);
                *///?}
                ((fishmod.cosmetic.ScaleHolder) state).fishmod$setScale(sc[0], sc[1], sc[2]);
                if (sc[1] != 1.0f && state.nameTagAttachment != null) {
                    state.nameTagAttachment = state.nameTagAttachment.add(0, sized.getBbHeight() * (sc[1] - 1.0), 0);
                }
            }

            if (entity instanceof RemotePlayer teammate) {
                int outline = fishmod.features.dungeon.PlayerHighlight.outlineColor(teammate);
                if (outline != EntityRenderState.NO_OUTLINE) state.outlineColor = outline;
            }

            if (fishmod.features.fishing.FishingWorld.anyOn) {
                int fishGlow = fishmod.features.fishing.RareMobHighlight.glowColor(entity);
                if (fishGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = fishGlow;
            }

            int dianaGlow = fishmod.features.diana.RareMobs.glowColor(entity);
            if (dianaGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = dianaGlow;

            int miniGlow = fishmod.features.slayer.SlayerMiniHighlight.glowColor(entity);
            if (miniGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = miniGlow;
            //? if <26.3 {

            int attuneGlow = fishmod.features.slayer.SlayerQol.glowColor(entity);
            if (attuneGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = attuneGlow;
            //?}

            int dgGlow = fishmod.features.dungeon.DungeonExtras.glowColor(entity);
            if (dgGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = dgGlow;
            int trevorGlow = fishmod.features.extras.TrevorHelper.glowColor(entity);
            if (trevorGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = trevorGlow;
            int jerryGlow = fishmod.features.events.JerryHighlight.glowColor(entity);
            if (jerryGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = jerryGlow;
            int carnivalGlow = fishmod.features.events.CarnivalShootout.glowColor(entity);
            if (carnivalGlow != EntityRenderState.NO_OUTLINE) state.outlineColor = carnivalGlow;

            if (VisualSettings.hideMobFire) {
                state.displayFireAnimation = false;
            } else if (entity instanceof Player player && VisualSettings.hideBurningInf5) {
                if (EntityTools.isClientPlayer(player)) {
                    state.displayFireAnimation = false;
                }
            }

            if (entity instanceof Player p && EntityTools.isClientPlayer(p)
                    && FishSettings.nickPreviewEnabled && FishSettings.nickPreviewYOffset != 0.0
                    && state.nameTagAttachment != null) {
                state.nameTagAttachment = state.nameTagAttachment.add(0, FishSettings.nickPreviewYOffset, 0);
            }

            List<Component> statLines = null;
            if (FishSettings.nametagStatsEnabled && state.nameTag != null && entity instanceof Player pl) {
                if (EntityTools.isClientPlayer(pl)) {
                    String playerName = pl.getName().getString();
                    statLines = fishmod.features.cosmetics.NametagStats.linesFor(playerName);
                }
            }
            if (statLines != null && !statLines.isEmpty() && !FishSettings.nametagStatsAbove && state.nameTagAttachment != null) {
                state.nameTagAttachment = state.nameTagAttachment.add(0, statLines.size() * 10 * 0.025, 0);
            }
            ((NametagStatsHolder) state).fishmod$setNametagStats(statLines);
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishEntityRenderMixin.1", "nametag render-state adjust failed entity=" + entity.getType(), t);
        }
    }

    @Inject(
        method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V",
        at = @At("TAIL")
    )
    private void fishmod$extraNametagLines(S state, PoseStack poseStack, SubmitNodeCollector collector,
                                          CameraRenderState cameraRenderState, int baseOffset, CallbackInfo ci) {
        List<Component> lines = ((NametagStatsHolder) state).fishmod$getNametagStats();
        if (lines == null || lines.isEmpty()) return;
        boolean above = FishSettings.nametagStatsAbove;
        int y = above ? baseOffset - (state.scoreText != null ? 20 : 10) : baseOffset + 10;
        try {
            for (Component line : lines) {
                fishmod.compat.NameTagCompat.submit(collector, poseStack, state, y, line, cameraRenderState);
                y += above ? -10 : 10;
            }
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishEntityRenderMixin.2", "extra nametag lines submit failed lines=" + lines.size(), t);
        }
    }

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    //? if <26.3 {
    private void fishmod$cullEntities(T entity, Frustum frustum, double camX, double camY, double camZ,
    //?} else {
    /*private void fishmod$cullEntities(T entity, Frustum frustum, double camX, double camY, double camZ, float unused,
    *///?}
                                     CallbackInfoReturnable<Boolean> cir) {
        if (fishmod.utils.debug.FishDebug.skipCull) return;
        try {
            if (fishmod.features.fishing.FishingWorld.anyOn && fishmod.features.fishing.HideHooks.shouldHide(entity)) {
                cir.setReturnValue(false);
                return;
            }
            if (fishmod.features.rift.RiftMobs.INSTANCE.shouldHideSlime(entity)) {
                cir.setReturnValue(false);
                return;
            }
            if (fishmod.features.dungeon.DungeonExtras.hideSkull(entity)) {
                cir.setReturnValue(false);
                return;
            }
            if (fishmod.features.visuals.MiningBoxes.hideGhost(entity)) {
                cir.setReturnValue(false);
                return;
            }
            if (fishmod.features.dungeon.solvers.odin.BlazeSolver.INSTANCE.shouldHideMob(entity)) {
                cir.setReturnValue(false);
                return;
            }
            if (fishmod.features.slayer.SlayerQol.hideBoss(entity)) {
                cir.setReturnValue(false);
                return;
            }
            if (entity instanceof Player && fishmod.features.dungeon.LeapAnnounce.hidePlayersNow()
                    && entity != Minecraft.getInstance().player) {
                cir.setReturnValue(false);
                return;
            }
            if (!VisualSettings.renderOptimizer) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || entity == mc.player) return;

            if (VisualSettings.hideNearbyPlayers && entity instanceof Player) {
                double r = VisualSettings.hidePlayersRadius;
                if (r > 0 && entity.distanceToSqr(mc.player) <= r * r) {
                    cir.setReturnValue(false);
                    return;
                }
            }

            if (VisualSettings.hideDeadMobs && entity instanceof LivingEntity le
                    && (le.isDeadOrDying() || le.getHealth() <= 0f)) {
                cir.setReturnValue(false);
                return;
            }

            if (fishmod.features.visuals.RenderOptimizer.hideDeathAnimation()) {
                if (entity instanceof net.minecraft.world.entity.decoration.ArmorStand) {
                    if (fishmod.features.visuals.RenderOptimizer.hideDyingArmorStands()
                            && entity.getVehicle() instanceof LivingEntity mount && mount.deathTime > 0) {
                        cir.setReturnValue(false);
                    }
                } else if (entity instanceof LivingEntity dying && dying.deathTime > 0) {
                    cir.setReturnValue(false);
                }
            }
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishEntityRenderMixin.3", "entity cull check failed entity=" + entity.getType(), t);
        }
    }

    //? if >=26.3 {
    //?}
    @org.spongepowered.asm.mixin.Unique
    private static final java.util.regex.Pattern fishmod$PET_LEVEL = java.util.regex.Pattern.compile("^\\s*\\[(?:Lvl? ?)?\\d+]\\s*(?=[^❤]+$)");

    @org.spongepowered.asm.mixin.Unique
    private static final java.util.HashMap<Integer, Component[]> fishmod$PET_CACHE = new java.util.HashMap<>();

    @ModifyReturnValue(method = "getNameTag(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/network/chat/Component;", at = @At("RETURN"))
    private Component fishmod$cosmeticNameTag(Component original, Entity entity) {
        if (original == null || fishmod.utils.debug.FishDebug.skipName) return original;
        if (entity instanceof ArmorStand) {
            Component dmg = fishmod.features.visuals.RenderOptimizer.damageNameTag(entity, original);
            if (dmg != original) return dmg;
        }
        if (FishSettings.petNametagHideLevel && entity instanceof ArmorStand) {
            //? if >=26.3 {
            //?}
            Component[] hit = fishmod$PET_CACHE.get(entity.getId());
            if (hit != null && hit[0] == original) return hit[1];
            String plain = ChatFormatting.stripFormatting(original.getString());
            java.util.regex.Matcher m = fishmod$PET_LEVEL.matcher(plain);
            Component out = m.find() ? NameRewriter.dropVisiblePrefix(original, m.end()) : original;
            if (fishmod$PET_CACHE.size() > 2048) fishmod$PET_CACHE.clear();
            fishmod$PET_CACHE.put(entity.getId(), new Component[]{original, out});
            return out;
        }
        java.util.UUID owner = entity instanceof Player ? entity.getUUID() : fishmod.cosmetic.PlayerModel.ownerOf(entity);
        boolean player = owner != null;
        boolean prestige = player && FishSettings.prestigeColorsEnabled && FishSettings.prestigeColorsNametags;
        boolean badges = player && FishSettings.badgesEnabled && FishSettings.badgesOnNametags;
        if (!NickState.isActive() && fishmod.cosmetic.RemoteNicks.isEmpty() && !prestige && !badges) return original;
        try {
            return fishmod.cosmetic.NameDecorCache.NAMETAG.get(entity.getUUID(), original, () -> fishmod$decorate(original, owner, prestige, badges));
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishEntityRenderMixin.cosmetic", "nametag decorate failed entity=" + entity.getType(), t);
            return original;
        }
    }

    private static Component fishmod$decorate(Component original, java.util.UUID uuid, boolean prestige, boolean badges) {
        Component out = original;
        if (NickState.isActive()) {
            String real = NickState.realName();
            if (!real.isEmpty() && out.getString().contains(real))
                out = NameRewriter.replaceName(out, real, NickState.asComponent());
        }
        if (uuid != null && uuid.version() == 4) out = fishmod.cosmetic.RemoteNicks.applyResolvedOnly(out);
        if (prestige) out = PrestigeLevelColors.colorizeLevelPrefix(out);
        if (badges) out = fishmod.cosmetic.badge.BadgeRenderer.insertKnown(out, uuid.toString().replace("-", ""));
        return out;
    }
}
