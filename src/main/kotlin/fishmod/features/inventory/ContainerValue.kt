package fishmod.features.inventory

import fishmod.features.hud.ItemValue

import fishmod.utils.TextStrip
import fishmod.utils.debug.FishDiag
import fishmod.features.visuals.ItemRarityHotbar
import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.features.inventory.StorageOverlay
import fishmod.mixin.accessors.HandledScreenAccessor
import fishmod.utils.SkyblockLocation
import fishmod.utils.FishUtil.abbr
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.ItemTools
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack

object ContainerValue {

    private const val MAX_LINES = 32
    private const val RECOMPUTE_MS = 500L
    private const val NAME_MAX = 24
    private const val GOLD = 0xFFAA00
    private const val GREY = 0xAAAAAA
    private const val DIM = 0x808080
    private const val YELLOW = 0xFFFF55

    private val STORAGE_TITLE =
        Regex("^(Storage|Rift Storage|(?:Ender Chest|Rift Storage)(?: ✦)? \\([1-9]/[1-9]\\)|.+ Backpack(?: ✦)? \\(Slot #\\d+\\))$")
    private val PLAIN_CHEST = setOf("Chest", "Large Chest", "Ender Chest", "Personal Vault")
    private val MINION_TITLE = Regex("^.+ Minion [IVX]+$")

    private val MOTES = Regex("Motes Sell Price:?\\s*([0-9,]+)")
    private fun inRift() = SkyblockLocation.`in`(SkyblockLocation.THE_RIFT)

    private fun motesValue(stack: ItemStack): Double {
        val lore = stack.get(net.minecraft.core.component.DataComponents.LORE) ?: return 0.0
        for (l in lore.lines()) {
            val m = MOTES.find(TextStrip.plain(l.string)) ?: continue
            return m.groupValues[1].replace(",", "").toDoubleOrNull() ?: 0.0
        }
        return 0.0
    }
    private fun unitName() = if (inRift()) " Motes" else ""

    private class Row(val name: String, var count: Int, var value: Double, val color: Int, val stack: ItemStack)

    private var rows: List<Row> = emptyList()
    private var total = 0.0
    private var widthPx = 0
    private var lastCompute = 0L
    private var lastRefresh = 0L
    private var cachedLines: List<Component> = emptyList()
    private var cachedMoreLine: Component? = null
    private var cachedTotalLine: Component? = null

    private const val EDIT_W = 130
    private const val EDIT_H = 40

    private fun posX(w: Int): Int = if (FishSettings.containerValueX >= 0) FishSettings.containerValueX
        else ((Minecraft.getInstance().window.guiScaledWidth - 176) / 2 - w - 6).coerceAtLeast(2)
    private fun posY(): Int = if (FishSettings.containerValueY >= 0) FishSettings.containerValueY
        else ((Minecraft.getInstance().window.guiScaledHeight - 166) / 2).coerceAtLeast(2)

    private fun example(): fishmod.features.HudExample {
        val font = Minecraft.getInstance().font
        val lines = listOf(
            rowLine("64x Enchanted Diamond", 0x55FF55, 1_024_000.0),
            rowLine("Enchanted Diamond Block", 0x5555FF, 820_000.0),
        )
        val tot = totalLine(1_844_000.0)
        val w = (lines + tot).maxOf { font.width(it) }.coerceAtLeast(font.width("Container Value"))
        val h = (2 + lines.size) * (font.lineHeight + 1)
        return fishmod.features.HudExample(w, h) { ctx -> draw(ctx, 0, 0, lines, null, tot) }
    }

    @JvmStatic
    fun init() {
        fishmod.features.FishHudEditor.register(
            "Container Value",
            { posX(EDIT_W) }, { v -> FishSettings.containerValueX = v },
            { posY() }, { v -> FishSettings.containerValueY = v },
            EDIT_W, EDIT_H,
            { FishSettings.containerValueEnabled },
        )
        fishmod.features.HudPreview.register("Container Value") { example() }
        ClientTickEvents.END_CLIENT_TICK.register {
            if (!FishSettings.containerValueEnabled || !SkyblockLocation.inSkyblock()) return@register
            val now = System.currentTimeMillis()
            if (now - lastRefresh > 60_000L) {
                lastRefresh = now
                FishDiag.guard("ContainerValue.1", "price refresh for container value failed") { CroesusPrices.refreshIfStale() }
            }
        }
    }

    class SidebarRow(val name: String, val label: String, val value: String, val color: Int, val stack: ItemStack, val count: Int)

    @JvmStatic
    fun storageSidebarEnabled(): Boolean = FishSettings.containerValueEnabled && FishSettings.storageValueSide != "Off" && SkyblockLocation.inSkyblock()

