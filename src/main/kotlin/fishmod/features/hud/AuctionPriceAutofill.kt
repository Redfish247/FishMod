package fishmod.features.hud
import fishmod.compat.frontLine
import fishmod.compat.showScreen
import fishmod.compat.curScreen

import fishmod.features.dungeon.trackers.CroesusPrices
import fishmod.utils.debug.FishDiag
import fishmod.mixin.accessors.AbstractSignEditScreenAccessor
import fishmod.utils.SkyblockLocation
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.world.item.ItemStack

object AuctionPriceAutofill {

    private val GUI_NAMES = setOf("Create BIN Auction", "Create Auction")
    private val FORMAT = Regex("§.")

    @JvmField @Volatile var suppressSignSend = false

    private var pendingItem: ItemStack? = null
    private var lastSeenStack: ItemStack? = null

    @JvmStatic
    fun init() {
        ScreenEvents.AFTER_INIT.register(ScreenEvents.AfterInit { _, screen, w, h -> onScreenInit(screen, w, h) })
    }

    @JvmStatic
    fun trackScreen(screen: AbstractContainerScreen<*>) {
        if (!FishSettings.auctionPriceAutofillEnabled || !SkyblockLocation.inSkyblock()) return
        val title = fishmod.utils.ScreenTitle.plain(screen)
        if (title !in GUI_NAMES) return
        val stack = FishDiag.notNull(screen.menu.slots.getOrNull(13)?.item, "AuctionPriceAutofill.1") { "'$title' screen has no slot 13 (slots=${screen.menu.slots.size})" } ?: return
        if (stack.isEmpty) return
        val prev = lastSeenStack
        if (prev != null && ItemStack.isSameItemSameComponents(prev, stack)) return
        lastSeenStack = stack.copy()
        pendingItem = stack.copy()
        ItemValue.estimate(stack)
        val id = ItemValue.priceId(stack)
        CroesusPrices.threeDayAvg(id)
        CroesusPrices.currentLowBin(id)
    }

    private fun onScreenInit(screen: Screen, width: Int, height: Int) {
        if (!FishSettings.auctionPriceAutofillEnabled || !SkyblockLocation.inSkyblock()) return
        if (screen !is AbstractSignEditScreen) return
        val item = pendingItem ?: return
        val sign = FishDiag.notNull((screen as AbstractSignEditScreenAccessor).`fishmod$getSign`(), "AuctionPriceAutofill.2") { "sign edit screen has no sign entity" } ?: return
        val lines = Array(4) { i -> sign.frontLine(i) }
        val plain = lines.map { it.replace(FORMAT, "").trim().lowercase() }
        if (!plain[1].startsWith("^^^") || plain.none { it.contains("auction") || it.contains("bid") }) return
        if (!plain[2].contains("auction") || !(plain[3].contains("bid") || plain[3].contains("price"))) {
            FishDiag.fail("AuctionPriceAutofill.4", "auction sign text not recognised: ${lines.joinToString(" | ")}")
            return
        }

        val avg = CroesusPrices.threeDayAvg(ItemValue.priceId(item))
        val value = if (avg > 0.0) avg + ModifierValue.calc(item) else ItemValue.estimate(item)
        val pct = FishSettings.auctionAutofillPercent.coerceIn(0, 50) / 100.0
        val suggested = if (value > 0.0) Math.floor(value * (1.0 - pct)).toLong() else 0L

        val mc = Minecraft.getInstance()
        mc.execute {
            try {
                val replacement = AuctionPriceScreen(sign, lines, item, suggested)
                suppressSignSend = true
                try { mc.showScreen(replacement) } finally { suppressSignSend = false }
                replacement.init(width, height)
            } catch (e: Exception) {
                FishDiag.fail("AuctionPriceAutofill.3", "opening auction price screen failed suggested=$suggested", e)
            }
        }
    }
}
