package fishmod.features.hud

import fishmod.features.FishHudEditor
import fishmod.features.HudExample
import fishmod.features.HudPreview
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack

object InventoryHud {
    private const val SLOT = 18
    private const val W = 9 * SLOT + 2
    private const val H = 3 * SLOT + 2

    @JvmStatic
    fun init() {
        FishHudEditor.register(
            "Inventory HUD",
            { FishSettings.inventoryHudX }, { v -> FishSettings.inventoryHudX = v },
            { FishSettings.inventoryHudY }, { v -> FishSettings.inventoryHudY = v },
            W, H,
            { FishSettings.inventoryHudScale }, { v -> FishSettings.inventoryHudScale = v },
            { FishSettings.inventoryHudEnabled }
        )
        HudPreview.register("Inventory HUD") { HudExample(W, H) { ctx -> draw(ctx) } }
    }

    private fun draw(ctx: GuiGraphicsExtractor) {
        val mc = Minecraft.getInstance()
        val bg = (FishSettings.inventoryHudBgAlpha * 255 / 100 shl 24) or (FishSettings.inventoryHudBgColor and 0xFFFFFF)
        ctx.fill(0, 0, W, H, bg)
        val slot = (bg and 0xFF000000.toInt()) or (lighten(bg shr 16) shl 16) or (lighten(bg shr 8) shl 8) or lighten(bg)
        val inv = mc.player?.inventory
        for (i in 0 until 27) {
            val x = 1 + (i % 9) * SLOT
            val y = 1 + (i / 9) * SLOT
            ctx.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, slot)
            val st: ItemStack = inv?.getItem(9 + i) ?: continue
            if (st.isEmpty) continue
            ctx.item(st, x + 1, y + 1)
            ctx.itemDecorations(mc.font, st, x + 1, y + 1)
        }
    }

    private fun lighten(c: Int) = minOf(255, (c and 0xFF) + 0x18)

    @JvmStatic
    fun renderHud(ctx: GuiGraphicsExtractor) {
        if (!FishSettings.inventoryHudEnabled) return
        if (Minecraft.getInstance().player == null) return
        val sc = FishSettings.inventoryHudScale.toFloat()
        ctx.pose().pushMatrix()
        try {
            ctx.pose().translate(FishSettings.inventoryHudX.toFloat(), FishSettings.inventoryHudY.toFloat())
            ctx.pose().scale(sc, sc)
            draw(ctx)
        } catch (e: Exception) {
            FishDiag.fail("InventoryHud.1", "inventory hud render failed", e)
        } finally {
            ctx.pose().popMatrix()
        }
    }
}
