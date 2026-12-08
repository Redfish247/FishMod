package fishmod.utils.rendering

import fishmod.compat.curScreen
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.resources.Identifier

object FishHudLayer {
    @JvmField var inModHud = false
    @JvmField var inTab = false
    @JvmField @Volatile var wantRects = false

    private val TAB_EXEMPT = setOf("custom_crosshair","dungeon_waypoints_overlay", "cooldown_overlay_hotbar")

    private class Box { var id = ""; var x0 = Int.MAX_VALUE; var y0 = Int.MAX_VALUE; var x1 = Int.MIN_VALUE; var y1 = Int.MIN_VALUE
        var drawnMs = 0L
        var worldMs = 0L
        var runStartMs = 0L
        @Volatile var rects: List<IntArray> = emptyList()
        private var building: ArrayList<IntArray>? = null
        private var bigW = -1
        private var bigH = -1
        fun reset() { x0 = Int.MAX_VALUE; y0 = Int.MAX_VALUE; x1 = Int.MIN_VALUE; y1 = Int.MIN_VALUE; building = null }
        var collect = false
        fun add(r: ScreenRectangle) {
            x0 = minOf(x0, r.left()); y0 = minOf(y0, r.top()); x1 = maxOf(x1, r.right()); y1 = maxOf(y1, r.bottom())
            if (!collect) return
            val w = net.minecraft.client.Minecraft.getInstance().window
            if (r.width().toLong() * r.height() > w.guiScaledWidth.toLong() * w.guiScaledHeight * 35 / 100) {
                if (r.width() != bigW || r.height() != bigH) { bigW = r.width(); bigH = r.height(); bigSeen[id] = "${bigW}x${bigH}" }
                return
            }
            val b = building ?: ArrayList<IntArray>().also { building = it }
            if (b.size < 96) b.add(intArrayOf(r.left(), r.top(), r.right(), r.bottom()))
        }
        fun hitsRect(ox0: Int, oy0: Int, ox1: Int, oy1: Int) = rects.any { it[0] < ox1 && ox0 < it[2] && it[1] < oy1 && oy0 < it[3] }
        fun empty() = x1 <= x0 || y1 <= y0
        fun hits(o: Box) = !empty() && !o.empty() && x0 < o.x1 && o.x0 < x1 && y0 < o.y1 && o.y0 < y1
        fun copy(o: Box) { x0 = o.x0; y0 = o.y0; x1 = o.x1; y1 = o.y1; rects = o.building ?: emptyList() }
    }

    private val bigSeen = java.util.concurrent.ConcurrentHashMap<String, String>()
    @JvmStatic fun bigRects(): List<String> = bigSeen.map { "${it.key} ${it.value}" }

    private var cur: Box? = null
    private val tabBuild = Box()
    private val tabBox = Box()
    private var tabSeenMs = 0L

    private val current = HashMap<Identifier, HudElement>()
    private fun live(id: Identifier) = HudElement { ctx, tick -> current[id]?.extractRenderState(ctx, tick) }
    @JvmStatic fun addLast(id: Identifier, name: String?, el: HudElement) { if (current.put(id, el) == null) HudElementRegistry.attachElementBefore(VanillaHudElements.PLAYER_LIST, id, wrap(id, name, live(id))) }
    @JvmStatic fun addLast(id: Identifier, el: HudElement) = addLast(id, null, el)
    @JvmStatic fun addFirst(id: Identifier, el: HudElement) { if (current.put(id, el) == null) HudElementRegistry.addFirst(id, wrap(id, null, live(id))) }

    @JvmStatic fun onElement(r: ScreenRectangle?) {
        if (r == null) return
        if (inTab) tabBuild.add(r) else if (inModHud) cur?.add(r)
    }

    @JvmStatic fun tabStart() { inTab = true; tabBuild.reset() }
    @JvmStatic fun tabEnd() {
        inTab = false
        if (!tabBuild.empty()) { tabBox.copy(tabBuild); tabSeenMs = System.currentTimeMillis() }
    }

    private fun tabOpen() = System.currentTimeMillis() - tabSeenMs < 150

