package fishmod.features.extras

import com.google.gson.JsonObject
import fishmod.features.FishHudEditor
import fishmod.features.HudExample
import fishmod.features.HudPreview
import fishmod.features.diana.DianaTracker
import fishmod.utils.FishUtil
import fishmod.utils.HypixelApi
import fishmod.utils.SkyblockLocation
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.FishHudLayer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import fishmod.features.extras.ExtrasSettings as S

object SkillOverflow {
    data class Lvl(val level: Int, val into: Long, val need: Long) {
        val frac get() = if (need > 0) into.toDouble() / need else 1.0
    }

    private val TABLE = LongArray(61)
    private val CAPS = linkedMapOf(
        "Combat" to 60, "Farming" to 60, "Fishing" to 50, "Mining" to 60, "Foraging" to 57,
        "Enchanting" to 60, "Alchemy" to 50, "Carpentry" to 50, "Taming" to 60, "Hunting" to 50
    )

    init {
        val per = intArrayOf(
            50, 125, 200, 300, 500, 750, 1000, 1500, 2000, 3500, 5000, 7500, 10000, 15000, 20000, 30000,
            50000, 75000, 100000, 200000, 300000, 400000, 500000, 600000, 700000, 800000, 900000, 1000000,
            1100000, 1200000, 1300000, 1400000, 1500000, 1600000, 1700000, 1800000, 1900000, 2000000, 2100000,
            2200000, 2300000, 2400000, 2500000, 2600000, 2750000, 2900000, 3100000, 3400000, 3700000, 4000000,
            4300000, 4600000, 4900000, 5200000, 5500000, 5800000, 6100000, 6400000, 6700000, 7000000
        )
        for (i in per.indices) TABLE[i + 1] = TABLE[i] + per[i]
    }

    // idea from SkyHanni
    fun levelOf(xp: Long): Lvl {
        var lvl = 0
        while (lvl < 60 && xp >= TABLE[lvl + 1]) lvl++
        if (lvl < 60) return Lvl(lvl, xp - TABLE[lvl], TABLE[lvl + 1] - TABLE[lvl])
        var rest = xp - TABLE[60]
        var slope = 600_000L
        var next = 7_600_000L
        while (rest >= next) {
            rest -= next
            lvl++
            next += slope
            if (lvl % 10 == 0) slope *= 2
        }
        return Lvl(lvl, rest, next)
    }

    fun cap(skill: String) = CAPS[skill] ?: 60

    fun shown(skill: String, overflow: Boolean): Lvl? {
        val l = levelOf(totals[skill] ?: return null)
        if (overflow || l.level < cap(skill)) return l
        return Lvl(cap(skill), 0, 0)
    }

    private val totals = HashMap<String, Long>()
    private var rcTotal: Long? = null
    private var lastFetchAt = 0L
    private var fetchInFlight = false
    var active = ""
        private set

