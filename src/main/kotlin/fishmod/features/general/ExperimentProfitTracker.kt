package fishmod.features.general

import fishmod.features.FishHudEditor
import fishmod.features.HudExample
import fishmod.features.HudPreview
import fishmod.features.ProfitTrackerKit
import fishmod.utils.events.chatPlain
import fishmod.compat.Fmt
import fishmod.compat.curScreen
import fishmod.compat.hudHidden

import com.google.gson.Gson
import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.utils.FishConstants
import fishmod.utils.FishUtil
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import fishmod.utils.events.FishEvents
import fishmod.utils.networth.ItemsDb
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.network.chat.Component
import java.io.File

// Experimentation Table: drops + Enchanting XP from the reward lines Hypixel prints after a claim (SkyHanni patterns).
object ExperimentProfitTracker {

    const val HUD = "Experiment Profit"

    private enum class XCat(override val color: String, override val short: String) : ProfitTrackerKit.Cat { EXP("§d", "EXP") }

    private class Data(
        var experiments: Int = 0,
        var xp: Long = 0,
        val byType: MutableMap<String, Int> = LinkedHashMap(),
        val drops: MutableMap<String, Long> = LinkedHashMap(),
        var colors: MutableMap<String, String>? = LinkedHashMap(),
    )

    private val TABLE_SCREEN = Regex("(?:Superpairs|Chronomatron|Ultrasequencer) ?(?:\\(.+\\)|➜ Stakes|Rewards)|Experiment(?:ation Tabl| [Oo]v)er?")
    private val CLAIM = Regex("^You claimed the (\\S+) rewards!$")
    private val DROP = Regex("^\\+(?:\\[Lvl 1] )?(.+)$")
    private val XP = Regex("^([\\d,.]+)([kMB]?) Enchanting Exp$")
    private val COUNT = Regex("^(.+?) x([\\d,]+)$")
    private val NOT_ITEM = Regex("""(?i)\bclicks?\b""")
    private val ROMAN = Regex("^(.+) (I|II|III|IV|V|VI|VII|VIII|IX|X)$")
    private const val WINDOW_MS = 15_000L
    private val FILE = File("config/fishmod/experiment_profit.json")

    private var data = Data()
    private var lastTableMs = 0L
    private var dirty = false
    private var nearTable = false
    private var scanTick = 0

    private fun scanTable(mc: Minecraft): Boolean {
        val level = mc.level ?: return false
        val c = mc.player?.blockPosition() ?: return false
        for (p in BlockPos.betweenClosed(c.offset(-5, -5, -5), c.offset(5, 5, 5))) {
            if (p.distSqr(c) <= 25.0 && level.getBlockState(p).`is`(Blocks.ENCHANTING_TABLE)) return true
        }
        return false
    }

