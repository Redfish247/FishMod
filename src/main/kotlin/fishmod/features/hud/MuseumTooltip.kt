package fishmod.features.hud

import fishmod.features.visuals.ClassicSkyblock
import fishmod.pv.api.HypixelApiClient
import fishmod.pv.api.ProfileFetcher
import fishmod.pv.data.MuseumCatalog
import fishmod.pv.networth.InventoryDecoder
import fishmod.utils.SkyblockLocation
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.minecraft.network.chat.Component

object MuseumTooltip {

    private const val REFRESH_MS = 30L * 60L * 1000L

    @Volatile private var donated: Set<String>? = null
    @Volatile private var fetching = false
    private var nextFetch = 0L

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            if (!FishSettings.itemTooltipMuseum || !SkyblockLocation.inSkyblock() || fetching) return@register
            val now = System.currentTimeMillis()
            if (now < nextFetch) return@register
            val uuid = mc.player?.uuid ?: return@register
            nextFetch = now + REFRESH_MS
            fetching = true
            HypixelApiClient.skyblockMuseum(uuid).whenComplete { opt, error ->
                try {
                    if (error == null && opt != null && opt.isPresent) {
                        val member = ProfileFetcher.findMuseumMember(opt.get(), null, HypixelApiClient.undashed(uuid))
                        if (member != null) donated = MuseumCatalog.resolveDonations(InventoryDecoder.parseMuseumById(member)).keys
                    } else {
                        nextFetch = System.currentTimeMillis() + 60_000L
                    }
                } catch (e: Exception) {
                    FishDiag.fail("MuseumTooltip.1", "museum parse failed", e)
                } finally {
                    fetching = false
                }
            }
        }

        ItemTooltipCallback.EVENT.register { stack, _, _, lines ->
            if (!FishSettings.itemTooltipMuseum || stack.isEmpty || !SkyblockLocation.inSkyblock()) return@register
            val set = donated ?: return@register
            val id = MuseumCatalog.canonicalSlotId(ClassicSkyblock.skyblockId(stack) ?: return@register)
            if (!MuseumCatalog.isCataloged(id)) return@register
            lines.add(Component.literal(if (id in set) "§aDonated to Museum" else "§cNot donated to Museum"))
        }
    }
}
