package fishmod.features.hud

import fishmod.utils.SkyblockLocation
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component

object ExoticTooltip {

    private val CRYSTAL = hexes("1F0030 46085E 54146E 5D1C78 63237D 6A2C82 7E4196 8E51A6 9C64B3 A875BD B88BC9 C6A3D4 D9C1E3 E5D1ED EFE1F5 FCF3FF")
    private val FAIRY = hexes("330066 4C0099 660033 660066 6600CC 7F00FF 99004C 990099 9933FF B266FF CC0066 CC00CC CC99FF E5CCFF FF007F FF00FF FF3399 FF33FF FF66B2 FF66FF FF99CC FF99FF FFCCE5 FFCCFF")

    private val SEYMOUR = mapOf("VELVET_TOP_HAT" to "_HELMET", "CASHMERE_JACKET" to "_CHESTPLATE", "SATIN_TROUSERS" to "_LEGGINGS", "OXFORD_SHOES" to "_BOOTS")
    private val SLOTS = SEYMOUR.values

    private class Target(val name: String, val rgb: Int, val slot: String?, val lab: DoubleArray)

    @Volatile private var targets: List<Target> = emptyList()
    @Volatile private var builtFrom = -1

    private var cacheList: List<Target>? = null
    private var cacheRgb = 0
    private var cacheSlot: String? = null
    private var cacheBest: Target? = null
    private var cacheDe = 0.0

    private fun targets(): List<Target> {
        val armor = NeuItems.armorColors()
        val dyes = NeuItems.dyes()
        val key = armor.size * 31 + dyes.size
        if (key == builtFrom) return targets
        val list = ArrayList<Target>()
        fun add(name: String, rgb: Int, slot: String?) = list.add(Target(name, rgb, slot, lab(rgb)))
        dyes.forEach { d -> d.hex?.toIntOrNull(16)?.let { add("${d.name} Dye", it, null) } }
        FAIRY.forEach { add("Fairy #%06X".format(it), it, null) }
        CRYSTAL.forEach { add("Crystal #%06X".format(it), it, null) }
        armor.forEach { (id, c) -> if (id !in SEYMOUR) add(pretty(id), c and 0xFFFFFF, SLOTS.firstOrNull { id.endsWith(it) }) }
        targets = list
        builtFrom = key
        return list
    }

