package fishmod.features.party.finder

import fishmod.features.party.finder.RuleEngine.State
import fishmod.utils.config.values.FishSettings
import net.minecraft.network.chat.Component

object FinderPf {
    private class Hit(val at: Long, val listing: Listing?)

    private val cache = HashMap<String, Hit>()
    private val busy = HashSet<String>()
    private var backoffUntil = 0L

    fun on(): Boolean = FishSettings.finderEnabled && FishSettings.finderPfOverlay

    fun act(kuudra: Boolean): String = if (kuudra) "kuudra" else "dungeons"

    fun lookup(act: String, leaders: Collection<String>) {
        val now = System.currentTimeMillis()
        if (!on() || act in busy || now < backoffUntil) return
        val want = leaders.asSequence().map { it.lowercase() }.distinct()
            .filter { n -> cache["$act|$n"]?.let { now - it.at > 60_000L } ?: true }
            .take(40).toList()
        if (want.isEmpty()) return
        busy.add(act)
        Finder.pfRules(act, want) { got ->
            busy.remove(act)
            val t = System.currentTimeMillis()
            if (got == null) { backoffUntil = t + 30_000L; return@pfRules }
            if (cache.size > 500) cache.clear()
            for (n in want) cache["$act|$n"] = Hit(t, got[n])
        }
    }

    fun listing(act: String, leader: String): Listing? =
        if (on()) cache["$act|${leader.lowercase()}"]?.listing else null

    fun rowTag(l: Listing, kuudra: Boolean): String {
        val checks = if (l.rules.isEmpty()) emptyList() else Finder.myChecks(l)
        val mark = when {
            l.rules.isEmpty() -> ""
            checks == null -> " §7?"
            checks.all { it.ok } -> " §a✓"
            else -> " §c✗${checks.count { !it.ok }}"
        }
        val need = if (l.need.isEmpty()) "" else " §7LF §f" + l.need.joinToString(" ") { if (kuudra) it else it.take(1) }
        return "§9FM$mark$need  "
    }

    fun tooltip(lines: MutableList<Component>, act: String, leader: String) {
        val l = listing(act, leader) ?: run { lookup(act, listOf(leader)); return }
        lines.add(Component.literal("§9§lFishMod rules" + if (l.autoKick) " §8(auto-kick on)" else ""))
        if (l.need.isNotEmpty()) lines.add(Component.literal("§7Looking for: §f" + l.need.joinToString(", ")))
        val checks = Finder.myChecks(l)
        when {
            l.rules.isEmpty() -> lines.add(Component.literal("§7No requirements"))
            checks == null -> lines.add(Component.literal("§7Checking your profile..."))
            else -> for (c in checks) {
                val mark = when (c.state) { State.OK -> "§a✓"; State.FAIL -> "§c✗"; State.UNKNOWN -> "§e?" }
                lines.add(Component.literal("$mark §7${c.label}  §8${c.detail}"))
            }
        }
    }
}
