package fishmod.features.hud

import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.utils.SkyblockLocation
import fishmod.utils.FishUtil.abbr
import fishmod.utils.networth.ItemsDb
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack

object ItemPriceTooltip {

    private var lastRefresh = 0L
    private val LAST_PHASE = Identifier.fromNamespaceAndPath("fishmod", "item_price_tooltip_last")

    private const val CACHE_TTL_MS = 1000L
    private var cachedStack: ItemStack? = null
    private var cachedAt = 0L
    private var cachedLines: List<Component> = emptyList()

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register {
            if (!FishSettings.itemTooltipPrices || !SkyblockLocation.inSkyblock()) return@register
            val now = System.currentTimeMillis()
            if (now - lastRefresh < 60_000L) return@register
            lastRefresh = now
            try {
                CroesusPrices.refreshIfStale()
            } catch (e: Exception) {
                FishDiag.fail("ItemPriceTooltip.1", "CroesusPrices.refreshIfStale threw", e)
            }
        }

        ItemTooltipCallback.EVENT.addPhaseOrdering(net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE, LAST_PHASE)
        ItemTooltipCallback.EVENT.register(LAST_PHASE, ItemTooltipCallback { stack, _, _, lines ->
            if (!FishSettings.itemTooltipPrices || !SkyblockLocation.inSkyblock() || stack.isEmpty) return@ItemTooltipCallback

            val now = System.currentTimeMillis()
            if (cachedStack === stack && now - cachedAt < CACHE_TTL_MS) {
                lines.addAll(cachedLines)
                return@ItemTooltipCallback
            }

            try {
                val id = ItemValue.priceId(stack) ?: return@ItemTooltipCallback
                val count = stack.count
                val built = ArrayList<Component>(4)

                val unit = ItemValue.estimate(stack)
                FishDiag.check(!unit.isNaN() && !unit.isInfinite(), "ItemPriceTooltip.3") { "ItemValue.estimate returned $unit for $id" }
                FishDiag.check(count > 0, "ItemPriceTooltip.7") { "non-empty stack $id has count $count" }
                if (unit > 0.0) {
                    val each = "§eValue: §6${abbr(unit)}"
                    val stackPart = if (count > 1) " §7(×$count = §6${abbr(unit * count)}§7)" else ""
                    built.add(Component.literal("$each$stackPart"))
                }

                if (id == "PET") {
                    cachedStack = stack; cachedAt = now; cachedLines = built; lines.addAll(built)
                    return@ItemTooltipCallback
                }

                val avg = CroesusPrices.threeDayAvg(id)
                FishDiag.check(!avg.isNaN(), "ItemPriceTooltip.4") { "threeDayAvg NaN for $id" }
                if (avg > 0.0) built.add(Component.literal("§e3 Day Avg: §6${abbr(avg)}"))

                val lowBin = CroesusPrices.currentLowBin(id)
                FishDiag.check(!lowBin.isNaN(), "ItemPriceTooltip.5") { "currentLowBin NaN for $id" }
                if (lowBin > 0.0) built.add(Component.literal("§eCurrent Low BIN: §6${abbr(lowBin)}"))

                val raw = if (FishSettings.itemTooltipRawCraft && fishmod.features.extras.ResourceList.craft(id) != null) rawCost(id, HashSet()) + ModifierValue.calc(stack) else 0.0
                fishmod.utils.debug.FishTrace.log("net") { "raw $id base=${if (raw > 0.0) rawCost(id, HashSet()).toLong() else 0} total=${raw.toLong()}" }
                if (raw > 0.0) built.add(Component.literal("§eRaw Craft Cost: §6${abbr(raw)}"))

                if (FishSettings.itemTooltipNpcSell) {
                    val npc = ItemsDb.npcSellPriceFor(id)
                    FishDiag.check(!npc.isNaN(), "ItemPriceTooltip.6") { "npcSellPriceFor NaN for $id" }
                    if (npc > 0.0) {
                        val total = if (count > 1) npc * count else npc
                        built.add(Component.literal("§eNPC Sell: §6${abbr(total)}"))
                    }
                }

                cachedStack = stack
                cachedAt = now
                cachedLines = built
                lines.addAll(built)
            } catch (e: Exception) {
                FishDiag.fail("ItemPriceTooltip.2", "price tooltip build failed for ${stack.hoverName.string}", e)
            }
        })

        ItemTooltipCallback.EVENT.register(LAST_PHASE, ItemTooltipCallback { stack, _, _, lines ->
            if (!FishSettings.itemTooltipId || !SkyblockLocation.inSkyblock()) return@ItemTooltipCallback
            val id = stack.fishmodCustomDataTag()?.getString("id")?.orElse("").orEmpty()
            if (id.isNotEmpty()) lines.add(Component.literal("§8ID: $id"))
        })
    }

    private fun rawCost(id: String, seen: MutableSet<String>): Double {
        val r = if (seen.size < 8 && seen.add(id)) fishmod.features.extras.ResourceList.craft(id) else null
        if (r == null) return CroesusPrices.price(id).let { if (it > 0.0) it else Double.NaN }
        var sum = 0.0
        for (i in r.inputs.filterNotNull()) sum += rawCost(i.id, seen) * i.count
        seen.remove(id)
        val craft = sum / r.output.count.coerceAtLeast(1)
        val buy = if (seen.isEmpty()) 0.0 else CroesusPrices.price(id)
        return if (buy > 0.0 && (craft.isNaN() || buy < craft)) buy else craft
    }

}
