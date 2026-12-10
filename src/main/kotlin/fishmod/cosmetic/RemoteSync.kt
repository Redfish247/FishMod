package fishmod.cosmetic

import fishmod.utils.debug.FishDiag
import fishmod.utils.HypixelApi
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.minecraft.client.Minecraft

object RemoteSync {

    private const val BASE_TICKS = 20 * 5
    private const val MAX_TICKS = 20 * 30
    private const val STEP_TICKS = 20 * 5

    private var tick = 0
    private var interval = BASE_TICKS
    @Volatile
    private var version: Long = -1
    private var lastUuids: Set<String> = setOf()
    private var lastTabSize = 0
    private var appliedLiveRev = -1L
    private val dashlessIds = HashMap<java.util.UUID, String>()

    @JvmStatic
    fun dashless(id: java.util.UUID): String = dashlessIds.getOrPut(id) { id.toString().replace("-", "") }

    @JvmStatic
    fun init() {
        ClientPlayConnectionEvents.JOIN.register { _, _, _ ->
            FishDiag.guard("RemoteSync.1", "cosmetic sync on join failed") { reset(); refresh() }
        }
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            val size = tabSize()
            if (size != lastTabSize) {
                val grew = size > lastTabSize
                lastTabSize = size
                if (grew) {
                    interval = BASE_TICKS
                    tick = interval
                }
            }
            if (CosmeticLive.ready) {
                interval = BASE_TICKS
                if (CosmeticLive.rev != appliedLiveRev) tick = interval
            }
            tick++
            if (tick < interval) return@register
            tick = 0
            FishDiag.guard("RemoteSync.2", "cosmetic sync tick failed") { refresh() }
        }
    }

    private fun reset() {
        tick = 0
        interval = BASE_TICKS
        version = -1
        lastUuids = setOf()
        lastTabSize = 0
        appliedLiveRev = -1L
        dashlessIds.clear()
    }

    private fun tabSize(): Int {
        val mc = Minecraft.getInstance()
        return if (mc.connection == null) 0 else fishmod.utils.TabListCache.entries.size + (mc.level?.players()?.size ?: 0)
    }

    @JvmStatic
    fun forceSync() {
        version = -1
        appliedLiveRev = -1L
        interval = BASE_TICKS
        tick = 0
        refresh()
    }

    private fun refresh() {
        val nicksOn = FishSettings.remoteNicksEnabled
        val sizeOn = FishSettings.playerSizeShared
        val badgesOn = FishSettings.badgesEnabled
        val itemsOn = FishSettings.remoteItemsEnabled
        if (!itemsOn) RemoteItems.clearAll()
        if (!nicksOn) RemoteNicks.clearAll()
        if (!sizeOn) RemoteScales.clearAll()
        if (!FishSettings.showOthersCapes) fishmod.features.cosmetics.CustomCape.clearAll()
        if (!badgesOn) fishmod.cosmetic.badge.BadgeManager.clearAll()
        if (!nicksOn && !sizeOn && !badgesOn && !itemsOn && !FishSettings.showOthersCapes && !FishSettings.customCapeEnabled) return

        val mc = Minecraft.getInstance()
        if (mc.connection == null || mc.player == null) return
        val selfUuid = dashless(mc.player!!.getUUID())
        fishmod.features.cosmetics.CustomCape.syncOwn(selfUuid)
        val selfName = mc.player!!.gameProfile.name()
        val names = HashMap<String, String>()
        if (selfName != null && selfName.isNotEmpty()) names[selfName] = selfUuid
        val uuidToName = HashMap<String, String>()
        for (te in fishmod.utils.TabListCache.entries) {
            val gp = te.info.profile ?: continue
            if (gp.id() == null) continue
            val name = gp.name()
            if (name == null || name.isEmpty()) continue
            val u = dashless(gp.id())
            names[name] = u
            if (u == selfUuid) continue
            uuidToName[u] = name
        }
        mc.level?.players()?.forEach { p ->
            if (p.uuid.version() != 4) return@forEach
            val name = p.gameProfile.name()
            if (name == null || name.isEmpty()) return@forEach
            val u = dashless(p.uuid)
            names[name] = u
            if (u != selfUuid) uuidToName[u] = name
        }
        fishmod.cosmetic.badge.BadgeManager.replaceNames(names)
        if (dashlessIds.size > 1024) dashlessIds.clear()
        if (uuidToName.isEmpty() && !badgesOn && !nicksOn && !itemsOn) return

        val newPlayers = !lastUuids.containsAll(uuidToName.keys)
        val since = if (newPlayers) -1L else version
        val keys: Set<String> = HashSet(uuidToName.keys)
        val queryKeys: Set<String> = keys + selfUuid
        if (queryKeys.isEmpty()) return

        val live = CosmeticLive.slice(queryKeys)
        if (live != null) {
            if (!newPlayers && CosmeticLive.rev == appliedLiveRev && keys == lastUuids) return
            appliedLiveRev = CosmeticLive.rev
            lastUuids = keys
            apply(keys, queryKeys, uuidToName, selfUuid, live.nicks, live.items, live.scales, live.badges, live.blocked, live.cleared, live.capes)
            return
        }

        HypixelApi.fetchSync(queryKeys, since) { ver, nicks, items, scales, badges, blocked, cleared, capes ->
            mc.execute {
                version = ver
                lastUuids = keys
                lastTabSize = tabSize()
                val changed = nicks != null || items != null || scales != null || badges != null || capes != null
                interval = if (changed) BASE_TICKS else minOf(interval + STEP_TICKS, MAX_TICKS)
                apply(keys, queryKeys, uuidToName, selfUuid, nicks, items, scales, badges, blocked, cleared, capes)
            }
        }
    }

    private fun apply(
        keys: Set<String>, queryKeys: Set<String>, uuidToName: Map<String, String>, selfUuid: String,
        nicks: Map<String, String>?, items: Map<String, String>?, scales: Map<String, String>?,
        badges: Map<String, String>?, blocked: Set<String>?, cleared: Map<String, Long>?, capes: Map<String, String>?,
    ) {
        try {
            fishmod.utils.InstallHeartbeat.applyAdminRevoke(blocked?.contains(selfUuid) == true, cleared?.get(selfUuid) ?: 0L)
            if (nicks != null && FishSettings.remoteNicksEnabled) RemoteNicks.acceptNicks(uuidToName, nicks)
            if (items != null && FishSettings.remoteItemsEnabled) RemoteItems.acceptItems(keys, items)
            if (scales != null && FishSettings.playerSizeShared) RemoteScales.acceptScales(keys, scales)
            if (capes != null && FishSettings.showOthersCapes) fishmod.features.cosmetics.CustomCape.acceptCapes(keys, capes)
            if (badges != null && FishSettings.badgesEnabled) fishmod.cosmetic.badge.BadgeManager.acceptBadges(queryKeys, badges)
        } catch (t: Throwable) {
            FishDiag.fail("RemoteSync.3", "applying synced cosmetics failed (${keys.size} players)", t)
        }
    }
}
