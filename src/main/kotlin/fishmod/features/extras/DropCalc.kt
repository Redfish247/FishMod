package fishmod.features.extras

import com.mojang.brigadier.arguments.StringArgumentType
import fishmod.pv.neu.NeuRepoCache
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.minecraft.network.chat.Component
import java.util.Locale

object DropCalc {
    private const val MF_MAX_CHANCE = 0.05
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
                    .executes { ctx -> run(StringArgumentType.getString(ctx, "args")).forEach { ctx.source.sendFeedback(Component.literal(it)) }; 1 }))
        }
    }

    fun run(args: String): List<String> {
        val parts = args.trim().split(Regex("\\s+"))
        val mf = if (parts.size > 1) parts.last().toDoubleOrNull() else null
        val item = (if (mf != null) parts.dropLast(1) else parts).joinToString(" ")
        if (!NeuRepoCache.isFullyLoaded()) { NeuRepoCache.start(); return listOf("§cItem data still loading, try again in a moment.") }
        val key = matches(item).firstOrNull() ?: return listOf("§cNo magic find drop matches $item.")
        val list = drops().getValue(key)
        val m = mf ?: 0.0
        return listOf("§6Drop chances for §e${name(key)} §7(${fmt(m)} MF)") + list.sortedByDescending { it.chance }.map {
            val p = withMf(it.chance, m)
            "§b${it.mob}§7: ${pct(it.chance)} → §a${pct(p)} §7(~${fmt(kills(p))} kills)"
        }
    }

    fun withMf(base: Double, mf: Double): Double = (base * (1 + mf / 100)).coerceAtMost(1.0)
    fun kills(p: Double): Double = if (p > 0) 1 / p else Double.POSITIVE_INFINITY
    fun parseChance(s: String?): Double? = s?.trim()?.removeSuffix("%")?.toDoubleOrNull()?.div(100)

    private fun name(id: String) = names[id] ?: id

    private fun label(id: String, multiLevel: Boolean): String {
        val base = id.substringBefore(';')
        val dn = fishmod.utils.TextStrip.plain(NeuRepoCache.get(id)?.get("displayname")?.asString ?: "").replace(Regex("[^\\p{L}\\p{N}' -]"), "").trim()
        val plain = if (dn.isEmpty() || dn == "Enchanted Book") base.split('_').joinToString(" ") { it.lowercase(Locale.ROOT).replaceFirstChar(Char::titlecase) }
            else dn.replace(Regex(" [IVX]+$"), "")
        val lvl = id.substringAfter(';', "").toIntOrNull()
        return if (multiLevel && lvl != null) "$plain ${ROMAN.getOrElse(lvl - 1) { "$lvl" }}" else plain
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
            for (r in o.getAsJsonArray("recipes") ?: continue) {
                val ro = r.asJsonObject
                if (ro.get("type")?.asString != "drops") continue
                val mob = fishmod.utils.TextStrip.plain(ro.get("name")?.asString ?: o.get("displayname")?.asString ?: id).trim()
                for (dr in ro.getAsJsonArray("drops") ?: continue) {
                    val dObj = dr.asJsonObject
                    val dropId = dObj.get("id")?.asString?.substringBefore(':')?.uppercase(Locale.ROOT) ?: continue
                    val chance = parseChance(dObj.get("chance")?.asString) ?: continue
                    if (chance >= MF_MAX_CHANCE || dObj.getAsJsonArray("extra")?.any { "Chest" in it.asString } == true) continue
                    out.getOrPut(dropId) { mutableListOf() }.add(Drop(mob, chance))
                }
            }
        }
        val levels = out.keys.groupingBy { it.substringBefore(';') }.eachCount()
        names = out.keys.associateWith { label(it, (levels[it.substringBefore(';')] ?: 0) > 1) }
        index = out
        indexedSize = ids.size
        return out
    }
}
