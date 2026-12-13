package fishmod.features.inventory
import fishmod.compat.curScreen
import fishmod.compat.hud

import fishmod.features.ScreenTheme
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.UiRecorder
import fishmod.utils.rendering.UiRenderer
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import fishmod.compat.GLFW
import java.util.TreeMap

object StorageOverlay {

    private const val SLOT_SIZE = 17
    private const val PADDING = 10
    private const val HEADER_H = 16
    private const val PAGE_WIDTH = SLOT_SIZE * 9 + 4
    private const val CARD_W = PAGE_WIDTH + 1
    private const val GRID_TOP = 14
    private const val PAGE_GAP = 4
    private const val ACTIVE_PAGE_BORDER_THICKNESS = 2
    private const val SCROLL_BAR_WIDTH = 8
    private const val SCROLL_BAR_HEIGHT = 16
    private const val PLAYER_WIDTH = SLOT_SIZE * 9 + 6
    private const val PLAYER_HEIGHT = SLOT_SIZE * 4 + 18

    private const val PANEL_R = 8f
    private const val PANEL_BAND = 6f
    private const val CARD_R = 3f
    private const val PLAYER_R = 5f
    private const val TITLE_SIZE = 8f
    private const val TEXT_SIZE = 7.5f

    private fun shade(c: Int, f: Float): Int {
        fun ch(s: Int) = (12 + ((if (c and 0xFFFFFF == 0) 0x48 else (c shr s) and 0xFF) - 12) * f).toInt().coerceIn(0, 255) shl s
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }
    val THEMES: Map<String, IntArray> = mapOf("Default" to intArrayOf(0xFF18181B.toInt(), 0xFF3D3D3D.toInt(), 0xFF232323.toInt(), 0xFF313131.toInt(), 0xFF1E1E1E.toInt(), 0xFF383838.toInt())) + fishmod.features.FishModScreen.ColorPickerSetting.PRESET_NAMES.indices.associate { i ->
        val c = fishmod.features.FishModScreen.ColorPickerSetting.PRESET_ARGB[i]
        fishmod.features.FishModScreen.ColorPickerSetting.PRESET_NAMES[i] to floatArrayOf(0.07f, 0.24f, 0.11f, 0.19f, 0.09f, 0.22f).map { shade(c, it) }.toIntArray()
    }
    private fun themeCol(i: Int, custom: Int) = THEMES[FishSettings.storageTheme]?.get(i) ?: custom
    private fun alpha(c: Int) = ((((c ushr 24) * FishSettings.storageOpacity.let { if (it <= 0) 100 else it.coerceIn(10, 100) }) / 100) shl 24) or (c and 0xFFFFFF)
    private val MENU_BG get() = alpha(themeCol(0, FishSettings.storageColPanel))
    private val MENU_BORDER get() = themeCol(1, FishSettings.storageColPanelBorder)
    private val CARD_BG get() = alpha(themeCol(2, FishSettings.storageColCard))
    private val CARD_BORDER get() = themeCol(3, FishSettings.storageColCardBorder)
    private val SELECTED get() = FishSettings.storageColSelected
    private const val CARD_BORDER_HOVER = 0xFF4B4B4B.toInt()
    private const val SLOT_BG = 0xC8333333.toInt()
    private val SLOT_CELL_BG get() = alpha(themeCol(4, FishSettings.storageColSlot))
    private val SLOT_CELL_BORDER get() = themeCol(5, FishSettings.storageColSlotBorder)
    private const val FIELD_BG = 0xFF121215.toInt()
    private const val SCROLL_BG = 0xB41F1F1F.toInt()
    private const val SCROLL_KNOB = 0xFF797979.toInt()
    private const val HOVER_WHITE = 0x32FFFFFF
    private const val TEXT_DIM = 0xFFB4B4B4.toInt()
    private val SEARCH_MATCH get() = FishSettings.storageColSearch
    private val ACCENT get() = ScreenTheme.ACCENT

    private var scroll = 0f
    private var lastRenderedInnerHeight = 0
    private var pageWidthCount = 3
    private var knobGrabbed = false
    private var tooltipStack: ItemStack? = null
    private var pendingPaint = false

    private var dragType = 0
    private var dragStartSlot: Slot? = null
    private val dragSlots = LinkedHashSet<Int>()
    private var dragPreview: DragPreview? = null
    private var tweakButton = -1
    private var tweakShift = false
    private var tweakLast = -1
    private val dragArmed get() = dragStartSlot != null
    private val dragActive get() = dragSlots.size >= 2

    private val searchField = SearchFieldState()
    var search: String
        get() = searchField.text
        set(value) { searchField.text = value }
    private var searchSelecting = false
    private var searchShift = 0f
    private var closedAt = 0L
    private var focusedScreen: Any? = null
    private var searchFocused = false

    private val mc get() = Minecraft.getInstance()
    private val font get() = mc.font
    private val scale get() = FishSettings.storageOverlayScale.coerceIn(0.5, 2.0).toFloat()

    private var titleFor: net.minecraft.network.chat.Component? = null
    private var titleIsStorage = false
    private var titlePage: StoragePage? = null

    private fun classify(screen: AbstractContainerScreen<*>) {
        val title = screen.title
        if (title === titleFor) return
        titleFor = title
        val t = title.string.replace(fishmod.utils.FishConstants.STRIP_COLOR_REGEX, "")
        titlePage = StoragePage.fromTitle(t)
        titleIsStorage = StoragePage.isOverviewTitle(t) || titlePage != null
    }

    private fun on(screen: AbstractContainerScreen<*>): Boolean {
        if (!FishSettings.storageOverlayEnabled) return false
        classify(screen)
        return titleIsStorage
    }

    @JvmStatic
    fun isActive(screen: AbstractContainerScreen<*>): Boolean = on(screen)

    @JvmStatic
    fun panelTopScreenY(): Int = (my0 * scale).toInt()

    @JvmStatic
    fun paintUiOverlay() {
        if (!pendingPaint) return
        pendingPaint = false
        val w = mc.window
        try {
            UiRenderer.paint(w.guiScaledWidth, w.guiScaledHeight, scale)
        } catch (e: Exception) {
            FishDiag.fail("StorageOverlay.5", "storage UI paint failed", e)
        }
        UiRecorder.clear()
    }

    private fun activePage(screen: AbstractContainerScreen<*>): StoragePage? {
        classify(screen)
        return titlePage
    }

    private fun allData(): TreeMap<StoragePage, NBTInventory?> {
        val out = TreeMap<StoragePage, NBTInventory?>()
        val view = StorageCache.view()
        val rift = StoragePage.inRift()
        for (i in (StorageCache.knownPages() + view.keys).sorted()) if ((i >= StoragePage.RIFT_BASE) == rift) out[StoragePage(i)] = view[i]
        if (rift) for (i in StoragePage.RIFT_BASE until StoragePage.MAX_INDEX) if (!out.containsKey(StoragePage(i))) out[StoragePage(i)] = null
        return out
    }

    private val isSearching get() = search.isNotBlank()
    private val shouldFilterPages get() = FishSettings.storageHideNonMatching && isSearching

    private val searchText = java.util.WeakHashMap<ItemStack, String>()

    private fun matches(s: ItemStack): Boolean {
        if (s.isEmpty) return false
        val text = searchText.getOrPut(s) {
            val sb = StringBuilder(s.hoverName.string.lowercase())
            s.get(DataComponents.LORE)?.lines()?.forEach { sb.append('\n').append(it.string.lowercase()) }
            sb.toString()
        }
        if (searchLowerFor !== search) { searchLowerFor = search; searchLower = search.lowercase() }
        return text.contains(searchLower)
    }

