package fishmod.features.mining

import fishmod.compat.curScreen
import fishmod.utils.FishUtil
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import fishmod.features.mining.MiningSettings as S

object HotmReminder {
    private class Cost(val perk: String, val amount: Long)

    private val COST = Regex("""([\d,]+)\s+(Mithril|Gemstone|Glacite) Powder""")
    private val TOKEN_COST = Regex("""([\d,]+)\s+Tokens? of the Mountain""")
    private val TOKENS_HAVE = Regex("""^Token of the Mountain:\s*([\d,]+)""")
    private val POWDER = Regex("""^(Mithril|Gemstone|Glacite): ([\d,]+)$""")

    private val next = HashMap<String, MutableMap<String, Cost>>()
    private val powder = HashMap<String, Long>()
    private var tokens = 0L
    private val afforded = HashSet<String>()
    private var tickN = 0

    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            if (mc.player == null || !S.miningHotmReminder) return@register
            tickN++
            if (tickN % 10 == 0) scanMenu(mc)
            if (tickN % 20 == 0) check(false)
        }
    }

    private fun num(s: String) = s.replace(",", "").toLongOrNull() ?: 0L

    private fun scanMenu(mc: Minecraft) {
        val scr = mc.curScreen as? AbstractContainerScreen<*> ?: return
        if (scr.title.string != "Heart of the Mountain") return
        val inv = mc.player?.inventory
        var seen = false
        for (slot in scr.menu.slots) {
            if (slot.container === inv || !slot.hasItem()) continue
            val st = slot.item
            val lore = st.get(DataComponents.LORE)?.lines()?.map { Mining.strip(it.string).trim() } ?: continue
            val name = Mining.strip(st.hoverName.string).trim()
            lore.firstNotNullOfOrNull { TOKENS_HAVE.find(it) }?.let { tokens = num(it.groupValues[1]); seen = true }
            val at = lore.indexOf("Cost")
            if (at < 0) { next.values.forEach { it.remove(name) }; continue }
            seen = true
            val rest = lore.drop(at + 1).takeWhile { it.isNotEmpty() }
            val p = rest.firstNotNullOfOrNull { COST.find(it) }
            val t = rest.firstNotNullOfOrNull { TOKEN_COST.find(it) }
            if (p == null && t == null) {
                fishmod.utils.debug.FishDebug.LOGGER.debug("[HotmReminder] unparsed cost for '{}': {}", name, rest)
                continue
            }
            if (p != null) next.getOrPut(p.groupValues[2]) { HashMap() }[name] = Cost(name, num(p.groupValues[1]))
            if (t != null) next.getOrPut("Token") { HashMap() }[name] = Cost(name, num(t.groupValues[1]))
        }
        if (seen) check(true)
    }

    private fun check(silent: Boolean) {
        for (l in Mining.tabWidget("Powders:")) {
            val m = POWDER.find(l) ?: continue
            powder[m.groupValues[1]] = num(m.groupValues[2])
        }
        for ((kind, perks) in next) {
            val have = if (kind == "Token") tokens else powder[kind] ?: continue
            val best = perks.values.filter { it.amount <= have }.minByOrNull { it.amount }
            if (best == null) { afforded.remove(kind); continue }
            if (!afforded.add(kind) || silent) continue
            val what = if (kind == "Token") "a Token of the Mountain" else "$kind Powder"
            val c = Component.literal("§6[HOTM] §fYou can afford §e${best.perk} §f(§b${"%,d".format(best.amount)} $what§f)")
            Minecraft.getInstance().player?.sendSystemMessage(c)
            FishUtil.forceTitle(Component.literal("§6HOTM Upgrade"), Component.literal("§e${best.perk}"), 2500)
        }
    }
}