    fun init() {
        ClientPlayConnectionEvents.JOIN.register { _, _, _ -> totals.clear(); lastFetchAt = 0; active = "" }
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            if (!anyOn() || client.player == null || !SkyblockLocation.inSkyblock()) return@register
            val now = System.currentTimeMillis()
            if (fetchInFlight || now - lastFetchAt < 60_000L) return@register
            lastFetchAt = now
            fetchInFlight = true
            HypixelApi.getLocalMember(client) { member ->
                fetchInFlight = false
                FishDiag.guard("SkillOverflow.1", "skill overflow apply threw") { apply(member) }
            }
        }
        ItemTooltipCallback.EVENT.register(ItemTooltipCallback { stack, _, _, lines ->
            if (S.skillOverflowTooltip && !stack.isEmpty) FishDiag.guard("SkillOverflow.2", "skill tooltip threw") { tooltip(lines) }
        })
        FishHudEditor.register("Skill Progress Bar", { S.skillBarX }, { S.skillBarX = it }, { S.skillBarY }, { S.skillBarY = it }, BAR_W, BAR_H,
            { S.skillBarScale }, { S.skillBarScale = it })
        HudPreview.register("Skill Progress Bar") { HudExample(BAR_W, BAR_H) { ctx -> drawBar(ctx, barFrac() ?: 0.6) } }
        FishHudEditor.register("All Skills", { S.allSkillsHudX }, { S.allSkillsHudX = it }, { S.allSkillsHudY }, { S.allSkillsHudY = it }, 150, 90,
            { S.allSkillsHudScale }, { S.allSkillsHudScale = it })
        HudPreview.register("All Skills") { HudPreview.text(allLines().ifEmpty { sampleAll() }) }
        FishHudLayer.addLast(Identifier.fromNamespaceAndPath("fishmod", "skill_overflow_huds"), "All Skills") { ctx, _ ->
            try { if (!FishHudEditor.isOpen()) render(ctx) } catch (t: Throwable) { FishDiag.fail("SkillOverflow.3", "skill overflow hud render failed", t) }
        }
    }

    private fun anyOn() = S.skillHud || S.skillBar || S.allSkillsHud || S.skillOverflowTooltip || S.skillOverflowLevelUp

    private fun apply(member: JsonObject?) {
        val exp = member?.getAsJsonObject("player_data")?.getAsJsonObject("experience") ?: return
        if (exp.has("SKILL_RUNECRAFTING")) rcTotal = exp.get("SKILL_RUNECRAFTING").asDouble.toLong()
        for (skill in CAPS.keys) {
            val key = "SKILL_" + skill.uppercase()
            if (!exp.has(key)) continue
            val api = exp.get(key).asDouble.toLong()
            totals[skill] = maxOf(totals[skill] ?: 0L, api)
        }
    }

    fun addGain(skill: String, gain: Double) {
        active = skill
        val old = totals[skill] ?: return
        val before = levelOf(old).level
        val now = old + gain.toLong()
        totals[skill] = now
        val after = levelOf(now).level
        if (S.skillOverflowLevelUp && after > before && after > cap(skill)) levelUp(skill, before, after)
    }

    private fun levelUp(skill: String, from: Int, to: Int) {
        FishUtil.addChatMessage(Component.literal(
            "§3§l---------------------------------\n  §b§lSKILL LEVEL UP §3$skill §8$from➜§3$to\n  §7Overflow level\n§3§l---------------------------------"
        ))
        Minecraft.getInstance().player?.playSound(SoundEvents.PLAYER_LEVELUP, 1f, 1f)
    }

    private fun allLines(): List<String> = CAPS.keys.mapNotNull { skill ->
        val l = shown(skill, S.allSkillsOverflow) ?: return@mapNotNull null
        val color = if (skill == active) "§2" else "§a"
        val prog = if (l.need > 0) "§b${DianaTracker.short(l.into.toDouble())}§6/§b${DianaTracker.short(l.need.toDouble())}" else "§6MAX"
        "$color$skill ${l.level} §7($prog§7)"
    }

    private fun sampleAll() = CAPS.keys.map { "§a$it ${cap(it)} §7(§6MAX§7)" }

    private const val BAR_W = 182
    private const val BAR_H = 5

    private fun barFrac(): Double? = if (active.isEmpty()) null else shown(active, S.skillBarOverflow)?.frac

    private fun drawBar(ctx: GuiGraphicsExtractor, frac: Double) {
        ctx.fill(0, 0, BAR_W, BAR_H, 0xC0000000.toInt())
        ctx.fill(0, 0, (BAR_W * frac.coerceIn(0.0, 1.0)).toInt(), BAR_H, S.skillBarColor)
    }

    private fun render(ctx: GuiGraphicsExtractor) {
        if (!SkyblockLocation.inSkyblock()) return
        val mc = Minecraft.getInstance()
        if (S.skillBar && SkillProgressHud.visible()) barFrac()?.let { f ->
            withPose(ctx, S.skillBarX, S.skillBarY, S.skillBarScale) { drawBar(ctx, f) }
        }
        if (S.allSkillsHud) {
            val lines = allLines()
            if (lines.isNotEmpty()) withPose(ctx, S.allSkillsHudX, S.allSkillsHudY, S.allSkillsHudScale) {
                lines.forEachIndexed { i, s -> ctx.text(mc.font, Component.literal(s), 0, i * 10, -1, true) }
            }
        }
    }

    private inline fun withPose(ctx: GuiGraphicsExtractor, x: Int, y: Int, scale: Double, draw: () -> Unit) {
        ctx.pose().pushMatrix()
        try {
            ctx.pose().translate(x.toFloat(), y.toFloat())
            ctx.pose().scale(scale.toFloat(), scale.toFloat())
            draw()
        } finally {
            ctx.pose().popMatrix()
        }
    }

    private fun tooltip(lines: MutableList<Component>) {
        if (lines.isEmpty()) return
        val avgIdx = lines.indexOfFirst { it.string.contains("Skill Avg.") }
        if (avgIdx >= 0) {
            val lv = CAPS.keys.filter { it != "Carpentry" }.mapNotNull { s -> totals[s]?.let { levelOf(it).level } }
            if (lv.isNotEmpty()) lines.add(avgIdx + 1, Component.literal("§b${"%.1f".format(lv.average())} Overflow Skill Avg."))
            return
        }
        val idx = lines.indexOfFirst { it.string.contains("Max Skill level reached!") }
        if (idx < 0) return
        val skill = HypixelApi.STRIP_COLOR.matcher(lines[0].string).replaceAll("").trim().substringBefore(' ')
        if (skill == "Runecrafting") { val x = (rcTotal ?: return) - 94_450L; if (x > 0) lines.add(minOf(idx + 2, lines.size), Component.literal("§b§lOVERFLOW XP: §7${"%,d".format(x)}")); return }
        val l = shown(skill, true) ?: return
        if (l.level < cap(skill)) return
        lines[0] = Component.literal("§a$skill ${l.level}")
        val pct = "%.1f".format(l.frac * 100)
        val filled = (l.frac * 20).toInt().coerceIn(0, 20)
        lines[idx] = Component.literal("§7Progress to Level ${l.level + 1}: §e$pct%")
        lines.add(idx + 1, Component.literal("§2" + "-".repeat(filled) + "§f" + "-".repeat(20 - filled) +
            " §e${"%,d".format(l.into)}§6/§e${"%,d".format(l.need)}"))
        lines.add(idx + 2, Component.literal("§b§lOVERFLOW XP: §7${"%,d".format((totals[skill] ?: 0L) - TABLE[minOf(cap(skill), 60)])}"))
    }
}