    private var searchLowerFor: String? = null
    private var searchLower = ""

    private fun visibleData(activePage: StoragePage?, activeSlots: List<Slot>?, all: TreeMap<StoragePage, NBTInventory?> = allData()): TreeMap<StoragePage, NBTInventory?> {
        val data = all
        if (!shouldFilterPages) return data
        return TreeMap<StoragePage, NBTInventory?>().apply {
            for ((page, inv) in data) {
                val hit = if (page == activePage) true
                else inv?.stacks?.any(::matches) == true
                if (hit) this[page] = inv
            }
        }
    }

    private var vw = 0
    private var vh = 0
    private var mx0 = 0; private var my0 = 0
    private var overviewW = 0; private var overviewH = 0
    private var innerW = 0; private var innerH = 0
    private var playerX0 = 0; private var playerY0 = 0

    private fun recomputeGeometry() {
        vw = (mc.window.guiScaledWidth / scale).toInt()
        vh = (mc.window.guiScaledHeight / scale).toInt()
        pageWidthCount = FishSettings.storageViewerColumns.coerceIn(1, 10)
            .coerceAtMost(((vw - PADDING) / (PAGE_WIDTH + PADDING)).coerceAtLeast(1))
        innerW = PAGE_WIDTH * pageWidthCount + (pageWidthCount - 1) * PADDING
        overviewW = innerW + 3 * PADDING + SCROLL_BAR_WIDTH
        sidebarW = if (fishmod.features.inventory.ContainerValue.storageSidebarEnabled()) SIDEBAR_W else 0
        val sideSpan = if (sidebarW > 0 && FishSettings.storageValueX < 0) sidebarW + SIDEBAR_GAP else 0
        mx0 = (vw / 2 - (overviewW + sideSpan) / 2 + sideSpan).coerceAtLeast(sideSpan + 2)
        val avail = vh - PLAYER_HEIGHT - 12
        overviewH = minOf(avail, FishSettings.storageMaxHeight.coerceIn(80, 900)).coerceAtLeast(80)
        jumpRows = if (FishSettings.storageJumpBar) (allData().size + jumpPerRow() - 1) / jumpPerRow() else 0
        innerH = overviewH - PADDING * 2 - headerH
        my0 = (vh / 2 - (overviewH + PLAYER_HEIGHT) / 2).coerceAtLeast(6)
        playerX0 = mx0 + overviewW / 2 - PLAYER_WIDTH / 2
        playerY0 = my0 + overviewH + 2
    }

    private const val SIDEBAR_W = 190
    private const val SIDEBAR_GAP = 6
    private const val ROW_H = 10
    private const val ROW_SIZE = 8f
    private val glyphOk = HashMap<Int, Boolean>()

    private val MULTI_SPACE = Regex(" {2,}")

    private val displayableCache = HashMap<String, String>()
    private fun displayable(s: String): String = displayableCache.getOrPut(s) {
        if (displayableCache.size > 512) displayableCache.clear()
        val sb = StringBuilder()
        s.codePoints().forEach { cp -> if (glyphOk.getOrPut(cp) { fishmod.utils.rendering.UiFont.canDisplay(cp) }) sb.appendCodePoint(cp) }
        sb.toString().replace(MULTI_SPACE, " ").trim()
    }
    private var sidebarW = 0
    private var sidebarScroll = 0
    private var sidebarRowsMax = 0
    private var sidebarTotal = ""

    private object Sb {
        var f = 1f; var ox = 0f; var oy = 0f
        fun ring(x: Int, y: Int, w: Int, h: Int, sw: Float, c: Int) =
            UiRecorder.roundedRectRing(x * f + ox, y * f + oy, w * f, h * f, PANEL_R * f, sw * f, 0, c)
        fun text(s: String, x: Float, y: Float, size: Float, c: Int) = UiRecorder.text(s, x * f + ox, y * f + oy, size * f, c)
        fun textBold(s: String, x: Float, y: Float, size: Float, c: Int) = UiRecorder.textBold(s, x * f + ox, y * f + oy, size * f, c)
        fun fillRect(x: Float, y: Float, w: Float, h: Float, c: Int) = UiRecorder.fillRect(x * f + ox, y * f + oy, w * f, h * f, c)
        fun pushScissor(x: Float, y: Float, w: Float, h: Float) = UiRecorder.pushScissor(x * f + ox, y * f + oy, w * f, h * f)
    }

    private fun valueX(): Int = if (FishSettings.storageValueX >= 0) FishSettings.storageValueX
        else ((mx0 - SIDEBAR_GAP - SIDEBAR_W) * scale).toInt().coerceAtLeast(0)
    private fun valueY(): Int = if (FishSettings.storageValueY >= 0) FishSettings.storageValueY else (my0 * scale).toInt()

    @JvmStatic
    fun registerValueHud() {
        val on = java.util.function.BooleanSupplier { FishSettings.containerValueEnabled && FishSettings.storageOverlayEnabled }
        fishmod.features.FishHudEditor.registerGated(
            "Storage Value",
            { valueX() }, { v -> FishSettings.storageValueX = v },
            { valueY() }, { v -> FishSettings.storageValueY = v },
            SIDEBAR_W, 200, on, on,
        )
        fishmod.features.HudPreview.register("Storage Value") {
            recomputeGeometry()
            val s = scale
            val h = overviewH
            val abbr = fishmod.utils.FishUtil::abbr
            val rows = listOf(
                ContainerValue.SidebarRow("Enchanted Diamond", "64x Enchanted Diamond", abbr(1_024_000.0), 0xFF55FF55.toInt(), ItemStack.EMPTY),
                ContainerValue.SidebarRow("Enchanted Diamond Block", "Enchanted Diamond Block", abbr(820_000.0), 0xFF5555FF.toInt(), ItemStack.EMPTY),
            )
            val total = abbr(1_844_000.0)
            fishmod.features.HudExample((SIDEBAR_W * s).toInt(), (h * s).toInt()) { ctx ->
                val m = ctx.pose()
                val sc = m.m00().coerceAtLeast(0.01f)
                val k = fishmod.utils.rendering.UiScale.userScale().coerceAtLeast(0.01f)
                Sb.f = sc * s / k; Sb.ox = m.m20() / k; Sb.oy = m.m21() / k
                m.pushMatrix(); m.scale(s, s)
                try { drawSidebarAt(ctx, 0, 0, h, rows, total, -1, -1) } finally { m.popMatrix(); Sb.f = 1f; Sb.ox = 0f; Sb.oy = 0f }
            }
        }
    }

    private fun drawValueSidebar(ctx: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, smx: Int, smy: Int) {
        if (sidebarW <= 0) return
        val rows = ContainerValue.storageRows(screen)
        sidebarTotal = ContainerValue.storageTotal()
        val custom = FishSettings.storageValueX >= 0
        val x = if (custom) (FishSettings.storageValueX / scale).toInt().coerceIn(0, (vw - SIDEBAR_W).coerceAtLeast(0)) else mx0 - SIDEBAR_GAP - SIDEBAR_W
        val y = if (custom) (FishSettings.storageValueY / scale).toInt().coerceIn(0, (vh - overviewH).coerceAtLeast(0)) else my0
        drawSidebarAt(ctx, x, y, overviewH, rows, sidebarTotal, smx, smy)
        sidebarRect = intArrayOf(x, y, SIDEBAR_W, overviewH)
        fishmod.utils.rendering.FishHudLayer.markDrawn("Storage Value")
    }

