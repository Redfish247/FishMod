package fishmod.features.garden

import com.mojang.brigadier.arguments.StringArgumentType
import fishmod.utils.rendering.DrawHooks
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import fishmod.mixin.accessors.HandledScreenAccessor
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import fishmod.features.garden.GardenExtraSettings as X

object GardenPlots {

    private val PLOT = Regex("""^Plot\s*-?\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val PRICE = Regex("""([\d,]+)\s+(Copper|Coins|Gems|Garden Experience)""", RegexOption.IGNORE_CASE)

    private val DEFAULT = listOf(
        "21", "13", "9", "14", "22",
        "15", "5", "1", "6", "16",
        "10", "2", "barn", "3", "11",
        "17", "7", "4", "8", "18",
        "23", "19", "12", "20", "24",
    )
    private var grid = DEFAULT
    private const val CELL = 18
    private const val GAP = 2

    private fun learn() {
        val found = HashMap<Int, String>()
        for (s in GardenExtras.screen()?.menu?.slots ?: return) {
            val n = PLOT.find(GardenExtras.name(s.item))?.groupValues?.get(1) ?: continue
            found[s.index] = n
        }
        if (found.size < 20) return
        val idx = found.keys.sorted()
        val r0 = idx.minOf { it / 9 }
        val c0 = idx.minOf { it % 9 }
        val g = Array(25) { "" }
        for ((i, n) in found) {
            val r = i / 9 - r0
            val c = i % 9 - c0
            if (r in 0..4 && c in 0..4) g[r * 5 + c] = n
        }
        g[12] = "barn"
        if (g.all { it.isNotEmpty() }) grid = g.toList()
    }

    private fun cellAt(screen: AbstractContainerScreen<*>, mx: Double, my: Double): Int {
        val a = screen as HandledScreenAccessor
        val x0 = a.bgX + a.bgWidth + 4
        val y0 = a.bgY
        val c = Math.floorDiv((mx - x0).toInt(), CELL + GAP)
        val r = Math.floorDiv((my - y0).toInt(), CELL + GAP)
        if (c !in 0..4 || r !in 0..4) return -1
        if ((mx - x0).toInt() % (CELL + GAP) >= CELL || (my - y0).toInt() % (CELL + GAP) >= CELL) return -1
        return r * 5 + c
    }

    private fun menu() = GardenExtras.inMenu("Plot", "Desk")

    fun init() {
        ScreenEvents.AFTER_INIT.register(ScreenEvents.AfterInit { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*>) return@AfterInit
            ScreenEvents.afterExtract(screen).register(ScreenEvents.AfterExtract { _, ctx, mx, my, _ ->
                if (!X.gardenPlotPanel || !Garden.inGarden()) return@AfterExtract
                if (menu()) learn()
                val a = screen as HandledScreenAccessor
                val x0 = a.bgX + a.bgWidth + 4
                val y0 = a.bgY
                val hover = cellAt(screen, mx.toDouble(), my.toDouble())
                val font = Minecraft.getInstance().font
                ctx.fill(x0 - 3, y0 - 3, x0 + 5 * (CELL + GAP) + 1, y0 + 5 * (CELL + GAP) + 1, 0xC0101018.toInt())
                for (i in 0 until 25) {
                    val cx = x0 + i % 5 * (CELL + GAP)
                    val cy = y0 + i / 5 * (CELL + GAP)
                    ctx.fill(cx, cy, cx + CELL, cy + CELL, if (i == hover) 0xFF3A6B3A.toInt() else 0xFF2A2A3A.toInt())
                    val label = if (grid[i] == "barn") "B" else grid[i]
                    ctx.text(font, label, cx + (CELL - font.width(label)) / 2, cy + (CELL - 8) / 2, X.gardenPlotIconColor, true)
                }
            })
            ScreenMouseEvents.allowMouseClick(screen).register(ScreenMouseEvents.AllowMouseClick { _, click ->
                if (!X.gardenPlotPanel || !Garden.inGarden() || fishmod.compat.GLFW.btn(click) != 0) return@AllowMouseClick true
                val i = cellAt(screen, click.x(), click.y())
                if (i < 0) return@AllowMouseClick true
                Minecraft.getInstance().player?.connection?.sendCommand("plottp " + grid[i])
                false
            })
        })
        DrawHooks.INVENTORY_SLOT_AFTER.register { ctx, stack, x, y ->
            if (!X.gardenPlotIcons || stack.isEmpty || !menu()) return@register
            val n = PLOT.find(GardenExtras.name(stack))?.groupValues?.get(1) ?: return@register
            ctx.text(Minecraft.getInstance().font, n, x + 1, y + 1, X.gardenPlotIconColor, true)
        }
        ItemTooltipCallback.EVENT.register(ItemTooltipCallback { stack, _, _, lines ->
            if (!X.gardenPlotPrices || stack.isEmpty || !menu() || PLOT.find(GardenExtras.name(stack)) == null) return@ItemTooltipCallback
            val prices = Garden.lore(stack).mapNotNull { PRICE.find(it) }
            if (prices.isEmpty()) return@ItemTooltipCallback
            lines += Component.literal("")
            lines += Component.literal("§6§lFishMod Plot Price")
            for (p in prices) lines += Component.literal("§7${p.groupValues[2]}: §f${GardenExtras.floorShort(GardenExtras.num(p.groupValues[1]))}")
        })
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            d.register(ClientCommands.literal("gp").then(ClientCommands.argument("plot", StringArgumentType.word()).executes { ctx ->
                if (!X.gardenPlotCommands) { fishmod.utils.FishMsg.send("§7Enable Plot Shortcuts in the Farming tab."); return@executes 1 }
                Minecraft.getInstance().player?.connection?.sendCommand("plottp " + StringArgumentType.getString(ctx, "plot"))
                1
            }))
        }
    }
}