    @JvmStatic
    fun init() {
        load()
        FishHudEditor.register(
            HUD,
            { FishSettings.expProfitHudX }, { v -> FishSettings.expProfitHudX = v },
            { FishSettings.expProfitHudY }, { v -> FishSettings.expProfitHudY = v },
            160, 14 * 8,
            { FishSettings.expProfitHudScale }, { v -> FishSettings.expProfitHudScale = v },
            { FishSettings.experimentTableEnabled && FishSettings.expProfitEnabled },
        )
        registerExample()
        ProfitTrackerKit.registerEdit("experimenttracker", "experiment profit", XCat.EXP, XCat.entries.toTypedArray(), { data.drops.keys.map { "EXP|$it" } }) { _, n, v ->
            val left = (data.drops[n] ?: 0L) + v
            if (left <= 0L) data.drops.remove(n) else data.drops[n] = left
            changed()
        }
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            if (FishSettings.experimentTableEnabled && FishSettings.expProfitEnabled && ++scanTick % 10 == 0) nearTable = scanTable(mc)
            val s = mc.curScreen ?: return@register
            if (FishSettings.experimentTableEnabled && FishSettings.expProfitEnabled && TABLE_SCREEN.containsMatchIn(fishmod.utils.ScreenTitle.plain(s))) {
                lastTableMs = System.currentTimeMillis()
            }
        }
        FishEvents.chat.register { text ->
            if (FishSettings.experimentTableEnabled && FishSettings.expProfitEnabled) FishDiag.guard("ExperimentProfitTracker.1", "experiment chat parse failed") {
                onChat(text.chatPlain.trim(), text)
            }
            false
        }
    }

    private fun onChat(s: String, raw: Component) {
        if (System.currentTimeMillis() - lastTableMs > WINDOW_MS) return
        CLAIM.find(s)?.let { m ->
            data.experiments++
            data.byType.merge(m.groupValues[1], 1, Int::plus)
            changed(); return
        }
        val reward = DROP.find(s)?.groupValues?.get(1)?.trim() ?: return
        XP.find(reward)?.let { m ->
            data.xp += parseShort(m.groupValues[1], m.groupValues[2])
            changed(); return
        }
        if (NOT_ITEM.containsMatchIn(reward)) return
        val cm = COUNT.find(reward)
        val base = cm?.groupValues?.get(1)?.trim() ?: reward
        val n = cm?.groupValues?.get(2)?.replace(",", "")?.toLongOrNull() ?: 1L
        val color = rewardColor(raw)
        val tier = if (s.startsWith("+[Lvl ")) PET_TIER_CODES.indexOf(color) else -1
        val name = if (tier >= 0) "${PET_TIERS[tier].lowercase().replaceFirstChar(Char::uppercase)} $base" else base
        data.drops.merge(name, n, Long::plus)
        color?.let { (data.colors ?: LinkedHashMap<String, String>().also { m -> data.colors = m })[name] = it }
        changed()
    }

    private val PET_TIERS = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")
    private val PET_TIER_CODES = listOf("§f", "§a", "§9", "§5", "§6", "§d")
    private val LVL_TAG = Regex("\\[Lvl \\d+]")

    private fun rewardColor(raw: Component): String? {
        var seenPlus = false
        var out: String? = null
        raw.visit({ style, text ->
            if (!seenPlus) { if (text.contains('+')) { seenPlus = true; if (text.substringAfter('+').replace(LVL_TAG, "").isNotBlank()) out = code(style) } }
            else if (out == null && text.replace(LVL_TAG, "").isNotBlank()) out = code(style)
            java.util.Optional.empty<Unit>()
        }, net.minecraft.network.chat.Style.EMPTY)
        return out
    }

    private fun code(style: net.minecraft.network.chat.Style): String? {
        val c = style.color ?: return null
        val f = Fmt.codeOfRgb(c.value) ?: return null
        return "§" + f
    }

    private fun colorOf(name: String): String {
        data.colors?.get(name)?.let { return it }
        val tier = ItemsDb.get(ItemsDb.idFor(name))?.get("tier")?.asString
        return when (tier) {
            "UNCOMMON" -> "§a"; "RARE" -> "§9"; "EPIC" -> "§5"; "LEGENDARY" -> "§6"; "MYTHIC" -> "§d"
            "DIVINE" -> "§b"; "SPECIAL", "VERY_SPECIAL" -> "§c"; else -> if (ROMAN.matches(name)) "§9" else "§f"
        }
    }

    private fun parseShort(num: String, suffix: String): Long {
        val v = num.replace(",", "").toDoubleOrNull() ?: return 0
        return (v * when (suffix) { "k" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }).toLong()
    }

    private fun petPrice(name: String): Double {
        val first = name.substringBefore(' ').uppercase()
        val prefixed = ' ' in name && first in PET_TIERS
        val tier = if (prefixed) PET_TIERS.indexOf(first) else PET_TIER_CODES.indexOf(colorOf(name))
        if (tier < 0) return 0.0
        val type = (if (prefixed) name.substringAfter(' ') else name).uppercase().replace(' ', '_').replace("'", "")
        for (id in listOf("$type;$tier", "LVL_1_${PET_TIERS[tier]}_$type")) {
            val p = CroesusPrices.price(id)
            if (p > 0 && !p.isNaN()) return p
        }
        return 0.0
    }

    fun partyLine(): String? {
        if (!FishSettings.experimentTableEnabled || !FishSettings.expProfitEnabled) return null
        val p = data.drops.entries.sumOf { (name, n) -> if (NOT_ITEM.containsMatchIn(name)) 0.0 else priceOf(name) * n }
        return fishmod.features.ProfitTrackerKit.partyLine("Experiment", true, p, 0L) + " | ${data.experiments} experiments"
    }

    private fun priceOf(name: String): Double {
        ItemsDb.idFor(name)?.let { id -> CroesusPrices.price(id).let { if (it > 0 && !it.isNaN()) return it } }
        petPrice(name).let { if (it > 0) return it }
        val m = ROMAN.find(name) ?: return unpriced(name)
        val lvl = fishmod.utils.data.Roman.toInt(m.groupValues[2])
        val base = m.groupValues[1].uppercase().replace(' ', '_').replace("'", "")
        for (id in listOf("ENCHANTMENT_${base}_$lvl", "ENCHANTMENT_ULTIMATE_${base}_$lvl", "ENCHANTMENT_${base.removePrefix("ULTIMATE_")}_$lvl")) {
            val p = CroesusPrices.price(id)
            if (p > 0 && !p.isNaN()) return p
        }
        return unpriced(name)
    }

    private fun unpriced(name: String): Double {
        fishmod.utils.debug.FishDebug.LOGGER.debug("[Experiment] unpriced reward: '{}'", name)
        return 0.0
    }

    private var itemsCache: List<Triple<String, Long, Double>> = emptyList()
    private var itemsAt = 0L
    private var itemsDirty = true

    private fun changed() {
        dirty = true
        itemsDirty = true
        save()
    }

    @JvmStatic
    fun reset() {
        data = Data(); changed()
        FishUtil.addChatMessage(Component.literal("§b[FM] §fExperiment profit tracker reset"))
    }

    @JvmStatic
    fun render(ctx: GuiGraphicsExtractor, tick: DeltaTracker) {
        if (!FishSettings.experimentTableEnabled || !FishSettings.expProfitEnabled) return
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.hudHidden) return
        if (FishSettings.expProfitOnlyIsland && fishmod.utils.SkyblockLocation.getCurrentLocation() != fishmod.utils.SkyblockLocation.PRIVATE_ISLAND) return
        if (data.experiments == 0 && data.drops.isEmpty() && data.xp == 0L) return
        if (!nearTable) return

        val now = System.currentTimeMillis()
        if (itemsDirty || now - itemsAt > 1000L) {
            itemsCache = data.drops.filterKeys { !NOT_ITEM.containsMatchIn(it) }.map { (name, n) -> Triple(name, n, priceOf(name) * n) }.sortedByDescending { it.third }
            itemsDirty = false; itemsAt = now
        }
        val rows = buildRows(itemsCache, data.byType, data.xp, ::colorOf)
        val sc = FishSettings.expProfitHudScale.toFloat()
        ctx.pose().pushMatrix()
        ctx.pose().translate(FishSettings.expProfitHudX.toFloat(), FishSettings.expProfitHudY.toFloat())
        ctx.pose().scale(sc, sc)
        drawRows(ctx, rows)
        ctx.pose().popMatrix()
    }

    private fun buildRows(items: List<Triple<String, Long, Double>>, byType: Map<String, Int>, xp: Long, colorOf: (String) -> String): List<Pair<String, String>> {
        val rows = ArrayList<Pair<String, String>>()
        rows.add("§e§lExperiment Profit" to "")
        var total = 0.0
        val cap = FishSettings.expProfitLines.coerceIn(1, 30)
        var hiddenN = 0; var hiddenV = 0.0
        for ((i, r) in items.withIndex()) {
            total += r.third
            if (i >= cap) { hiddenN++; hiddenV += r.third; continue }
            rows.add("§7| ${colorOf(r.first)}${r.first} §f${"%,d".format(r.second)}" to (if (r.third > 0) "§6${short(r.third)}" else "§8?"))
        }
        if (hiddenN > 0) rows.add("§7| §8$hiddenN more ${if (hiddenN == 1) "item" else "items"}" to "§6${short(hiddenV)}")

        val sp = byType["Superpairs"] ?: 0
        val addons = byType.filterKeys { it != "Superpairs" }.entries.joinToString(" ") { "§7${it.key.take(6)} §f${it.value}" }
        rows.add("§7Superpairs §f$sp" + (if (addons.isNotEmpty()) " §8| $addons" else "") to "")
        rows.add("§7Enchanting XP §b${short(xp.toDouble())}" + (if (sp > 0) " §7(§b${short(xp.toDouble() / sp)}§7/exp)" else "") to "")
        rows.add("§eProfit §6${short(total)}" + (if (sp > 0) " §7(§6${short(total / sp)}§7/exp)" else "") to "")
        return rows
    }

    private fun colX(rows: List<Pair<String, String>>): Int {
        val f = Minecraft.getInstance().font
        return rows.maxOfOrNull { if (it.second.isEmpty()) 0 else f.width(it.second) + 6 } ?: 0
    }

    private fun drawRows(ctx: GuiGraphicsExtractor, rows: List<Pair<String, String>>) {
        val f = Minecraft.getInstance().font
        val lh = FishConstants.TEXT_HEIGHT + 2
        val colX = colX(rows)
        for ((i, r) in rows.withIndex()) {
            if (r.second.isEmpty()) { ctx.text(f, r.first, 0, lh * i, 0xFFFFFFFF.toInt(), true); continue }
            ctx.text(f, r.second, colX - 6 - f.width(r.second), lh * i, 0xFFFFFFFF.toInt(), true)
            ctx.text(f, r.first, colX, lh * i, 0xFFFFFFFF.toInt(), true)
        }
    }

    private fun registerExample() {
        HudPreview.register(HUD) {
            val items = listOf(
                Triple("Titanic Experience Bottle", 3L, 2_400_000.0),
                Triple("Protection VII", 2L, 1_100_000.0),
                Triple("Enchanted Book", 8L, 640_000.0),
            )
            val colors = mapOf("Titanic Experience Bottle" to "§6", "Protection VII" to "§9", "Enchanted Book" to "§a")
            val rows = buildRows(items, mapOf("Superpairs" to 6, "Chronomatron" to 2), 540_000L) { colors[it] ?: "§f" }
            val f = Minecraft.getInstance().font
            val colX = colX(rows)
            val w = rows.maxOf { (if (it.second.isEmpty()) 0 else colX) + f.width(it.first) }
            HudExample(w, HudPreview.textHeight(rows.size, FishConstants.TEXT_HEIGHT + 2)) { ctx -> drawRows(ctx, rows) }
        }
    }

    private fun short(v: Double): String = fishmod.features.slayer.SlayerStatsTracker.short(v)

    private fun load() {
        if (!FILE.exists()) return
        try {
            FILE.reader().use { r -> Gson().fromJson(r, Data::class.java)?.let { data = it } }
        } catch (e: Exception) {
            FishDiag.fail("ExperimentProfitTracker.2", "experiment profit file unreadable", e)
            fishmod.utils.SafeFiles.quarantine(FILE, e)
        }
    }

    private fun save() {
        if (!dirty) return
        dirty = false
        val json = Gson().toJson(data)
        fishmod.utils.IoExecutor.execute {
            FishDiag.guard("ExperimentProfitTracker.3", "experiment profit file write failed") { fishmod.utils.SafeFiles.writeAtomic(FILE, json) }
        }
    }
}