    @JvmStatic
    fun storageRows(screen: AbstractContainerScreen<*>): List<SidebarRow> {
        try { recompute(screen) } catch (e: Exception) {
            FishDiag.fail("ContainerValue.4", "storage container value recompute failed", e); return emptyList()
        }
        val unit = unitName()
        if (rows !== storageRowsFor || unit != storageRowsUnit) {
            storageRowsFor = rows
            storageRowsUnit = unit
            storageRowsCache = rows.map { r ->
                SidebarRow(r.name, if (r.count > 1) "${r.count}x ${r.name}" else r.name, abbr(r.value) + unit,
                    if (r.color != 0) r.color or 0xFF000000.toInt() else 0xFFAAAAAA.toInt(), r.stack, r.count)
            }
        }
        return storageRowsCache
    }

    private var storageRowsFor: List<Row>? = null
    private var storageRowsUnit = ""
    private var storageRowsCache: List<SidebarRow> = emptyList()

    @JvmStatic
    fun plainName(stack: ItemStack): String = TextStrip.plain(stack.hoverName.string)

    @JvmStatic
    fun storageTotal(): String = abbr(total) + unitName()

    @JvmStatic
    fun render(ctx: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int) {
        if (!FishSettings.containerValueEnabled || !SkyblockLocation.inSkyblock() || !eligible(screen)) return
        if (StorageOverlay.isActive(screen)) return
        val font = Minecraft.getInstance().font

        try { recompute(screen) } catch (e: Exception) {
            FishDiag.fail("ContainerValue.2", "container value recompute failed on '${fishmod.utils.ScreenTitle.plain(screen)}' slots=${screen.menu.slots.size}", e)
            return
        }
        if (rows.isEmpty()) return

        val shown = rows.take(MAX_LINES)
        val storageMode = StorageOverlay.isActive(screen)
        val lineCount = 1 + shown.size + (if (rows.size > shown.size) 1 else 0) + 1
        val (x, y) = anchor(screen, storageMode, widthPx, lineCount * (font.lineHeight + 1))
        draw(ctx, x, y, cachedLines, cachedMoreLine, cachedTotalLine)
        val step = font.lineHeight + 1
        val i = Math.floorDiv(mouseY - y, step) - 1
        if (mouseX >= x && mouseX < x + widthPx && i >= 0 && i < shown.size) {
            val r = shown[i]
            ctx.setTooltipForNextFrame(font, breakdownLines(r.stack, if (r.count > 1) "${r.count}x ${r.name}" else r.name, r.count), java.util.Optional.empty(), mouseX, mouseY)
        }
        fishmod.utils.rendering.FishHudLayer.markDrawn("Container Value")
    }

    private var tipFor: ItemStack? = null
    private var tipAt = 0L
    private var tipLines: List<Component> = emptyList()

    @JvmStatic
    fun breakdownLines(stack: ItemStack, title: String, count: Int): List<Component> {
        val now = System.currentTimeMillis()
        if (stack === tipFor && now - tipAt < 1000L) return tipLines
        val out = ArrayList<Component>()
        out.add(Component.literal(title).withStyle { it.withColor(YELLOW) })
        val id = ItemTools.getId(stack)
        val tiers = id?.let { ItemValue.minionTierCosts(it) }
        val b = if (tiers == null) ItemValue.breakdown(stack) else null
        val shown = if (tiers == null) ItemValue.estimate(stack) else 0.0
        when {
            inRift() -> out.add(part("Motes sell price", motesValue(stack)))
            tiers != null && tiers.isEmpty() -> out.add(Component.literal("Loading recipes and prices...").withStyle { it.withColor(DIM) })
            tiers != null -> {
                out.add(Component.literal("Craft cost, tier 1-${tiers.size}").withStyle { it.withColor(GREY) })
                tiers.forEachIndexed { t, c -> out.add(part("  Tier ${t + 1}", c)) }
                out.add(part("Total", tiers.sum()))
            }
            b == null || b.parts.isEmpty() -> out.add(part("Price", shown))
            else -> {
                if (shown > b.total * 1.01) out.add(part("Price used", shown))
                for (p in b.parts) if (p.amount > 0) out.add(part("  " + listOf(p.label, p.detail).filter { it.isNotBlank() }.joinToString(" "), p.amount))
                out.add(part("Parts total", b.total))
            }
        }
        if (count > 1) out.add(Component.literal("Per item, row total is ${count}x").withStyle { it.withColor(DIM) })
        tipFor = stack
        tipAt = now
        tipLines = out
        return out
    }

    private fun part(label: String, v: Double): Component =
        Component.literal("$label: ").withStyle { it.withColor(GREY) }
            .append(Component.literal(abbr(v) + unitName()).withStyle { it.withColor(if (inRift()) 0xAA00AA else GOLD) })

    private fun draw(ctx: GuiGraphicsExtractor, x: Int, y: Int, lines: List<Component>, more: Component?, tot: Component?) {
        val font = Minecraft.getInstance().font
        var cy = y
        line(ctx, font, x, cy, Component.literal("Container Value").withStyle { it.withColor(YELLOW) }); cy += font.lineHeight + 1
        for (c in lines) {
            line(ctx, font, x, cy, c); cy += font.lineHeight + 1
        }
        more?.let {
            line(ctx, font, x, cy, it)
            cy += font.lineHeight + 1
        }
        tot?.let { line(ctx, font, x, cy, it) }
    }