    private fun drawSidebarAt(ctx: GuiGraphicsExtractor, x: Int, y: Int, h: Int, rows: List<ContainerValue.SidebarRow>, total: String, smx: Int, smy: Int) {
        val w = SIDEBAR_W
        Sb.ring(x, y, w, h, PANEL_BAND, MENU_BG)
        rect(ctx, x + 3, y + 3, w - 6, h - 6, MENU_BG)
        Sb.ring(x, y, w, h, 1f, MENU_BORDER)
        Sb.textBold("Container Value", x + 8f, y + 9f, TITLE_SIZE, ScreenTheme.TEXT_COLOR)
        Sb.text("${rows.size} items", x + 8f, y + 20f, TEXT_SIZE - 1f, ScreenTheme.SUBTEXT_COLOR)

        val listY = y + 32
        val listH = h - 32 - 22
        sidebarRowsMax = (rows.size - listH / ROW_H).coerceAtLeast(0)
        sidebarScroll = sidebarScroll.coerceIn(0, sidebarRowsMax)
        hoveredValueName = null
        val inList = inRect(smx, smy, x + 4, listY, w - 8, listH)
        Sb.pushScissor(x + 4f, listY.toFloat(), w - 8f, listH.toFloat())
        if (rows.isEmpty()) Sb.text("Nothing valuable here", x + 8f, listY + 2f, TEXT_SIZE, ScreenTheme.SUBTEXT_COLOR)
        rows.drop(sidebarScroll).forEachIndexed { i, r ->
            val ry = listY + i * ROW_H
            if (ry > listY + listH) return@forEachIndexed
            if (inList && smy >= ry - 1 && smy < ry - 1 + ROW_H) {
                rect(ctx, x + 4, ry - 1, w - 8, ROW_H, ROW_HOVER)
                hoveredValueName = r.name
                tooltipStack = r.stack
            }
            val vw = UiRecorder.textWidth(r.value, ROW_SIZE)
            val maxName = w - 20f - vw
            var name = displayable(r.label)
            if (UiRecorder.textWidth(name, ROW_SIZE) > maxName) {
                while (name.isNotEmpty() && UiRecorder.textWidth("$name...", ROW_SIZE) > maxName) name = name.dropLast(1)
                name = "$name..."
            }
            Sb.text(name, x + 8f, ry.toFloat(), ROW_SIZE, r.color)
            Sb.text(r.value, x + w - 8f - vw, ry.toFloat(), ROW_SIZE, GOLD)
        }
        UiRecorder.popScissor()

        Sb.fillRect(x + 6f, (y + h - 20).toFloat(), w - 12f, 1f, MENU_BORDER)
        Sb.text("Total", x + 8f, y + h - 14f, TEXT_SIZE, ScreenTheme.SUBTEXT_COLOR)
        val tw = UiRecorder.textWidthBold(total, TITLE_SIZE)
        Sb.textBold(total, x + w - 8f - tw, y + h - 14.5f, TITLE_SIZE, GOLD)
    }

    private var sidebarRect = IntArray(4)
    private var hoveredValueName: String? = null
    private const val ROW_HOVER = 0x22FFFFFF
    private const val VALUE_MATCH = 0x9955FF55.toInt()
    private const val GOLD = 0xFFFFAA00.toInt()

    private val scrollPanelX get() = mx0 + PADDING
    private val scrollPanelY get() = my0 + PADDING + headerH
    private val scrollPanelW get() = innerW
    private val scrollPanelH get() = innerH
    private val scrollBarX get() = mx0 + PADDING + innerW + PADDING
    private val scrollBarY get() = my0 + PADDING + headerH
    private val scrollBarH get() = innerH
    private val maxScroll get() = (lastRenderedInnerHeight.toFloat() + 6 - innerH).coerceAtLeast(0f)

    private fun screenMenu(): AbstractContainerMenu? =
        (mc.curScreen as? AbstractContainerScreen<*>)?.menu

    private fun rowCountOf(menu: AbstractContainerMenu): Int =
        (menu as? ChestMenu)?.rowCount ?: ((menu.slots.size - 36) / 9)

    @JvmStatic
    fun render(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, screen: AbstractContainerScreen<*>) {
        try {
            renderInner(ctx, mouseX, mouseY, screen)
        } catch (e: Exception) {
            FishDiag.fail("StorageOverlay.8", "storage overlay render failed (${StorageCache.view().size} pages)", e)
        }
    }

    private fun renderInner(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, screen: AbstractContainerScreen<*>) {
        if (!on(screen)) return
        if (closedAt != 0L) { if (System.currentTimeMillis() - closedAt > 1500) search = ""; closedAt = 0L }
        if (focusedScreen !== screen) { focusedScreen = screen; if (FishSettings.storageAutoFocusSearch) searchFocused = true }
        UiRecorder.clear()
        pendingPaint = false
        carriedLayer = null
        tooltipLayer = null
        chatLayer = null
        recomputeGeometry()
        dragPreview = computeDragPreview()
        tooltipStack = null

        val s = scale
        ctx.pose().pushMatrix()
        ctx.pose().scale(s, s)
        val smx = (mouseX / s).toInt()
        val smy = (mouseY / s).toInt()
        lastMouseX = mouseX / s.toDouble()
        lastMouseY = mouseY / s.toDouble()

        runCatching { ctx.blurBeforeThisStratum() }.onFailure { if (it !is IllegalStateException) FishDiag.fail("StorageOverlay.1", "blurBeforeThisStratum failed", it) }
        runCatching { ctx.nextStratum() }.onFailure { FishDiag.fail("StorageOverlay.2", "nextStratum failed", it) }
        rect(ctx, 0, 0, vw + 2, vh + 2, 0x66_0B0B0B)

        val menu = screen.menu
        val chestEnd = rowCountOf(menu) * 9
        val chestSlots = if (chestEnd > 9) menu.slots.subList(9, chestEnd) else emptyList()
        val active = activePage(screen)
        val all = allData()
        val data = visibleData(active, chestSlots, all)
        updateLayoutHeight(data)
        jumpTarget?.let { target ->
            var top = -1
            layoutedForEach(data) { _, y, _, _, page, _ -> if (page == target) top = y - scrollPanelY + scroll.toInt() }
            val now = System.nanoTime()
            val dt = ((now - jumpFrame) / 1e9f).coerceIn(0f, 0.1f)
            jumpFrame = now
            if (top >= 0) {
                val goal = top.toFloat().coerceIn(0f, maxScroll)
                scroll += (goal - scroll) * (1f - kotlin.math.exp(-dt * 14f))
                if (kotlin.math.abs(goal - scroll) < 0.5f) scroll = goal
            }
            if ((active == target && kotlin.math.abs(scroll - top.coerceAtLeast(0).toFloat().coerceIn(0f, maxScroll)) < 0.5f) || top < 0 || System.currentTimeMillis() - jumpAt > 2000) jumpTarget = null
        }

        rect(ctx, mx0 + 3, my0 + 3, overviewW - 6, overviewH - 6, MENU_BG)
        UiRecorder.roundedRectRing(mx0.toFloat(), my0.toFloat(), overviewW.toFloat(), overviewH.toFloat(), PANEL_R, PANEL_BAND, 0, MENU_BG)
        UiRecorder.roundedRectRing(mx0.toFloat(), my0.toFloat(), overviewW.toFloat(), overviewH.toFloat(), PANEL_R, 1f, 0, MENU_BORDER)

        drawValueSidebar(ctx, screen, smx, smy)
        drawHeader(all.size)
        drawJumpBar(all.keys, active, smx, smy)
        drawPages(ctx, data, smx, smy, active, chestSlots)
        drawScrollBar()
        drawPlayerInventory(ctx, smx, smy)
        drawPagesDecorations(ctx, data, active, chestSlots)
        drawPlayerInventoryDecorations(ctx)
        drawCarriedItem(ctx, smx, smy)

        ctx.pose().popMatrix()
        chatLayer = mouseX to mouseY
        tooltipLayer = tooltipStack?.let { Triple(it, mouseX, mouseY) }
        pendingPaint = true
    }

