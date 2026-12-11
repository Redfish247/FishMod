package fishmod.features.extras

import com.mojang.brigadier.arguments.StringArgumentType
import fishmod.pv.neu.NeuRepoCache
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.network.chat.Component
import java.util.Locale

object DropCalc {
    private const val MF_MAX_CHANCE = 0.05
    private val SLAYER_BOSS = Regex(".+_\\d_BOSS")
    data class Drop(val mob: String, val chance: Double)

    @Volatile private var index: Map<String, List<Drop>> = emptyMap()
    @Volatile private var indexedSize = -1
    @Volatile private var names: Map<String, String> = emptyMap()

    fun init() {
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            d.register(ClientCommands.literal("dropcalc").then(
                ClientCommands.argument("args", StringArgumentType.greedyString())
                    .suggests { _, b ->
                        val rem = b.remaining
                        if (rem.trim().split(' ').size < 2 || rem.trim().substringAfterLast(' ').toDoubleOrNull() == null) {
                            matches(rem).take(60).forEach { b.suggest(name(it)) }
                        }
                        b.buildFuture()
                    }
                    .executes { ctx -> ctx.source.sendFeedback(message(run(StringArgumentType.getString(ctx, "args")))); 1 }))
        }
        hooks()
    }

    private var hooked = false

    private fun hooks() {
        if (hooked) return
        hooked = true
        ScreenEvents.AFTER_INIT.register(ScreenEvents.AfterInit { _, screen, _, _ ->
            if (screen !is ChatScreen) return@AfterInit
            ScreenEvents.afterExtract(screen).register(ScreenEvents.AfterExtract { _, ctx, mx, my, _ ->
                try { renderTip(ctx, mx, my) } catch (t: Throwable) { FishDiag.fail("DropCalc.1", "dropcalc tooltip failed", t) }
            })
            ScreenMouseEvents.allowMouseScroll(screen).register(ScreenMouseEvents.AllowMouseScroll { _, _, _, _, v ->
                val lines = results[hovered] ?: return@AllowMouseScroll true
                scroll = (scroll - Math.signum(v).toInt()).coerceIn(0, (lines.size - 1 - TIP_ROWS).coerceAtLeast(0))
                false
            })
        })
    }

    private const val TAG = "fmdropcalc:"
    private const val TIP_ROWS = 15
    private val results = LinkedHashMap<String, List<String>>()
    private var hovered: String? = null
    private var scroll = 0

    private fun message(lines: List<String>): Component {
        hooks()
        if (lines.size < 2) return Component.literal(lines.firstOrNull() ?: "")
        val key = TAG + results.size
        results[key] = lines
        if (results.size > 30) results.remove(results.keys.first())
        return Component.literal("${lines[0]} §d[hover, scroll]").withStyle { it.withInsertion(key) }
    }

    private fun renderTip(ctx: GuiGraphicsExtractor, mx: Int, my: Int) {
        val key = fishmod.cosmetic.ChatImagePreview.styleAt(ctx, Minecraft.getInstance(), mx, my)?.insertion?.takeIf { it.startsWith(TAG) }
        if (key != hovered) { hovered = key; scroll = 0 }
        val lines = results[key ?: return] ?: return
        val body = lines.drop(1)
        val shown = body.drop(scroll).take(TIP_ROWS)
        val tip = buildList {
            add(lines[0])
            if (scroll > 0) add("§8▲ $scroll more")
            addAll(shown)
            val below = body.size - scroll - shown.size
            if (below > 0) add("§8▼ $below more")
        }.map { Component.literal(it) }
        ctx.setTooltipForNextFrame(Minecraft.getInstance().font, tip, java.util.Optional.empty(), mx, my)
        ctx.extractDeferredElements(mx, my, 0f)
    }

    fun run(args: String): List<String> {
        val parts = args.trim().split(Regex("\\s+"))
        val mf = if (parts.size > 1) parts.last().toDoubleOrNull() else null
        val item = (if (mf != null) parts.dropLast(1) else parts).joinToString(" ")
        if (!NeuRepoCache.isFullyLoaded()) { NeuRepoCache.start(); return listOf("§cItem data still loading, try again in a moment.") }
        val key = matches(item).firstOrNull() ?: return listOf("§cNo magic find drop matches $item.")
        val list = drops().getValue(key)
        val m = mf ?: 0.0
        return listOf("§6Dropcalc §e${name(key)} §7(${fmt(m)} MF, ${list.size} mobs)") + list.sortedByDescending { it.chance }.map {
            val p = withMf(it.chance, m)
            "§b${it.mob}§7: ${pct(it.chance)} → §a${pct(p)} §7(~${fmt(kills(p))} kills)"
        }
    }

    fun baseChance(itemId: String, mob: String): Double? {
        if (!NeuRepoCache.isFullyLoaded()) return null
        val m = mob.replace('_', ' ')
        return drops()[itemId]?.filter { it.mob.contains(m, true) }?.maxOfOrNull { it.chance }
    }

    fun withMf(base: Double, mf: Double): Double = (base * (1 + mf / 100)).coerceAtMost(1.0)
    fun kills(p: Double): Double = if (p > 0) 1 / p else Double.POSITIVE_INFINITY
    fun parseChance(s: String?): Double? = s?.trim()?.removeSuffix("%")?.toDoubleOrNull()?.div(100)

    private fun name(id: String) = names[id] ?: id

    private fun label(id: String): String {
        val base = id.substringBefore(';')
        val dn = fishmod.utils.TextStrip.plain(NeuRepoCache.get(id)?.get("displayname")?.asString ?: "").replace(Regex("[^\\p{L}\\p{N}' -]"), "").trim()
        val plain = if (dn.isEmpty() || dn == "Enchanted Book") base.split('_').joinToString(" ") { it.lowercase(Locale.ROOT).replaceFirstChar(Char::titlecase) }
            else dn.replace(Regex(" (?:[IVX]+|NEW|New)(?= |$)"), "")
        val lvl = id.substringAfter(';', "").toIntOrNull()
        val clean = plain.replace(Regex("(?i)\\s+new$"), "")
        return if (lvl != null) "$clean ${ROMAN.getOrElse(lvl - 1) { "$lvl" }}" else clean
    }

    private val ROMAN = listOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")

    private fun matches(query: String): List<String> {
        val q = query.lowercase(Locale.ROOT).replace('_', ' ').trim()
        val keys = drops().keys
        keys.firstOrNull { name(it).equals(q, true) }?.let { return listOf(it) }
        return keys.filter { q in name(it).lowercase(Locale.ROOT) || q in it.lowercase(Locale.ROOT).replace('_', ' ') }
            .sortedWith(compareBy({ !name(it).lowercase(Locale.ROOT).startsWith(q) }, { name(it) }))
    }

    private fun pct(p: Double) = String.format(Locale.ROOT, "%.4g%%", p * 100)
    private fun fmt(d: Double) = if (d.isInfinite()) "∞" else String.format(Locale.ROOT, "%,.0f", d)

    private fun drops(): Map<String, List<Drop>> {
        val ids = NeuRepoCache.ids()
        if (ids.size == indexedSize && !fishmod.utils.debug.DevReload.enabled) return index
        val out = HashMap<String, MutableList<Drop>>()
        for (id in ids) {
            val o = NeuRepoCache.get(id) ?: continue
            val maxChance = if (SLAYER_BOSS.matches(id)) 1.0 else MF_MAX_CHANCE
            for (r in o.getAsJsonArray("recipes") ?: continue) {
                val ro = r.asJsonObject
                if (ro.get("type")?.asString != "drops") continue
                val mob = fishmod.utils.TextStrip.plain(ro.get("name")?.asString ?: o.get("displayname")?.asString ?: id).trim()
                for (dr in ro.getAsJsonArray("drops") ?: continue) {
                    val dObj = dr.asJsonObject
                    val dropId = dObj.get("id")?.asString?.substringBefore(':')?.uppercase(Locale.ROOT) ?: continue
                    val chance = parseChance(dObj.get("chance")?.asString) ?: continue
                    if (chance >= maxChance ||dObj.getAsJsonArray("extra")?.any { "Chest" in it.asString } == true) continue
                    out.getOrPut(dropId) { mutableListOf() }.add(Drop(mob, chance))
                }
            }
        }
        names = out.keys.associateWith { label(it) }
        index = out
        indexedSize = ids.size
        return out
    }
}