    private val panelBox = Box()
    private var panelSeenMs = 0L

    @JvmStatic fun setPanel(x0: Int, y0: Int, x1: Int, y1: Int) {
        panelBox.x0 = x0; panelBox.y0 = y0; panelBox.x1 = x1; panelBox.y1 = y1
        panelSeenMs = System.currentTimeMillis()
    }

    @JvmStatic fun panelSeenMs() = panelSeenMs

    private fun panelOpen() = System.currentTimeMillis() - panelSeenMs < 150

    // Every wrapped mod HUD element's last drawn box; used to tell which HUDs are actually on screen right now.
    private val liveBoxes = java.util.concurrent.CopyOnWriteArrayList<Box>()

    // For HUDs that draw outside the wrapped HUD layer (e.g. the custom scoreboard via a mixin): they mark themselves by editor name.
    private val namedDrawn = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @JvmStatic fun markDrawn(name: String) { namedDrawn[name] = System.currentTimeMillis() }
    @JvmStatic fun drawnNamed(name: String): Boolean = System.currentTimeMillis() - (namedDrawn[name] ?: 0L) < 500
    @JvmStatic fun drawnNamedWithin(name: String, ms: Long): Boolean = System.currentTimeMillis() - (namedDrawn[name] ?: 0L) < ms

    @JvmStatic fun drawnInside(x: Int, y: Int, w: Int, h: Int): Boolean {
        val now = System.currentTimeMillis()
        return liveBoxes.any { b ->
            b.worldMs != 0L && now - b.worldMs < 2000 && b.worldMs - b.runStartMs >= 1500 &&
                Math.abs(b.y0 - y) <= 6 && b.x0 >= x - 4 && b.x0 <= x + w &&
                b.rects.any { it[0] >= x - 4 && it[1] >= y - 4 && it[2] <= x + w + 4 && it[3] <= y + h + 4 }
        }
    }

    /** True if some mod HUD drew something overlapping this screen rect within the last half second. */
    @JvmStatic fun drawnRecently(x: Int, y: Int, w: Int, h: Int): Boolean {
        val now = System.currentTimeMillis()
        if (w <= 0 || h <= 0) return false
        return liveBoxes.any { it.drawnMs != 0L && now - it.drawnMs < 500 && it.hitsRect(x, y, x + w, y + h) }
    }

    @JvmStatic fun drawnStable(x: Int, y: Int, w: Int, h: Int): Boolean {
        val now = System.currentTimeMillis()
        if (w <= 0 || h <= 0) return false
        return liveBoxes.any { it.worldMs != 0L && now - it.worldMs < 2000 && it.worldMs - it.runStartMs >= 1500 && it.hitsRect(x, y, x + w, y + h) }
    }

    private val linked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @JvmStatic fun link(name: String) { linked.add(name) }
    @JvmStatic fun isLinked(name: String) = name in linked

    private fun wrap(id: Identifier, name: String?, el: HudElement): HudElement {
        if (name != null) linked.add(name)
        val exempt = id.path in TAB_EXEMPT
        val box = Box()
        liveBoxes.add(box)
        val frame = Box().also { it.id = id.toString() }
        return HudElement { ctx, tick ->
            if (!exempt && FishSettings.hideHudsUnderTab && box.hits(tabBox) && tabOpen()) return@HudElement
            if (!exempt && panelSeenMs != 0L && box.hits(panelBox) && panelOpen()) return@HudElement
            val prev = inModHud
            val prevBox = cur
            inModHud = true
            frame.reset()
            cur = frame
            frame.collect = wantRects || fishmod.features.FishHudEditor.isOpen()
            try { el.extractRenderState(ctx, tick) } finally {
                inModHud = prev
                cur = prevBox
                box.copy(frame)
                if (!box.empty()) {
                    val now = System.currentTimeMillis()
                    box.drawnMs = now
                    if (net.minecraft.client.Minecraft.getInstance().curScreen == null) {
                        if (now - box.worldMs > 400L) box.runStartMs = now
                        box.worldMs = now
                        if (name != null) namedDrawn[name] = now
                    }
                }
            }
        }
    }
}