    private fun drawHeader(pageCount: Int) {
        val tx = (mx0 + PADDING).toFloat()
        val ty = my0 + 9f
        UiRecorder.textBold("Storage", tx, ty, TITLE_SIZE, ScreenTheme.TEXT_COLOR)
        val lw = UiRecorder.textWidth("Storage", TITLE_SIZE) + 6f
        UiRecorder.text("$pageCount pages", tx + lw, ty + 0.5f, TEXT_SIZE, ScreenTheme.SUBTEXT_COLOR)
        if (sidebarW > 0) {
            val label = "Total value in opened"
            val gap = 5f
            val w = UiRecorder.textWidth(label, TEXT_SIZE) + gap + UiRecorder.textWidthBold(sidebarTotal, TITLE_SIZE)
            val cx = mx0 + overviewW / 2f - w / 2f
            UiRecorder.text(label, cx, ty + 0.5f, TEXT_SIZE, ScreenTheme.SUBTEXT_COLOR)
            UiRecorder.textBold(sidebarTotal, cx + UiRecorder.textWidth(label, TEXT_SIZE) + gap, ty, TITLE_SIZE, GOLD)
        }

        val fw = 130; val fh = 13
        val fx = mx0 + overviewW - fw - PADDING; val fy = my0 + 7
        UiRecorder.roundedRectRing(fx.toFloat(), fy.toFloat(), fw.toFloat(), fh.toFloat(), 4f, 1f, FIELD_BG, if (searchFocused) ACCENT else SLOT_CELL_BORDER)
        val textY = fy + (fh - SEARCH_SIZE) / 2f
        val tw = UiRecorder.textWidth(search, SEARCH_SIZE)
        val viewW = fw - SEARCH_PAD * 2 - 2
        val caretX = searchWidthTo(searchField.caret)
        if (caretX - searchShift > viewW) searchShift = caretX - viewW
        if (caretX < searchShift) searchShift = caretX
        searchShift = searchShift.coerceIn(0f, (tw - viewW).coerceAtLeast(0f))
        val originX = fx + SEARCH_PAD - searchShift
        UiRecorder.pushScissor(fx + 1f, fy + 1f, fw - 2f, fh - 2f)
        if (searchFocused && searchField.hasSelection) {
            val sx = searchWidthTo(searchField.selStart)
            val color = (ACCENT and 0xFFFFFF) or 0x66000000
            UiRecorder.fillRect(originX + sx, fy + 2f, searchWidthTo(searchField.selEnd) - sx, fh - 4f, color)
        }
        if (search.isEmpty()) UiRecorder.text("Search…", fx + SEARCH_PAD, textY, SEARCH_SIZE, ScreenTheme.SUBTEXT_COLOR)
        else UiRecorder.text(search, originX, textY, SEARCH_SIZE, ScreenTheme.TEXT_COLOR)
        if (searchFocused && (System.currentTimeMillis() / 500) % 2 == 0L) {
            UiRecorder.fillRect(originX + caretX, fy + 3f, 1f, fh - 6f, ScreenTheme.TEXT_COLOR)
        }
        UiRecorder.popScissor()
        searchFieldRect = intArrayOf(fx, fy, fw, fh)
    }

    private var searchFieldRect = IntArray(4)

    private const val JUMP_W = 17
    private const val JUMP_H = 11
    private const val JUMP_GAP = 2
    private var jumpRows = 0
    private var jumpTarget: StoragePage? = null
    private var jumpAt = 0L
    private var jumpFrame = 0L
    private val headerH get() = HEADER_H + jumpRows * (JUMP_H + JUMP_GAP)
    private val jumpRects = ArrayList<Pair<StoragePage, IntArray>>()

    private fun jumpPerRow() = ((innerW + JUMP_GAP) / (JUMP_W + JUMP_GAP)).coerceAtLeast(1)

    private var renaming: StoragePage? = null
    private val renameField = SearchFieldState()
    private var namesSrc: String? = null
    private var names = HashMap<Int, String>()

    private fun pageNames(): HashMap<Int, String> {
        val src = FishSettings.storagePageNames
        if (src != namesSrc) {
            namesSrc = src
            names = HashMap()
            for (line in src.split('\n')) {
                val eq = line.indexOf('=')
                if (eq > 0) names[line.substring(0, eq).toIntOrNull() ?: continue] = line.substring(eq + 1)
            }
        }
        return names
    }

    private fun displayName(page: StoragePage) = pageNames()[page.index] ?: page.name

    private fun startRename(page: StoragePage) {
        endRename(true)
        renaming = page
        renameField.text = displayName(page)
        renameField.selectAll()
        searchFocused = false
    }