    private fun pretty(id: String) = id.lowercase().split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    private fun lab(rgb: Int): DoubleArray {
        fun lin(c: Int): Double { val v = c / 255.0; return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
        val r = lin(rgb shr 16 and 255); val g = lin(rgb shr 8 and 255); val b = lin(rgb and 255)
        fun f(t: Double) = if (t > 0.008856) Math.cbrt(t) else 7.787 * t + 16.0 / 116.0
        val x = f((r * 0.4124564 + g * 0.3575761 + b * 0.1804375) / 0.95047)
        val y = f(r * 0.2126729 + g * 0.7151522 + b * 0.0721750)
        val z = f((r * 0.0193339 + g * 0.1191920 + b * 0.9503041) / 1.08883)
        return doubleArrayOf(116 * y - 16, 500 * (x - y), 200 * (y - z))
    }

    private fun de2000(p: DoubleArray, q: DoubleArray): Double {
        val c1 = Math.hypot(p[1], p[2]); val c2 = Math.hypot(q[1], q[2])
        val cm7 = Math.pow((c1 + c2) / 2, 7.0)
        val g = 0.5 * (1 - Math.sqrt(cm7 / (cm7 + Math.pow(25.0, 7.0))))
        val a1 = p[1] * (1 + g); val a2 = q[1] * (1 + g)
        val cp1 = Math.hypot(a1, p[2]); val cp2 = Math.hypot(a2, q[2])
        fun hue(b: Double, a: Double) = if (a == 0.0 && b == 0.0) 0.0 else Math.toDegrees(Math.atan2(b, a)).let { if (it < 0) it + 360 else it }
        val h1 = hue(p[2], a1); val h2 = hue(q[2], a2)
        val dL = q[0] - p[0]; val dC = cp2 - cp1
        var dh = h2 - h1
        if (cp1 * cp2 == 0.0) dh = 0.0 else if (dh > 180) dh -= 360 else if (dh < -180) dh += 360
        val dH = 2 * Math.sqrt(cp1 * cp2) * Math.sin(Math.toRadians(dh / 2))
        val lm = (p[0] + q[0]) / 2; val cm = (cp1 + cp2) / 2
        val hm = when {
            cp1 * cp2 == 0.0 -> h1 + h2
            Math.abs(h1 - h2) <= 180 -> (h1 + h2) / 2
            h1 + h2 < 360 -> (h1 + h2 + 360) / 2
            else -> (h1 + h2 - 360) / 2
        }
        val t = 1 - 0.17 * Math.cos(Math.toRadians(hm - 30)) + 0.24 * Math.cos(Math.toRadians(2 * hm)) +
            0.32 * Math.cos(Math.toRadians(3 * hm + 6)) - 0.20 * Math.cos(Math.toRadians(4 * hm - 63))
        val sl = 1 + 0.015 * (lm - 50) * (lm - 50) / Math.sqrt(20 + (lm - 50) * (lm - 50))
        val sc = 1 + 0.045 * cm; val sh = 1 + 0.015 * cm * t
        val cm7b = Math.pow(cm, 7.0)
        val rt = -2 * Math.sqrt(cm7b / (cm7b + Math.pow(25.0, 7.0))) * Math.sin(Math.toRadians(60 * Math.exp(-Math.pow((hm - 275) / 25, 2.0))))
        return Math.sqrt((dL / sl).let { it * it } + (dC / sc).let { it * it } + (dH / sh).let { it * it } + rt * (dC / sc) * (dH / sh))
    }

    // tiers and ΔE idea from Seymour Analyzer
    private fun seymour(id: String, rgb: Int, lines: MutableList<Component>) {
        val slot = SEYMOUR[id]
        val all = targets()
        if (all !== cacheList || rgb != cacheRgb || slot != cacheSlot) {
            val l = lab(rgb)
            val b = all.filter { it.slot == null || it.slot == slot }.minByOrNull { de2000(it.lab, l) }
            cacheList = all; cacheRgb = rgb; cacheSlot = slot; cacheBest = b
            cacheDe = if (b != null) de2000(b.lab, l) else 0.0
        }
        val best = cacheBest
        val out = ArrayList<Component>()
        out.add(Component.literal("§7Hex: ").append(Component.literal("#%06X".format(rgb)).withStyle { it.withColor(rgb) }))
        if (best != null) quality(best, cacheDe, out)
        lines.addAll(minOf(1, lines.size), out)
    }

    private fun quality(best: Target, de: Double, lines: MutableList<Component>) {
        val (col, tier) = when {
            de <= 1 -> "§c" to "T1<"
            de <= 2 -> "§d" to "T1"
            de <= 5 -> "§6" to "T2"
            else -> "§7" to "T3+"
        }
        lines.add(Component.literal("§7Closest: §f${best.name} " + "$col%.2f §8- $col$tier".format(de)))
    }

    private fun hexes(s: String) = s.split(' ').map { it.toInt(16) }.toSet()

    @JvmStatic
    fun init() {
        FocusMode.init()
        ItemTooltipCallback.EVENT.register(ItemTooltipCallback { stack, _, _, lines ->
            if (!FishSettings.exoticTooltip || !SkyblockLocation.inSkyblock()) return@ItemTooltipCallback
            try {
                val rgb = stack.get(DataComponents.DYED_COLOR)?.rgb()?.and(0xFFFFFF) ?: return@ItemTooltipCallback
                val tag = stack.fishmodCustomDataTag() ?: return@ItemTooltipCallback
                if (tag.contains("dye_item")) return@ItemTooltipCallback
                val id = tag.getString("id").orElse("")
                NeuItems.ensureLoaded()
                if (id in SEYMOUR) {
                    if (FishSettings.seymourTooltip) seymour(id, rgb, lines)
                    return@ItemTooltipCallback
                }
                val base = NeuItems.armorColor(id)
                if (base == null || base == rgb) {
                    lines.add(Component.literal("§7Hex: ").append(Component.literal("#%06X".format(rgb)).withStyle { it.withColor(rgb) }))
                    return@ItemTooltipCallback
                }
                val type = when {
                    rgb in CRYSTAL -> "§bCRYSTAL"
                    rgb in FAIRY -> "§dFAIRY"
                    else -> "§6EXOTIC"
                }
                val name = lines.firstOrNull() ?: return@ItemTooltipCallback
                lines[0] = name.copy().append(Component.literal(" §8[$type§8]"))
                lines.add(Component.literal("§7Hex: §f#%06X §8(default #%06X)".format(rgb, base)))
            } catch (e: Exception) {
                FishDiag.fail("ExoticTooltip.1", "exotic tooltip failed for ${stack.hoverName.string}", e)
            }
        })
    }
}
