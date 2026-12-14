package fishmod.features.party.finder

class Rule(
    val t: String = "", val floor: String? = null, val floors: List<String>? = null, val rank: String? = null,
    val maxSec: Int? = null, val stat: String? = null, val min: Double? = null, val cls: String? = null,
    val item: String? = null, val rarity: String? = null, val stars: Int? = null,
)

class FinderFacts(
    val stats: Map<String, Double>,
    val pbSPlus: Map<String, Int>,
    val pbS: Map<String, Int>,
    val items: Set<String>?,
    val griffin: Int,
    val stars: Map<String, Int> = emptyMap(),
)

object RuleEngine {
    enum class State { OK, FAIL, UNKNOWN }
    class Check(val state: State, val label: String, val detail: String) {
        val ok get() = state == State.OK
    }

    fun fmt(sec: Int): String = "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"

    fun label(rule: Rule): String = when (rule.t) {
        "pb" -> "${rule.floor} ${rule.rank} ≤ ${fmt(rule.maxSec ?: 0)}"
        "pbr" -> "PBR ${rule.floors.orEmpty().joinToString(",")} ${rule.rank} ≤ ${fmt(rule.maxSec ?: 0)}"
        "stat" -> "${FinderRegistry.statShort(rule.stat ?: "")} ≥ ${num(rule.min ?: 0.0)}"
        "cls" -> "${rule.cls} ≥ ${num(rule.min ?: 0.0)}"
        "item" -> FinderRegistry.itemLabel(rule.item ?: "") + (rule.stars?.takeIf { it > 0 }?.let { " ★$it" } ?: "")
        "griffin" -> "Griffin ${rarityName(rule.rarity ?: "")}+"
        else -> rule.t
    }

    fun evaluateAll(rules: List<Rule>, facts: FinderFacts?, mode: String): List<Check> = rules.map { evaluate(it, facts, mode) }

    fun passes(checks: List<Check>): Boolean = checks.all { it.ok }

    fun failures(checks: List<Check>): List<String> = checks.filter { it.state == State.FAIL }.map { it.detail }

    fun evaluate(rule: Rule, facts: FinderFacts?, mode: String): Check {
        val label = label(rule)
        if (facts == null) return Check(State.UNKNOWN, label, "can't check $label")
        fun result(ok: Boolean, detail: String) = Check(if (ok) State.OK else State.FAIL, label, detail)
        return when (rule.t) {
            "pb" -> {
                val best = pb(facts, rule.floor ?: "", rule.rank ?: "S+")
                result(best != null && best <= (rule.maxSec ?: 0), "${rule.floor} ${rule.rank} ${best?.let(::fmt) ?: "none"}")
            }
            "pbr" -> {
                val floors = rule.floors.orEmpty()
                if (floors.isEmpty()) return Check(State.UNKNOWN, label, "can't check $label")
                val times = floors.map { pb(facts, it, rule.rank ?: "S+") }
                val worst = if (times.isEmpty() || times.any { it == null }) null else times.maxOf { it!! }
                val missing = floors.zip(times).firstOrNull { it.second == null }?.first
                result(worst != null && worst <= (rule.maxSec ?: 0), if (missing != null) "no ${rule.rank} on $missing" else "worst ${fmt(worst ?: 0)}")
            }
            "stat" -> {
                val key = if (rule.stat == "slayer.level") "slayer.level.$mode" else rule.stat ?: ""
                val v = facts.stats[key] ?: 0.0
                if (v.isNaN()) return Check(State.UNKNOWN, label, "can't check $label")
                result(v >= (rule.min ?: 0.0), "${FinderRegistry.statShort(rule.stat ?: "")} ${num(v)}/${num(rule.min ?: 0.0)}")
            }
            "cls" -> {
                val v = facts.stats["class.${rule.cls?.lowercase()}"] ?: 0.0
                result(v >= (rule.min ?: 0.0), "${rule.cls} ${num(v)}/${num(rule.min ?: 0.0)}")
            }
            "item" -> {
                val want = rule.item ?: ""
                val items = facts.items ?: return Check(State.UNKNOWN, label, "can't check ${FinderRegistry.itemLabel(want)} (API off)")
                val name = FinderRegistry.itemLabel(want)
                val need = rule.stars ?: 0
                val best = items.filter { it == want || it.endsWith("_$want") }.maxOfOrNull { facts.stars[it] ?: 0 }
                result(best != null && best >= need, when { best == null -> "no $name"; need > 0 -> "$name ★$best/$need"; else -> "owns $name" })
            }
            "griffin" -> {
                val want = FinderRegistry.data.rarities.indexOf(rule.rarity)
                val have = facts.griffin
                if (have < -1) return Check(State.UNKNOWN, label, "can't check $label")
                result(want >= 0 && have >= want, if (have < 0) "no Griffin" else "Griffin ${rarityName(FinderRegistry.data.rarities[have])}")
            }
            else -> Check(State.UNKNOWN, label, "can't check $label")
        }
    }

    fun pb(facts: FinderFacts, floor: String, rank: String): Int? {
        val sPlus = facts.pbSPlus[floor]
        if (rank == "S+") return sPlus
        val s = facts.pbS[floor]
        return listOfNotNull(sPlus, s).minOrNull()
    }

    private fun num(v: Double): String = if (v == Math.floor(v) && v < 1e15) v.toLong().toString() else "%.1f".format(java.util.Locale.ROOT, v)

    private fun rarityName(r: String): String = r.lowercase().replaceFirstChar { it.uppercase() }
}