    private fun endRename(save: Boolean) {
        val page = renaming ?: return
        renaming = null
        if (save) {
            val map = HashMap(pageNames())
            val name = renameField.text.trim().takeIf { it != page.name } ?: ""
            if (name.isEmpty()) map.remove(page.index) else map[page.index] = name
            FishSettings.storagePageNames = map.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value}" }
            FishDiag.guard("StorageOverlay.11", "saving page names failed") { fishmod.utils.config.FishConfig.manager.save() }
        }
    }

    private fun drawRenameField(fx: Int, fy: Int, fw: Int, fh: Int) {
        UiRecorder.roundedRectRing(fx.toFloat(), fy.toFloat(), fw.toFloat(), fh.toFloat(), 2f, 1f, FIELD_BG, ACCENT)
        val t = renameField.text
        val tx = fx + 3f
        val ty = fy + (fh - TITLE_SIZE) / 2f
        val w = { i: Int -> UiRecorder.textWidth(t.substring(0, i), TITLE_SIZE) }
        UiRecorder.pushScissor(fx + 1f, fy + 1f, fw - 2f, fh - 2f)
        if (renameField.hasSelection) UiRecorder.fillRect(tx + w(renameField.selStart), fy + 2f, w(renameField.selEnd) - w(renameField.selStart), fh - 4f, (ACCENT and 0xFFFFFF) or 0x66000000)
        UiRecorder.text(t, tx, ty, TITLE_SIZE, ScreenTheme.TEXT_COLOR)
        if ((System.currentTimeMillis() / 500) % 2 == 0L) UiRecorder.fillRect(tx + w(renameField.caret), fy + 2f, 1f, fh - 4f, ScreenTheme.TEXT_COLOR)
        UiRecorder.popScissor()
    }

    private fun jumpLabel(page: StoragePage) = when {
        page.isRift -> "R${page.index - StoragePage.RIFT_BASE + 1}"
        page.isEnderChest -> "E${page.index + 1}"
        else -> "${page.index - 8}"
    }

    private fun drawJumpBar(pages: Collection<StoragePage>, active: StoragePage?, smx: Int, smy: Int) {
        jumpRects.clear()
        if (jumpRows == 0) return
        val perRow = jumpPerRow()
        val y0 = my0 + PADDING + HEADER_H
        for ((i, page) in pages.withIndex()) {
            val x = scrollPanelX + (i % perRow) * (JUMP_W + JUMP_GAP)
            val y = y0 + (i / perRow) * (JUMP_H + JUMP_GAP)
            val hot = inRect(smx, smy, x, y, JUMP_W, JUMP_H)
            val edge = if (page == active) SELECTED else if (hot) CARD_BORDER_HOVER else CARD_BORDER
            UiRecorder.roundedRectRing(x.toFloat(), y.toFloat(), JUMP_W.toFloat(), JUMP_H.toFloat(), 2f, 1f, if (hot) SLOT_CELL_BORDER else CARD_BG, edge)
            val label = jumpLabel(page)
            val tw = UiRecorder.textWidth(label, SEARCH_SIZE)
            UiRecorder.text(label, x + (JUMP_W - tw) / 2f, y + (JUMP_H - SEARCH_SIZE) / 2f, SEARCH_SIZE, ScreenTheme.TEXT_COLOR)
            jumpRects.add(page to intArrayOf(x, y))
        }
    }
    private const val SEARCH_SIZE = 7f
    private const val SEARCH_PAD = 4f

    private fun searchWidthTo(index: Int) = UiRecorder.textWidth(search.substring(0, index), SEARCH_SIZE)

    private fun searchIndexAt(rx: Double): Int {
        val target = (rx - (searchFieldRect[0] + SEARCH_PAD - searchShift)).toFloat()
        var best = 0
        var bestDist = Float.MAX_VALUE
        var i = 0
        while (true) {
            val dist = kotlin.math.abs(searchWidthTo(i) - target)
            if (dist < bestDist) { bestDist = dist; best = i }
            if (i >= search.length) return best
            i = search.offsetByCodePoints(i, 1)
        }
    }

    private fun cardHeight(inv: NBTInventory?): Int = inv?.let { it.rows * SLOT_SIZE + GRID_TOP + 3 } ?: 18

    private inline fun layoutedForEach(
        data: TreeMap<StoragePage, NBTInventory?>,
        func: (x: Int, y: Int, pageWidth: Int, pageHeight: Int, page: StoragePage, inv: NBTInventory?) -> Unit,
    ) {
        var yOffset = -scroll.toInt()
        var xOffset = 0
        var maxHeight = 0
        for ((page, inv) in data.entries) {
            val h = cardHeight(inv)
            maxHeight = maxOf(maxHeight, h + PAGE_GAP)
            val rectX = mx0 + PADDING + (PAGE_WIDTH + PADDING) * xOffset
            val rectY = yOffset + scrollPanelY
            func(rectX, rectY, PAGE_WIDTH, h, page, inv)
            xOffset++
            if (xOffset >= pageWidthCount) { yOffset += maxHeight; xOffset = 0; maxHeight = 0 }
        }
        lastRenderedInnerHeight = maxHeight + yOffset + scroll.toInt()
    }

    private fun updateLayoutHeight(data: TreeMap<StoragePage, NBTInventory?>) {
        lastRenderedInnerHeight = data.entries.chunked(pageWidthCount)
            .sumOf { row -> row.maxOf { (_, inv) -> cardHeight(inv) + PAGE_GAP } }
        scroll = scroll.coerceIn(0f, maxScroll)
    }

    private fun drawPages(
        ctx: GuiGraphicsExtractor, data: TreeMap<StoragePage, NBTInventory?>,
        mouseX: Int, mouseY: Int, excluding: StoragePage?, slots: List<Slot>?,
    ) {
        val clipW = scrollPanelW + ACTIVE_PAGE_BORDER_THICKNESS
        scissor(ctx, scrollPanelX, scrollPanelY, clipW, scrollPanelH)
        UiRecorder.pushScissor(scrollPanelX.toFloat(), scrollPanelY.toFloat(), clipW.toFloat(), scrollPanelH.toFloat())
        val viewTop = scrollPanelY
        val viewBot = scrollPanelY + scrollPanelH
        layoutedForEach(data) { x, y, _, ph, page, inv ->
            if (y + ph < viewTop || y > viewBot) return@layoutedForEach
            drawPage(ctx, x, y, page, inv, if (excluding == page) slots else null, mouseX, mouseY)
        }
        UiRecorder.popScissor()
        ctx.disableScissor()
    }

    private fun drawPagesDecorations(
        ctx: GuiGraphicsExtractor, data: TreeMap<StoragePage, NBTInventory?>, excluding: StoragePage?, slots: List<Slot>?,
    ) {
        scissor(ctx, scrollPanelX, scrollPanelY, scrollPanelW + ACTIVE_PAGE_BORDER_THICKNESS, scrollPanelH)
        val viewTop = scrollPanelY
        val viewBot = scrollPanelY + scrollPanelH
        layoutedForEach(data) { x, y, _, ph, page, inv ->
            if (y + ph < viewTop || y > viewBot) return@layoutedForEach
            val rows = inv?.rows ?: (if (excluding == page) (slots?.size?.div(9)?.coerceIn(1, 5) ?: 3) else 0)
            if (rows == 0 && inv == null) return@layoutedForEach
            val slotsY = y + GRID_TOP
            val invStacks = inv?.stacks
            val count = invStacks?.size ?: (if (excluding == page) slots?.size ?: (rows * 9) else 0)
            for (i in 0 until count) {
                val sx = (i % 9) * SLOT_SIZE + x + 3
                val sy = (i / 9) * SLOT_SIZE + slotsY + 1
                if (sy + 16 < viewTop || sy > viewBot) continue
                val menuSlot = if (excluding == page && slots != null && i < slots.size) slots[i] else null
                val deco = menuSlot?.let { dragPreview?.stacks?.get(it.index) } ?: menuSlot?.item ?: invStacks?.getOrNull(i) ?: continue
                if (!deco.isEmpty) ctx.itemDecorations(font, deco, sx, sy)
            }
        }
        ctx.disableScissor()
    }

    private fun drawPage(
        ctx: GuiGraphicsExtractor, x: Int, y: Int, page: StoragePage, inv: NBTInventory?, slots: List<Slot>?,
        mouseX: Int, mouseY: Int,
    ) {
        val inView = inRect(mouseX, mouseY, scrollPanelX, scrollPanelY, scrollPanelW, scrollPanelH)
        if (inv == null && slots == null) {
            val hot = inView && inRect(mouseX, mouseY, x, y, CARD_W, 18)
            UiRecorder.roundedRectRing(x.toFloat(), y.toFloat(), CARD_W.toFloat(), 18f, CARD_R, 1f, SLOT_BG, if (hot) CARD_BORDER_HOVER else MENU_BORDER)
            val ty = y + (18 - TEXT_SIZE) / 2f
            UiRecorder.text(displayName(page), x + 5f, ty, TEXT_SIZE, ScreenTheme.TEXT_COLOR)
            val nw = UiRecorder.textWidth(displayName(page), TEXT_SIZE)
            UiRecorder.text("·  Click to load", x + 5f + nw + 4f, ty, TEXT_SIZE, TEXT_DIM)
            return
        }
        val rows = inv?.rows ?: (slots?.size?.div(9)?.coerceIn(1, 5) ?: 3)
        val isActive = slots != null
        val slotsY = y + GRID_TOP
        val cardH = rows * SLOT_SIZE + GRID_TOP + 3
        val hot = inView && inRect(mouseX, mouseY, x, y, CARD_W, cardH)

        rect(ctx, x + 1, y + 1, CARD_W - 2, cardH - 2, CARD_BG)
        UiRecorder.roundedRectRing(x.toFloat(), y.toFloat(), CARD_W.toFloat(), cardH.toFloat(), CARD_R, 2f, 0, CARD_BG)
        val edge = if (isActive) SELECTED else if (hot) CARD_BORDER_HOVER else CARD_BORDER
        UiRecorder.roundedRectRing(x.toFloat(), y.toFloat(), CARD_W.toFloat(), cardH.toFloat(), CARD_R, if (isActive) 1.5f else 1f, 0, edge)
        val titleY = y + 2 + (GRID_TOP - 2 - TITLE_SIZE) / 2f
        if (renaming == page) drawRenameField(x + 3, y + 2, CARD_W - 6, GRID_TOP - 2)
        else UiRecorder.text(displayName(page), x + 5f, titleY, TITLE_SIZE, ScreenTheme.TEXT_COLOR)

        drawSlotGrid(ctx, x + 2, slotsY, rows)

        val invStacks = inv?.stacks
        val count = invStacks?.size ?: (slots?.size ?: (rows * 9))
        var hovered: ItemStack? = null
        for (i in 0 until count) {
            val sx = (i % 9) * SLOT_SIZE + x + 3
            val sy = (i / 9) * SLOT_SIZE + slotsY + 1
            if (sy + 16 < scrollPanelY || sy > scrollPanelY + scrollPanelH) continue
            val menuSlot = if (slots != null && i < slots.size) slots[i] else null
            val display = menuSlot?.item ?: invStacks?.getOrNull(i) ?: continue
            val renderStack = menuSlot?.let { dragPreview?.stacks?.get(it.index) } ?: display
            val slotHot = inView && inRect(mouseX, mouseY, sx - 1, sy - 1, 18, 18)
            if (!renderStack.isEmpty) {
                if (isSearching && matches(renderStack)) rect(ctx, sx, sy, 16, 16, SEARCH_MATCH)
                if (isActive && hoveredValueName != null && fishmod.features.inventory.ContainerValue.plainName(renderStack) == hoveredValueName)
                    rect(ctx, sx - 1, sy - 1, 18, 18, VALUE_MATCH)
                ctx.item(renderStack, sx, sy)
                if (slotHot && hovered == null && !display.isEmpty) hovered = display
            }
            if (slotHot) rect(ctx, sx, sy, 16, 16, HOVER_WHITE)
        }
        if (hovered != null) {
            tooltipStack = hovered
        }
    }

    private fun drawSlotGrid(ctx: GuiGraphicsExtractor, x: Int, y: Int, rows: Int) {
        val w = 9 * SLOT_SIZE
        val h = rows * SLOT_SIZE
        ctx.fill(x, y, x + w, y + h, SLOT_CELL_BG)
        for (c in 0..9) ctx.fill(x + c * SLOT_SIZE, y, x + c * SLOT_SIZE + 1, y + h, SLOT_CELL_BORDER)
        for (r in 0..rows) ctx.fill(x, y + r * SLOT_SIZE, x + w, y + r * SLOT_SIZE + 1, SLOT_CELL_BORDER)
    }

    private fun drawScrollBar() {
        val tx = scrollBarX + 2f
        val tw = SCROLL_BAR_WIDTH - 4f
        UiRecorder.fillPillBar(tx, scrollBarY.toFloat(), tw, scrollBarH.toFloat(), SCROLL_BG)
        val ms = maxScroll
        val pct = if (ms > 0) scroll / ms else 0f
        val knobY = scrollBarY + (pct * (scrollBarH - SCROLL_BAR_HEIGHT)).toInt()
        UiRecorder.fillPillBar(tx, knobY.toFloat(), tw, SCROLL_BAR_HEIGHT.toFloat(), if (knobGrabbed) ScreenTheme.TEXT_COLOR else SCROLL_KNOB)
    }

    private fun playerSlotPos(index: Int): Pair<Int, Int> {
        val slotsWidth = 9 * SLOT_SIZE
        val baseX = playerX0 + (PLAYER_WIDTH - slotsWidth) / 2 - SLOT_SIZE / 2 + 1
        val baseY = playerY0 + 8
        return if (index < 9) Pair(baseX + index * SLOT_SIZE, baseY + 3 * SLOT_SIZE + 4)
        else Pair(baseX + (index % 9) * SLOT_SIZE, baseY + (index / 9 - 1) * SLOT_SIZE)
    }

    private fun playerSlotIndexAt(mouseX: Int, mouseY: Int): Int? {
        for (i in 0 until 36) {
            val (sx, sy) = playerSlotPos(i)
            if (inRect(mouseX, mouseY, sx, sy, 17, 17)) return i
        }
        return null
    }

    private fun drawPlayerInventory(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val items = mc.player?.inventory?.nonEquipmentItems ?: return
        val (invX, invY) = playerSlotPos(9)
        val (hotX, hotY) = playerSlotPos(0)
        val gx = invX - 1; val gy = invY - 1
        val gw = 9 * SLOT_SIZE + 1; val gh = hotY + SLOT_SIZE - gy
        rect(ctx, gx - 2, gy - 2, gw + 4, gh + 4, CARD_BG)
        UiRecorder.roundedRectRing(gx - 4f, gy - 4f, gw + 8f, gh + 8f, PLAYER_R, 4f, 0, CARD_BG)
        UiRecorder.roundedRectRing(gx - 4f, gy - 4f, gw + 8f, gh + 8f, PLAYER_R, 1f, 0, MENU_BORDER)
        drawSlotGrid(ctx, gx, gy, 3)
        drawSlotGrid(ctx, hotX - 1, hotY - 1, 1)
        var hovered: ItemStack? = null
        for (i in 0 until 36) {
            val item = items[i]
            val renderStack = dragPreview?.playerStacks?.get(i) ?: item
            val (sx, sy) = playerSlotPos(i)
            val hot = inRect(mouseX, mouseY, sx - 1, sy - 1, 18, 18)
            if (!renderStack.isEmpty) {
                if (isSearching && matches(renderStack)) rect(ctx, sx, sy, 16, 16, SEARCH_MATCH)
                ctx.item(renderStack, sx, sy)
                if (hovered == null && hot && !item.isEmpty) hovered = item
            }
            if (hot) rect(ctx, sx, sy, 16, 16, HOVER_WHITE)
        }
        if (hovered != null) {
            tooltipStack = hovered
        }
    }

    private fun drawPlayerInventoryDecorations(ctx: GuiGraphicsExtractor) {
        val items = mc.player?.inventory?.nonEquipmentItems ?: return
        for (i in 0 until 36) {
            val deco = dragPreview?.playerStacks?.get(i) ?: items[i]
            val (sx, sy) = playerSlotPos(i)
            if (!deco.isEmpty) ctx.itemDecorations(font, deco, sx, sy)
        }
    }

    private fun drawCarriedItem(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val carried = screenMenu()?.carried ?: return
        if (carried.isEmpty) return
        val shown = dragPreview?.let { carried.copyWithCount(it.carriedCount) } ?: carried
        if (shown.isEmpty) return
        carriedLayer = Triple(shown, mouseX - 8, mouseY - 8)
    }

    private var carriedLayer: Triple<ItemStack, Int, Int>? = null
    private var tooltipLayer: Triple<ItemStack, Int, Int>? = null
    private var chatLayer: Pair<Int, Int>? = null

    @JvmStatic
    fun extractCarriedLayer(state: net.minecraft.client.renderer.state.gui.GuiRenderState): Boolean {
        val tip = tooltipLayer
        tooltipLayer = null
        val carried = carriedLayer
        carriedLayer = null
        val chat = chatLayer
        chatLayer = null
        if (tip == null && carried == null && chat == null) return false
        val ctx = GuiGraphicsExtractor(mc, state, 0, 0)
        if (chat != null) {
            runCatching { mc.hud.chat.extractRenderState(ctx, mc.font, mc.hud.guiTicks, chat.first, chat.second, net.minecraft.client.gui.components.ChatComponent.DisplayMode.BACKGROUND, false) }.onFailure { FishDiag.fail("StorageOverlay.9", "chat redraw over storage overlay failed", it) }
            ctx.nextStratum()
        }
        if (tip != null) {
            ctx.setTooltipForNextFrame(font, tip.first, tip.second, tip.third)
            ctx.extractDeferredElements(tip.second, tip.third, 0f)
        }
        val (stack, x, y) = carried ?: return true
        ctx.pose().pushMatrix()
        ctx.pose().scale(scale, scale)
        ctx.item(stack, x, y)
        ctx.itemDecorations(font, stack, x, y)
        ctx.pose().popMatrix()
        return true
    }

    private fun activePageSlotAt(mouseX: Double, mouseY: Double, activePage: StoragePage, data: TreeMap<StoragePage, NBTInventory?>): Slot? {
        val menu = screenMenu() ?: return null
        val chestEnd = menu.slots.size - 36
        if (chestEnd <= 9) return null
        val chestSlots = menu.slots.subList(9, chestEnd)
        var hit = -1
        layoutedForEach(data) { x, y, _, _, page, inv ->
            if (page != activePage) return@layoutedForEach
            val v = inv ?: return@layoutedForEach
            val rows = v.rows
            val gx = x + 3
            val gy = y + 5 + font.lineHeight + 1
            if (!inRect(mouseX, mouseY, gx, gy, 9 * SLOT_SIZE, rows * SLOT_SIZE)) return@layoutedForEach
            val col = ((mouseX - gx) / SLOT_SIZE).toInt().coerceIn(0, 8)
            val row = ((mouseY - gy) / SLOT_SIZE).toInt().coerceIn(0, rows - 1)
            hit = row * 9 + col
        }
        return chestSlots.getOrNull(hit)
    }

    private fun playerSlotAt(mouseX: Int, mouseY: Int): Slot? {
        val idx = playerSlotIndexAt(mouseX, mouseY) ?: return null
        val menu = screenMenu() ?: return null
        return menu.slots.firstOrNull { it.container is Inventory && it.containerSlot == idx }
    }

    private fun resolveSlotUnder(mouseX: Double, mouseY: Double, activePage: StoragePage?): Slot? {
        if (activePage != null) activePageSlotAt(mouseX, mouseY, activePage, visibleData(activePage, null))?.let { return it }
        return playerSlotAt(mouseX.toInt(), mouseY.toInt())
    }

    private fun dispatchSlotClick(slot: Slot, button: Int, modifiers: Int, input: ContainerInput? = null): Boolean {
        val menu = screenMenu() ?: return false
        val player = mc.player ?: return false
        val gm = mc.gameMode ?: return false
        val shift = modifiers and GLFW.GLFW_MOD_SHIFT != 0
        val type = input ?: if (shift) ContainerInput.QUICK_MOVE else ContainerInput.PICKUP
        if (!FishDiag.check(slot.index in 0 until menu.slots.size, "StorageOverlay.7") { "slot ${slot.index} outside menu of ${menu.slots.size}" }) return false
        gm.handleContainerInput(menu.containerId, slot.index, button, type, player)
        return true
    }

    private class DragPreview(val stacks: Map<Int, ItemStack>, val playerStacks: Map<Int, ItemStack>, val carriedCount: Int)

    private fun canDragInto(slot: Slot, carried: ItemStack) =
        slot.mayPlace(carried) && AbstractContainerMenu.canItemQuickReplace(slot, carried, true)

    private fun computeDragPreview(): DragPreview? {
        if (!dragActive) return null
        val menu = screenMenu() ?: return null
        val carried = menu.carried
        if (carried.isEmpty) return null
        val eligible = dragSlots.mapNotNull { menu.slots.getOrNull(it) }.filter { canDragInto(it, carried) }.take(carried.count)
        if (eligible.size < 2) return null
        val base = AbstractContainerMenu.getQuickCraftPlaceCount(eligible.size, dragType, carried)
        var remaining = carried.count
        FishDiag.check(base >= 0, "StorageOverlay.9") { "negative quick-craft place count $base for ${eligible.size} slots" }
        val stacks = HashMap<Int, ItemStack>()
        val playerStacks = HashMap<Int, ItemStack>()
        for (slot in eligible) {
            val existing = slot.item
            val existingCount = if (existing.isEmpty) 0 else existing.count
            val max = minOf(carried.maxStackSize, slot.getMaxStackSize(carried))
            val amount = (existingCount + base).coerceAtMost(max)
            remaining -= amount - existingCount
            val ghost = carried.copyWithCount(amount)
            stacks[slot.index] = ghost
            if (slot.container is Inventory) playerStacks[slot.containerSlot] = ghost
        }
        return DragPreview(stacks, playerStacks, remaining.coerceAtLeast(0))
    }

    private fun endDrag() {
        val menu = screenMenu() ?: return
        val player = mc.player ?: return
        val gm = mc.gameMode ?: return
        val id = menu.containerId
        gm.handleContainerInput(id, -999, AbstractContainerMenu.getQuickcraftMask(0, dragType), ContainerInput.QUICK_CRAFT, player)
        for (index in dragSlots) gm.handleContainerInput(id, index, AbstractContainerMenu.getQuickcraftMask(1, dragType), ContainerInput.QUICK_CRAFT, player)
        gm.handleContainerInput(id, -999, AbstractContainerMenu.getQuickcraftMask(2, dragType), ContainerInput.QUICK_CRAFT, player)
    }

    @JvmStatic
    fun onOverlayClick(click: MouseButtonEvent, doubled: Boolean, screen: AbstractContainerScreen<*>): Boolean = try {
        onOverlayClickInner(click, doubled, screen)
    } catch (e: Exception) {
        FishDiag.fail("StorageOverlay.6", "storage overlay click failed at ${click.x()},${click.y()}", e)
        true
    }

    private fun onOverlayClickInner(click: MouseButtonEvent, doubled: Boolean, screen: AbstractContainerScreen<*>): Boolean {
        if (!on(screen)) return false
        val s = scale
        val rx = click.x() / s
        val ry = click.y() / s
        val button = fishmod.compat.GLFW.btn(click)
        val modifiers = click.modifiers()

        if (inRect(rx, ry, searchFieldRect[0], searchFieldRect[1], searchFieldRect[2], searchFieldRect[3])) {
            searchFocused = true
            if (button == 0) {
                val index = searchIndexAt(rx)
                if (doubled) searchField.selectWordAt(index)
                else {
                    searchField.moveTo(index, modifiers and GLFW.GLFW_MOD_SHIFT != 0)
                    searchSelecting = true
                }
            } else if (button == 1) search = ""
            return true
        }
        searchFocused = false
        endRename(true)

        val activePage = activePage(screen)
        val carried = screenMenu()?.carried
        if (carried != null && !carried.isEmpty && (button == 0 || button == 1)) {
            val slot = resolveSlotUnder(rx, ry, activePage)
            if (slot != null) {
                if (doubled && button == 0) return dispatchSlotClick(slot, 0, 0, ContainerInput.PICKUP_ALL)
                dragType = button
                dragStartSlot = slot
                dragSlots.clear()
                dragSlots.add(slot.index)
                return true
            }
        }

        if (inRect(rx, ry, scrollPanelX, scrollPanelY, scrollPanelW, scrollPanelH)) {
            val data = visibleData(activePage, null)
            if (activePage != null) activePageSlotAt(rx, ry, activePage, data)?.let { startTweak(it, button, modifiers); dispatchSlotClick(it, button, modifiers); return true }
            layoutedForEach(data) { x, y, pw, ph, page, _ ->
                val onTitle = inRect(rx, ry, x, y, pw, GRID_TOP) && data[page] != null
                if (button == 0 && onTitle) { if (doubled) startRename(page) }
                else if (inRect(rx, ry, x, y, pw, ph) && activePage != page && button == 0) page.open()
            }
            return true
        }

        jumpRects.firstOrNull { inRect(rx, ry, it.second[0], it.second[1], JUMP_W, JUMP_H) }?.let { (page, _) ->
            if (button == 0) { jumpTarget = page; jumpAt = System.currentTimeMillis(); jumpFrame = System.nanoTime(); if (activePage != page) page.open() }
            return true
        }

        if (inRect(rx, ry, scrollBarX, scrollBarY, SCROLL_BAR_WIDTH, scrollBarH)) {
            val pct = ((ry - scrollBarY) / scrollBarH.toDouble()).coerceIn(0.0, 1.0)
            scroll = (maxScroll * pct).toFloat()
            knobGrabbed = true
            return true
        }

        playerSlotAt(rx.toInt(), ry.toInt())?.let { startTweak(it, button, modifiers); dispatchSlotClick(it, button, modifiers) }
        return true
    }

    private fun startTweak(slot: Slot, button: Int, modifiers: Int) {
        tweakButton = -1
        if (!FishSettings.storageMouseTweaks || button != 0 || !slot.hasItem()) return
        tweakButton = button
        tweakShift = modifiers and GLFW.GLFW_MOD_SHIFT != 0
        tweakLast = slot.index
    }

    private fun tweakDrag(slot: Slot) {
        if (slot.index == tweakLast) return
        tweakLast = slot.index
        if (!slot.hasItem()) return
        val menu = screenMenu() ?: return
        if (tweakShift) {
            dispatchSlotClick(slot, 0, GLFW.GLFW_MOD_SHIFT)
            return
        }
        val carried = menu.carried
        if (carried.isEmpty || carried.count >= carried.maxStackSize) return
        if (!ItemStack.isSameItemSameComponents(carried, slot.item)) return
        dispatchSlotClick(slot, 0, 0, ContainerInput.PICKUP)
    }

    @JvmStatic
    fun mouseReleased(screen: AbstractContainerScreen<*>): Boolean {
        if (!on(screen)) return false
        searchSelecting = false
        tweakButton = -1
        if (dragArmed) {
            if (dragActive) endDrag()
            else dragStartSlot?.let {
                val shift = GLFW.glfwGetKey(mc.window.handle(), GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS ||
                    GLFW.glfwGetKey(mc.window.handle(), GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS
                dispatchSlotClick(it, dragType, if (shift) GLFW.GLFW_MOD_SHIFT else 0)
            }
            dragSlots.clear()
            dragStartSlot = null
            return true
        }
        knobGrabbed = false
        return true
    }

    @JvmStatic
    fun mouseDragged(mouseX: Double, mouseY: Double, screen: AbstractContainerScreen<*>): Boolean {
        if (!on(screen)) return false
        val s = scale
        val rx = mouseX / s
        val ry = mouseY / s
        if (searchSelecting) {
            searchField.moveTo(searchIndexAt(rx), true)
            return true
        }
        if (dragArmed) {
            resolveSlotUnder(rx, ry, activePage(screen))?.let { dragSlots.add(it.index) }
            return true
        }
        if (tweakButton >= 0) {
            resolveSlotUnder(rx, ry, activePage(screen))?.let { tweakDrag(it) }
            return true
        }
        if (knobGrabbed) {
            val pct = ((ry - scrollBarY) / scrollBarH.toDouble()).coerceIn(0.0, 1.0)
            scroll = (maxScroll * pct).toFloat()
        }
        return true
    }

    @JvmStatic
    fun mouseScrolled(verticalAmount: Double, screen: AbstractContainerScreen<*>): Boolean {
        if (!on(screen)) return false
        val r = sidebarRect
        if (sidebarW > 0 && inRect(lastMouseX, lastMouseY, r[0], r[1], r[2], r[3])) {
            sidebarScroll = (sidebarScroll - verticalAmount.toInt().coerceIn(-3, 3) * 2).coerceIn(0, sidebarRowsMax)
            return true
        }
        val speed = verticalAmount * FishSettings.storageScrollSpeed.coerceIn(1, 50) * -1
        scroll = (scroll + speed.toFloat()).coerceIn(0f, maxScroll)
        return true
    }

    private var lastMouseX = 0.0
    private var lastMouseY = 0.0

    @JvmStatic
    fun searchKeyPressed(input: KeyEvent, screen: AbstractContainerScreen<*>): Boolean {
        if (!on(screen)) return false
        if (renaming != null) {
            when (input.key()) {
                GLFW.GLFW_KEY_ESCAPE -> endRename(false)
                GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> endRename(true)
                else -> renameField.keyPressed(input.key(), input.modifiers())
            }
            return true
        }
        if (!searchFocused) return false
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) searchFocused = false
        else searchField.keyPressed(input.key(), input.modifiers())
        return true
    }

    @JvmStatic
    fun keyPressed(input: KeyEvent, screen: AbstractContainerScreen<*>): Boolean {
        if (!on(screen)) return false
        val options = mc.options
        val hotbar = options.keyHotbarSlots.indexOfFirst { it.matches(input) }
        val drop = options.keyDrop.matches(input)
        if (hotbar < 0 && !drop) return false
        val slot = resolveSlotUnder(lastMouseX, lastMouseY, activePage(screen)) ?: return true
        if (hotbar >= 0) dispatchSlotClick(slot, hotbar, 0, ContainerInput.SWAP)
        else dispatchSlotClick(slot, if (input.modifiers() and GLFW.GLFW_MOD_CONTROL != 0) 1 else 0, 0, ContainerInput.THROW)
        return true
    }

    @JvmStatic
    fun charTyped(input: CharacterEvent, screen: AbstractContainerScreen<*>): Boolean {
        if (!on(screen) || (!searchFocused && renaming == null)) return false
        val cp = input.codepoint()
        if (Character.isISOControl(cp)) return true
        (if (renaming != null) renameField else searchField).insert(String(Character.toChars(cp)))
        return true
    }

    @JvmStatic
    fun onClosed() {
        if (!FishSettings.storageRetainScroll) scroll = 0f
        closedAt = System.currentTimeMillis()
        focusedScreen = null
        endRename(false)
        if (!FishSettings.storageKeepSearch) search = ""
        searchFocused = false
        searchSelecting = false
        knobGrabbed = false
        tweakButton = -1
        dragStartSlot = null
        dragSlots.clear()
        dragPreview = null
        tooltipStack = null
        pendingPaint = false
    }

    private fun rect(ctx: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, color: Int) =
        ctx.fill(x, y, x + w, y + h, color)

    private fun scissor(ctx: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int) {
        runCatching { ctx.enableScissor(x, y, x + w, y + h) }.onFailure { FishDiag.fail("StorageOverlay.4", "enableScissor failed ($x,$y ${w}x$h)", it) }
    }

    private fun inRect(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int) = mx >= x && mx < x + w && my >= y && my < y + h
    private fun inRect(mx: Double, my: Double, x: Int, y: Int, w: Int, h: Int) = mx >= x && mx < x + w && my >= y && my < y + h
}
