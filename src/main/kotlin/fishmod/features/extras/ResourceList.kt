package fishmod.features.extras

import fishmod.compat.curScreen
import fishmod.features.FishHudEditor
import fishmod.features.hud.RecipeViewer
import fishmod.utils.FishUtil
import fishmod.utils.config.FishConfig
import fishmod.utils.data.ItemTools
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import fishmod.compat.GLFW
import fishmod.features.extras.ExtrasSettings as S

object ResourceList {
    private const val SEP = "\n"
    private const val TITLE = "§lResources"
    private const val CLEAR = "§c[Clear]"
    private const val MINUS = "§c[-]"
    private const val PLUS = "§a[+]"

    private class Row(val id: String, val text: String, val target: Boolean, val name: String = "", val qty: String = "")

    private var editing: String? = null
    private var buf = ""

    fun init() {
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            d.register(ClientCommands.literal("fmresources")
                .executes { list(); 1 }
                .then(ClientCommands.literal("clear").executes { clear(); list(); 1 }))
        }
        FishHudEditor.register("Resources List", { S.resourceHudX }, { S.resourceHudX = it }, { S.resourceHudY }, { S.resourceHudY = it }, 140, 50,
            { S.resourceHudScale }, { S.resourceHudScale = it })
        fishmod.features.HudPreview.register("Resources List") {
            val l = lines().ifEmpty { listOf("§eExample Item $MINUS §f[4] $PLUS", " §f12§7/64 Example Material") }
            val f = Minecraft.getInstance().font
            fishmod.features.HudExample(maxOf(f.width(TITLE) + 4 + f.width(CLEAR), l.maxOf { f.width(it) }), fishmod.features.HudPreview.textHeight(l.size + 1)) { ctx -> draw(ctx, l) }
        }
        var tick = 0
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register { mc ->
            if (S.resourceHud && ++tick % 10 == 0) try { scanSacks(mc) } catch (t: Throwable) { FishDiag.fail("ResourceList.5", "sack scan failed", t) }
            if (S.resourceHud && tick % 1200 == 100 && S.resourceItems.orEmpty().isNotBlank()) apiSacks(mc)
        }
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>) return@register
            net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.afterExtract(screen).register { _, ctx, _, _, _ ->
                try { render(ctx) } catch (t: Throwable) { FishDiag.fail("ResourceList.1", "resource hud render failed", t) }
            }
        }
    }

    fun items(): Map<String, Int> = S.resourceItems.orEmpty().split(SEP).mapNotNull { l ->
        val i = l.lastIndexOf('|')
        if (i <= 0) null else l.substring(i + 1).toIntOrNull()?.let { l.substring(0, i) to it }
    }.toMap()

    private fun expanded(): Set<String> = S.resourceExpanded.orEmpty().split(SEP).filter { it.isNotEmpty() }.toSet()

    fun add(id: String, qty: Int) {
        val m = items().toMutableMap()
        m.merge(id, qty, Int::plus)
        save(m)
        FishUtil.addChatMessage(Component.literal("§7Added §e${qty}x §f${RecipeViewer.clean(RecipeViewer.displayName(id))} §7to resources list."))
        if (!S.resourceHud) FishUtil.addChatMessage(Component.literal("§7Resources List HUD is off in the Extras tab."))
    }

    private fun set(id: String, qty: Int) {
        val m = items().toMutableMap()
        m[id] = qty
        save(m)
    }

    private fun clear() {
        S.resourceExpanded = ""
        save(emptyMap())
    }

    private fun save(m: Map<String, Int>) {
        S.resourceItems = m.filterValues { it > 0 }.entries.joinToString(SEP) { "${it.key}|${it.value}" }
        runCatching { FishConfig.manager.save() }.onFailure { FishDiag.fail("ResourceList.2", "saving resources failed", it) }
    }

    private fun list() {
        val l = lines()
        if (l.isEmpty()) { FishUtil.addChatMessage(Component.literal("§7Resources list empty. Add items from the recipe viewer.")); return }
        l.forEach { FishUtil.addChatMessage(Component.literal(it)) }
    }

    private fun inputs(id: String, n: Long): Map<String, Long> {
        val r = craft(id) ?: return emptyMap()
        val per = r.output.count.coerceAtLeast(1).toLong()
        val crafts = (n + per - 1) / per
        val out = LinkedHashMap<String, Long>()
        r.inputs.filterNotNull().forEach { out.merge(it.id, it.count.toLong() * crafts, Long::plus) }
        return out
    }

    fun craft(id: String) = RecipeViewer.recipesFor(id).firstOrNull { r ->
        (r.kind == "Crafting" || r.kind == "Forge") && r.inputs.filterNotNull().let { it.size != 1 || it[0].count >= r.output.count }
    }

    private val stored = Regex("Stored: ([\\d,]+)")

    private fun sacks(): Map<String, Long> = S.resourceSacks.split(SEP).mapNotNull { l ->
        val i = l.lastIndexOf('|')
        if (i <= 0) null else l.substring(i + 1).toLongOrNull()?.let { l.substring(0, i) to it }
    }.toMap()

    private fun apiSacks(mc: Minecraft) = fishmod.utils.HypixelApi.getLocalMember(mc) { member ->
        val inv = member?.getAsJsonObject("inventory")
        val sc = (inv?.get("sacks_counts") ?: member?.get("sacks_counts"))?.takeIf { it.isJsonObject }?.asJsonObject ?: return@getLocalMember
        val m = sc.entrySet().mapNotNull { (k, v) -> runCatching { v.asLong }.getOrNull()?.takeIf { it > 0 }?.let { k to it } }
        mc.execute {
            S.resourceSacks = m.joinToString(SEP) { "${it.first}|${it.second}" }
            runCatching { FishConfig.manager.save() }.onFailure { FishDiag.fail("ResourceList.6", "saving api sacks failed", it) }
        }
    }

    private fun scanSacks(mc: Minecraft) {
        val screen = mc.curScreen as? net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*> ?: return
        if (!fishmod.utils.ScreenTitle.plain(screen).contains("Sack")) return
        val m = sacks().toMutableMap()
        var changed = false
        for (slot in screen.menu.slots) {
            if (slot.container === mc.player?.inventory) continue
            val st = slot.item
            if (st.isEmpty) continue
            val lore = st.get(net.minecraft.core.component.DataComponents.LORE)?.lines() ?: continue
            val n = lore.firstNotNullOfOrNull { stored.find(it.string)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull() } ?: continue
            val id = ItemTools.getId(st) ?: fishmod.pv.neu.NeuRepoCache.idForDisplayName(st.hoverName.string) ?: continue
            if (m[id] != n) { m[id] = n; changed = true }
        }
        if (!changed) return
        S.resourceSacks = m.entries.joinToString(SEP) { "${it.key}|${it.value}" }
        runCatching { FishConfig.manager.save() }.onFailure { FishDiag.fail("ResourceList.4", "saving sack counts failed", it) }
    }

    private fun have(): Map<String, Long> {
        val out = HashMap<String, Long>(sacks())
        fun count(s: net.minecraft.world.item.ItemStack) {
            if (!s.isEmpty) ItemTools.getId(s)?.let { out.merge(it, s.count.toLong(), Long::plus) }
        }
        Minecraft.getInstance().player?.inventory?.let { inv -> for (i in 0 until inv.containerSize) count(inv.getItem(i)) }
        fishmod.features.inventory.StorageCache.view().values.forEach { it.stacks.forEach(::count) }
        return out
    }

    private fun lines(): List<String> = rows().map { it.text }

    private var cacheRows: List<Row> = emptyList()
    private var cacheAt = 0L
    private var cacheItems: String? = null
    private var cacheExp: String? = null
    private var cacheSacks: String? = null
    private var cacheEditing: String? = null
    private var cacheBuf = ""

    private fun rows(): List<Row> {
        val now = System.currentTimeMillis()
        if (now - cacheAt < 500 && now >= cacheAt && cacheItems == S.resourceItems && cacheExp == S.resourceExpanded &&
            cacheSacks == S.resourceSacks && cacheEditing == editing && cacheBuf == buf) return cacheRows
        cacheAt = now
        cacheItems = S.resourceItems
        cacheExp = S.resourceExpanded
        cacheSacks = S.resourceSacks
        cacheEditing = editing
        cacheBuf = buf
        cacheRows = buildRows()
        return cacheRows
    }

    private fun buildRows(): List<Row> {
        val targets = items()
        if (targets.isEmpty()) return emptyList()
        val have = have()
        val exp = expanded()
        val out = ArrayList<Row>()
        fun sub(id: String, n: Long, depth: Int) {
            inputs(id, n).forEach { (cid, cn) ->
                val h = have[cid] ?: 0
                val open = cid in exp && depth < 8 && craft(cid) != null
                out.add(Row(cid, "${"  ".repeat(depth)}${if (h >= cn) "§a" else "§f"}${"%,d".format(minOf(h, cn))}§7/${"%,d".format(cn)} ${RecipeViewer.displayName(cid)}", false))
                if (open) sub(cid, cn, depth + 1)
            }
        }
        targets.forEach { (id, q) ->
            val name = "${RecipeViewer.displayName(id)} "
            val qty = "§f[${if (editing == id) "$buf§7_§f" else q}] "
            out.add(Row(id, "$name$MINUS $qty$PLUS", true, name, qty))
            sub(id, q.toLong(), 1)
        }
        return out
    }

    private fun commit() {
        val id = editing ?: return
        editing = null
        buf.toIntOrNull()?.let { set(id, it) }
    }

    @JvmStatic
    fun keyPressed(input: KeyEvent): Boolean {
        if (editing == null) return false
        when (val k = input.key()) {
            in GLFW.GLFW_KEY_0..GLFW.GLFW_KEY_9 -> if (buf.length < 9) buf += ('0' + (k - GLFW.GLFW_KEY_0))
            in GLFW.GLFW_KEY_KP_0..GLFW.GLFW_KEY_KP_9 -> if (buf.length < 9) buf += ('0' + (k - GLFW.GLFW_KEY_KP_0))
            GLFW.GLFW_KEY_BACKSPACE -> buf = buf.dropLast(1)
            GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> commit()
            GLFW.GLFW_KEY_ESCAPE -> editing = null
        }
        return true
    }

    @JvmStatic
    fun onClick(click: MouseButtonEvent): Boolean {
        if (!S.resourceHud || FishHudEditor.isOpen() || !shown()) return false
        val wasEditing = editing != null
        commit()
        val right = fishmod.compat.GLFW.btn(click) == GLFW.GLFW_MOUSE_BUTTON_RIGHT
        val (zone, r) = zoneAt(click.x(), click.y()) ?: return wasEditing
        val step = if (Minecraft.getInstance().hasShiftDown()) 10 else 1
        val cur = r?.let { items()[it.id] } ?: 0
        when (zone) {
            Zone.CLEAR -> clear()
            Zone.PLUS -> set(r!!.id, cur + step)
            Zone.MINUS -> set(r!!.id, cur - step)
            Zone.QTY -> { editing = r!!.id; buf = "" }
            Zone.TARGET -> if (!right && r!!.id != RecipeViewer.COIN) fishmod.features.hud.SkyItemList.openMarket(r.id)
            Zone.MAT -> if (right) {
                if (craft(r!!.id) != null) {
                    val e = expanded()
                    S.resourceExpanded = (if (r.id in e) e - r.id else e + r.id).joinToString(SEP)
                    runCatching { FishConfig.manager.save() }.onFailure { FishDiag.fail("ResourceList.3", "saving resources failed", it) }
                }
            } else if (r!!.id != RecipeViewer.COIN) fishmod.features.hud.SkyItemList.openMarket(r.id)
        }
        return true
    }

    private enum class Zone { CLEAR, MINUS, QTY, PLUS, TARGET, MAT }

    private fun zoneAt(x: Double, y: Double): Pair<Zone, Row?>? {
        val sc = S.resourceHudScale
        val lx = (x - S.resourceHudX) / sc
        val row = ((y - S.resourceHudY) / sc / 10).toInt() - 1
        val f = Minecraft.getInstance().font
        if (lx < 0 || y < S.resourceHudY || items().isEmpty()) return null
        if (row == -1) {
            val cx = f.width(TITLE) + 4
            return if (lx < cx || lx > cx + f.width(CLEAR)) null else Zone.CLEAR to null
        }
        val r = rows().getOrNull(row) ?: return null
        if (lx > f.width(r.text)) return null
        if (!r.target) return Zone.MAT to r
        val m0 = f.width(r.name).toDouble()
        val q0 = m0 + f.width("$MINUS ")
        val p0 = q0 + f.width(r.qty)
        return when {
            lx >= p0 -> Zone.PLUS
            lx >= q0 -> Zone.QTY
            lx >= m0 -> Zone.MINUS
            else -> Zone.TARGET
        } to r
    }

    private fun tip(zone: Zone, r: Row?): List<String> = when (zone) {
        Zone.CLEAR -> listOf("§eClick to clear the list")
        Zone.MINUS -> listOf("§eClick to remove 1", "§7Shift-click to remove 10")
        Zone.PLUS -> listOf("§eClick to add 1", "§7Shift-click to add 10")
        Zone.QTY -> listOf("§eClick to type an amount", "§7Enter to set, Esc to cancel")
        Zone.TARGET -> listOf("§eClick to open bazaar / auction house")
        Zone.MAT -> listOfNotNull("§eClick to open bazaar / auction house",
            if (craft(r!!.id) == null) null else if (r.id in expanded()) "§eRight-click to hide its resources" else "§eRight-click to show its resources below it",
            if (craft(r.id) != null) null else "§8Can't be crafted, no resources to add")
    }

    private fun draw(ctx: GuiGraphicsExtractor, l: List<String>) {
        val f = Minecraft.getInstance().font
        ctx.text(f, Component.literal(TITLE), 0, 0, S.resourceHudTitleColor, true)
        ctx.text(f, Component.literal(CLEAR), f.width(TITLE) + 4, 0, -1, true)
        l.forEachIndexed { i, s -> ctx.text(f, Component.literal(s), 0, (i + 1) * 10, S.resourceHudColor, true) }
    }

    private fun shown(): Boolean {
        val s = Minecraft.getInstance().curScreen ?: return false
        if (s is net.minecraft.client.gui.screens.inventory.InventoryScreen) return true
        if (s !is net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>) return false
        val t = fishmod.utils.ScreenTitle.plain(s)
        return t.contains("Bazaar") || t.contains("Auction")
    }

    private fun render(ctx: GuiGraphicsExtractor) {
        if (!S.resourceHud || !shown()) {
            editing = null
            return
        }
        val l = lines()
        if (l.isEmpty()) return
        val sc = S.resourceHudScale.toFloat()
        ctx.pose().pushMatrix()
        try {
            ctx.pose().translate(S.resourceHudX.toFloat(), S.resourceHudY.toFloat())
            ctx.pose().scale(sc, sc)
            draw(ctx, l)
        } finally {
            ctx.pose().popMatrix()
        }
        val mc = Minecraft.getInstance()
        val mx = mc.mouseHandler.xpos() * mc.window.guiScaledWidth / mc.window.screenWidth
        val my = mc.mouseHandler.ypos() * mc.window.guiScaledHeight / mc.window.screenHeight
        val (zone, r) = zoneAt(mx, my) ?: return
        ctx.setTooltipForNextFrame(mc.font, tip(zone, r).map { Component.literal(it) }, java.util.Optional.empty(), mx.toInt(), my.toInt())
    }
}