    private fun valueColor() = if (inRift()) 0xAA00AA else GOLD

    private fun rowLine(label: String, rgb: Int, value: Double): Component =
        Component.literal(label).withStyle { it.withColor(rgb) }
            .append(Component.literal("  ").withStyle { it.withColor(GREY) })
            .append(Component.literal(abbr(value) + unitName()).withStyle { it.withColor(valueColor()) })

    private fun totalLine(sum: Double): Component =
        Component.literal("Total: ").withStyle { it.withColor(YELLOW) }
            .append(Component.literal(abbr(sum) + unitName()).withStyle { it.withColor(valueColor()) })

    private fun line(ctx: GuiGraphicsExtractor, font: net.minecraft.client.gui.Font, x: Int, y: Int, c: Component) =
        ctx.text(font, c, x, y, -1, true)

    private fun eligible(screen: AbstractContainerScreen<*>): Boolean {
        if (StorageOverlay.isActive(screen)) return true
        if (screen is InventoryScreen) return true
        val t = fishmod.utils.ScreenTitle.plain(screen).trim()
        return t in PLAIN_CHEST || STORAGE_TITLE.containsMatchIn(t) || MINION_TITLE.matches(t)
    }

    private fun anchor(screen: AbstractContainerScreen<*>, storageMode: Boolean, w: Int, h: Int): Pair<Int, Int> {
        val win = Minecraft.getInstance().window
        val sw = win.guiScaledWidth
        val sh = win.guiScaledHeight
        if (storageMode) {
            val y = StorageOverlay.panelTopScreenY().coerceIn(2, (sh - h).coerceAtLeast(2))
            return 3 to y
        }
        if (FishSettings.containerValueX >= 0)
            return posX(w).coerceIn(0, (sw - w).coerceAtLeast(0)) to posY().coerceIn(0, (sh - h).coerceAtLeast(0))
        val acc = screen as HandledScreenAccessor
        val y = acc.bgY.coerceIn(2, (sh - h).coerceAtLeast(2))
        val left = acc.bgX - w - 6
        if (left >= 2) return left to y
        val right = acc.bgX + acc.bgWidth + 6
        return (if (right + w <= sw) right else 2) to y
    }

    private fun recompute(screen: AbstractContainerScreen<*>) {
        val now = System.currentTimeMillis()
        if (now - lastCompute < RECOMPUTE_MS) return
        lastCompute = now

        val agg = LinkedHashMap<String, Row>()
        var sum = 0.0
        val skipPlayerInv = screen !is InventoryScreen
        for (slot in screen.menu.slots) {
            if (skipPlayerInv && slot.container is Inventory) continue
            val stack: ItemStack = slot.item
            if (stack.isEmpty) continue
            val id = ItemTools.getId(stack) ?: continue
            val unit = if (inRift()) motesValue(stack)
                else ItemValue.minionTierCosts(id)?.sum()?.takeIf { it > 0 } ?: ItemValue.estimate(stack)
            if (!FishDiag.check(!unit.isNaN() && !unit.isInfinite(), "ContainerValue.3") { "item value not finite for ${stack.hoverName.string}: $unit" }) continue
            if (unit <= 0.0) continue
            val v = unit * stack.count
            sum += v
            val name = TextStrip.plain(stack.hoverName.string)
            val ex = agg[name]
            if (ex == null) agg[name] = Row(name, stack.count, v, ItemRarityHotbar.getRarity(stack).color, stack)
            else { ex.count += stack.count; ex.value += v }
        }

        val list = agg.values.sortedByDescending { it.value }
        rows = list
        total = sum

        val font = Minecraft.getInstance().font
        var maxw = font.width("Container Value")
        val shown = list.take(MAX_LINES)
        val lines = ArrayList<Component>(shown.size)
        for (r in shown) {
            val label = if (r.count > 1) "${r.count}x ${trim(r.name)}" else trim(r.name)
            maxw = maxOf(maxw, font.width("$label  ${abbr(r.value)}${unitName()}"))
            val rgb = if (r.color != 0) r.color and 0xFFFFFF else GREY
            lines.add(rowLine(label, rgb, r.value))
        }
        cachedLines = lines
        cachedMoreLine = if (list.size > shown.size)
            Component.literal("… +${list.size - shown.size} more").withStyle { it.withColor(DIM) }
        else null
        cachedTotalLine = totalLine(sum)
        widthPx = maxOf(maxw, font.width("Total: ${abbr(total)}${unitName()}"))
    }

    private fun trim(s: String): String = if (s.length <= NAME_MAX) s else s.take(NAME_MAX - 1) + "…"

}
