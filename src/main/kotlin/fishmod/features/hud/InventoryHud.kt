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
        grid { x, y, w, h, c -> ctx.fill(x, y, x + w, y + h, c) }
        val inv = mc.player?.inventory
        for (i in 0 until 27) {
            val x = 1 + (i % 9) * SLOT
            val y = 1 + (i / 9) * SLOT
            val st: ItemStack = inv?.getItem(9 + i) ?: continue
            if (st.isEmpty) continue
            ctx.item(st, x + 1, y + 1)
            ctx.itemDecorations(mc.font, st, x + 1, y + 1)
        }
    }

    private fun lighten(c: Int) = minOf(255, (c and 0xFF) + 0x18)

    fun grid(fill: (Int, Int, Int, Int, Int) -> Unit) {
        val rgb = FishSettings.inventoryHudBgColor
        val border = (FishSettings.inventoryHudBgAlpha * 255 / 100 shl 24) or (rgb and 0xFFFFFF)
        val slot = (FishSettings.inventoryHudSlotAlpha * 255 / 100 shl 24) or (lighten(rgb shr 16) shl 16) or (lighten(rgb shr 8) shl 8) or lighten(rgb)
        for (c in 0..9) fill(c * SLOT, 0, 2, H, border)
        for (c in 0 until 9) {
            val x = 2 + c * SLOT
            for (r in 0..3) fill(x, r * SLOT, SLOT - 2, 2, border)
            for (r in 0 until 3) fill(x, 2 + r * SLOT, SLOT - 2, SLOT - 2, slot)
        }
    }

    class Preview : fishmod.features.FishModScreen.Setting("", "") {
        override fun getHeight() = H + 6
        override fun render(ctx: GuiGraphicsExtractor, leftX: Int, rightX: Int, settingY: Int, mouseX: Int, mouseY: Int, tr: net.minecraft.client.gui.Font) {
            val ox = leftX + 2
            val oy = settingY + 3
            grid { x, y, w, h, c -> fishmod.utils.rendering.UiRecorder.fillRect((ox + x).toFloat(), (oy + y).toFloat(), w.toFloat(), h.toFloat(), c) }
        }
    }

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
