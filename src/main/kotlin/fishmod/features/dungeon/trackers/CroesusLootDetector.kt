package fishmod.features.dungeon.trackers
import fishmod.compat.curScreen

import fishmod.utils.HypixelApi
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.component.DataComponents
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import java.util.regex.Pattern

object CroesusLootDetector {
    private val CHEST_SCREEN_PATTERN: Pattern = Pattern.compile("^(Wood|Gold|Diamond|Emerald|Obsidian|Bedrock)(?: Chest)?$")
    private val CHEST_ITEM_PATTERN: Pattern = Pattern.compile("^(Wood|Gold|Diamond|Emerald|Obsidian|Bedrock)$")
    private val RUN_GUI_PATTERN: Pattern = Pattern.compile("^(?:Master )?Catacombs - .+$")

    private val pendingChests = HashMap<String, CroesusRewardParser.ChestInfo>()
    private val announced = HashMap<String, Long>()
    private const val ANNOUNCE_REPEAT_MS = 30 * 60_000L

    private var runGuiOpenPrev = false
    private var loggedThisVisit = false
    private var currentFloor: String? = null

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick { mc -> onTick(mc) })
    }

    @JvmStatic
    fun onScreenInit(screen: Screen?) {
        if (screen == null || !FishSettings.lootTrackerEnabled) return
        val title = fishmod.utils.ScreenTitle.plain(screen)

        if (RUN_GUI_PATTERN.matcher(title).matches()) {
            currentFloor = LootTrackerStore.floorFromTitle(title)
            ScreenEvents.afterExtract(screen).register { _, _, _, _, _ -> scanRunGuiPreviews() }
            return
        }

        val m = CHEST_SCREEN_PATTERN.matcher(title)
        if (m.matches()) logPending(m.group(1))
    }

    private fun scanRunGuiPreviews() {
        if (!FishSettings.lootTrackerEnabled) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val menu = player.containerMenu
        if (menu === player.inventoryMenu) return

        val slotCount = minOf(27, menu.slots.size)
        for (i in 0 until slotCount) {
            val stack = getSlot(menu, i)
            if (stack.isEmpty) continue
            val name = fishmod.utils.TextStrip.plain(stack.hoverName.string)
            if (!CHEST_ITEM_PATTERN.matcher(name).matches()) continue
            if (pendingChests.containsKey(name)) continue

            val info = CroesusRewardParser.parseRewards(getTooltip(stack), arrayOf<String?>(null))
            if (info != null) {
                pendingChests[name] = info
                if (FishSettings.lootAnnounce) info.items.forEach { CroesusPrices.price(it.id) }
            }
        }
    }

    private fun announce(chestName: String, items: List<CroesusRewardParser.RewardItem>) {
        if (!FishSettings.lootAnnounce) return
        val now = System.currentTimeMillis()
        announced.values.removeIf { now - it > ANNOUNCE_REPEAT_MS }
        val key = chestName + "|" + items.map { "${it.id}:${it.qty}" }.sorted().joinToString(",")
        if (announced.containsKey(key)) return
        val min = FishSettings.lootAnnounceMinM * 1_000_000.0
        val big = items.mapNotNull { ri ->
            val v = CroesusPrices.price(ri.id) * ri.qty.coerceAtLeast(1)
            if (v >= min) "${ri.displayName ?: ri.id} (+${CroesusProfit.fmt(v)})" else null
        }
        if (big.isEmpty()) return
        announced[key] = now
        val ch = if (FishSettings.lootAnnounceChannel == "Guild") "gc" else "pc"
        fishmod.utils.ChatQueue.enqueue("$ch ${big.joinToString(", ")}".take(250))
    }

    private fun logPending(chestName: String) {
        val info = pendingChests.remove(chestName) ?: return

        LootTrackerStore.addAll(info.items.map { Triple(it.displayName, it.id, it.qty) }, currentFloor)
        announce(chestName, info.items)
        if (!loggedThisVisit) {
            loggedThisVisit = true
            LootTrackerStore.addRun(currentFloor)
        }
    }

    private fun onTick(mc: Minecraft) {
        if (!FishSettings.lootTrackerEnabled) { runGuiOpenPrev = false; return }
        val title = if (mc.curScreen == null) "" else fishmod.utils.ScreenTitle.plain(mc.curScreen!!)
        val runGuiOpenNow = RUN_GUI_PATTERN.matcher(title).matches()
        if (runGuiOpenNow && !runGuiOpenPrev) {
            pendingChests.clear()
            loggedThisVisit = false
        }
        runGuiOpenPrev = runGuiOpenNow
    }


    private fun getSlot(menu: AbstractContainerMenu, index: Int): ItemStack =
        if (index >= 0 && index < menu.slots.size) menu.slots[index].item else ItemStack.EMPTY

    private fun getTooltip(stack: ItemStack): MutableList<String> {
        val tooltip = ArrayList<String>()
        tooltip.add(stack.hoverName.string)
        val lore = stack.get(DataComponents.LORE)
        if (lore != null) {
            for (c in lore.lines()) tooltip.add(CroesusRewardParser.coded(c))
        }
        return tooltip
    }
}
