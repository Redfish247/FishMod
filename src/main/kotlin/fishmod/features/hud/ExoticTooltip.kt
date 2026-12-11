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
    private val PURE = named("Red FF0000 Green 00FF00 Blue 0000FF Yellow FFFF00 Cyan 00FFFF White FFFFFF Black 000000")
    private val EXO_PURE = named("red 993333 orange D87F33 yellow E5E533 green 7FCC19 dark_green 667F33 light_blue 6699D8 cyan 4C7F99 blue 334CB2 pink F27FA5 purple 7F3FB2 magenta B24CD8 brown 664C33 light_grey 999999 grey 4C4C4C black 191919")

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
        PURE.forEach { (n, c) -> add("Pure $n", c, null) }
        EXO_PURE.forEach { (n, c) -> add("Exo pure $n", c, null) }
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

    private fun de76(p: DoubleArray, q: DoubleArray) = Math.hypot(Math.hypot(p[0] - q[0], p[1] - q[1]), p[2] - q[2])

    // tiers and ΔE idea from Seymour Analyzer
    private fun seymour(id: String, rgb: Int, lines: MutableList<Component>) {
        val slot = SEYMOUR[id]
        val all = targets()
        if (all !== cacheList || rgb != cacheRgb || slot != cacheSlot) {
            val l = lab(rgb)
            val b = all.filter { it.slot == null || it.slot == slot }.minByOrNull { de76(it.lab, l) }
            cacheList = all; cacheRgb = rgb; cacheSlot = slot; cacheBest = b
            cacheDe = if (b != null) de76(b.lab, l) else 0.0
        }
        val best = cacheBest
        val out = ArrayList<Component>()
        out.add(Component.literal("§7Hex: ").append(Component.literal("#%06X".format(rgb)).withStyle { it.withColor(rgb) }))
        if (best != null) quality(best, cacheDe, out)
        lines.addAll(minOf(1, lines.size), out)
    }

    private fun quality(best: Target, de: Double, lines: MutableList<Component>) {
        val col = when {
            de <= 1 -> "§c"
            de <= 2 -> "§d"
            de <= 5 -> "§6"
            else -> "§f"
        }
        lines.add(Component.literal("§7Closest: §f${best.name} §7- ΔE: $col" + "%.2f".format(de)))
    }

    private fun hexes(s: String) = s.split(' ').map { it.toInt(16) }.toSet()
    private fun named(s: String) = s.split(' ').chunked(2).map { (n, h) -> n.replace('_', ' ') to h.toInt(16) }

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
