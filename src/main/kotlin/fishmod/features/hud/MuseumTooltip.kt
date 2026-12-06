package fishmod.features.hud

import fishmod.features.visuals.ClassicSkyblock
import fishmod.pv.api.HypixelApiClient
import fishmod.pv.api.ProfileFetcher
import fishmod.pv.data.MuseumCatalog
import fishmod.pv.networth.InventoryDecoder
import fishmod.pv.price.HypixelItemsCache
import com.google.gson.JsonObject
import fishmod.utils.SkyblockLocation
import fishmod.utils.config.values.FishSettings
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.minecraft.network.chat.Component

object MuseumTooltip {

    private const val REFRESH_MS = 30L * 60L * 1000L

    @Volatile private var member: JsonObject? = null
    @Volatile private var donated: Set<String>? = null
    @Volatile private var fetching = false
    private var nextFetch = 0L

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            if (!FishSettings.itemTooltipMuseum || !SkyblockLocation.inSkyblock()) return@register
            if (HypixelItemsCache.allItems().isEmpty()) {
                HypixelItemsCache.requestIfEmpty()
                return@register
            }
            val m = member
            if (donated == null && m != null) {
                val set = MuseumCatalog.resolveDonations(InventoryDecoder.parseMuseumById(m)).keys
                donated = set
                fishmod.utils.debug.FishDebug.LOGGER.info("[MuseumTooltip] donated={} catalog={} items={}", set.size, MuseumCatalog.donationIds(fishmod.pv.gui.nav.MuseumSort.ALL).size, HypixelItemsCache.allItems().size)
            }
            if (fetching) return@register
            val now = System.currentTimeMillis()
            if (now < nextFetch) return@register
            val uuid = mc.player?.uuid ?: return@register
            nextFetch = now + REFRESH_MS
            fetching = true
            HypixelApiClient.skyblockProfiles(uuid).thenCompose { profiles ->
                val list = profiles.orElse(null)?.getAsJsonArray("profiles")
                val pid = list?.map { it.asJsonObject }?.firstOrNull { it.get("selected")?.asBoolean == true }?.get("profile_id")?.asString
                if (pid == null) java.util.concurrent.CompletableFuture.completedFuture(java.util.Optional.empty<Pair<com.google.gson.JsonObject, String>>())
                else HypixelApiClient.skyblockMuseum(uuid, pid).thenApply { o -> o.map { it to pid } }
            }.whenComplete { opt, error ->
                try {
                    if (error == null && opt != null && opt.isPresent) {
                        val found = ProfileFetcher.findMuseumMember(opt.get().first, opt.get().second, HypixelApiClient.undashed(uuid))
                        if (found != null) {
                            member = found
                            donated = null
                        } else {
                            FishDiag.fail("MuseumTooltip.2", "no museum member for own uuid", null)
                        }
                    } else {
                        FishDiag.fail("MuseumTooltip.3", "museum fetch failed", error)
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
