package fishmod.cosmetic

import fishmod.utils.TextStrip

import fishmod.utils.debug.FishDiag
import fishmod.utils.HypixelApi
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object RemoteNicks {

    private val styledByName: MutableMap<String, Component> = ConcurrentHashMap()

    @Volatile private var version = 0

    private class Memo(val input: Component, val ver: Int, val str: String, val own: String?, val out: Component)
    private val memo = arrayOfNulls<Memo>(64)

    private val negativeCache: MutableMap<String, Long> = ConcurrentHashMap()

    private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private const val NEGATIVE_TTL_MS = 15 * 60_000L
    private const val MAX_IN_FLIGHT = 8
    private val IGN_PAT: Pattern = Pattern.compile("\\b([A-Za-z0-9_]{3,16})\\b")

    @JvmStatic
    fun init() {
        ClientPlayConnectionEvents.JOIN.register { _, _, _ -> FishDiag.guard("RemoteNicks.1", "nick upload on join failed") { uploadOwn() } }
    }

    @JvmStatic
    fun uploadOwn() {
        val mc = Minecraft.getInstance()
        if (mc.user == null) return
        val id: UUID = mc.user.profileId ?: return
        fishmod.utils.FishProxy.uploadNick(id.toString().replace("-", ""), if (NickState.isActive()) NickState.getRaw() else "")
    }

    @JvmStatic
    fun snapshot(): Map<String, Component> = HashMap(styledByName)

    @JvmStatic
    fun isEmpty(): Boolean = styledByName.isEmpty()

    @JvmStatic
    fun forceRefresh() {
        uploadOwn()
        ChatNickRefresher.requestRefresh()
        RemoteSync.forceSync()
    }

    private fun isHidden(name: String): Boolean =
        fishmod.utils.config.values.FishSettings.hiddenNicks.split(',').any { it.trim().equals(name, ignoreCase = true) }

    @JvmStatic
    fun clearAll() {
        version++
        styledByName.clear()
    }

    @JvmStatic
    fun acceptNicks(uuidToName: Map<String, String>, nicks: Map<String, String>) {
        if (!fishmod.utils.config.values.FishSettings.remoteNicksEnabled) {
            version++
            styledByName.clear()
            return
        }
        val now = System.currentTimeMillis()
        var newlyResolved = false
        for ((uuid, name) in uuidToName) {
            val raw = nicks[uuid]?.takeUnless { isHidden(name) }
            if (raw != null && raw.isNotEmpty()) {
                val styled = FishDiag.guard("RemoteNicks.2", "remote nick parse failed for $name") { NickState.parse(ProfanityFilter.censorIncoming(raw)) } ?: continue
                val prev = styledByName.put(name, styled)
                version++
                negativeCache.remove(name)
                if (prev == null) newlyResolved = true
            } else {
                styledByName.remove(name)
                version++
                negativeCache[name] = now + NEGATIVE_TTL_MS
            }
        }
        if (newlyResolved) ChatNickRefresher.requestRefresh()
    }

    @JvmStatic
    fun ensureKnownFromChat(text: String?) {
        if (text == null || text.isEmpty()) return
        if (!fishmod.utils.config.values.FishSettings.remoteNicksEnabled) return
        if (text.trimStart().startsWith("[NPC]")) return
        val m = IGN_PAT.matcher(TextStrip.plain(text))
        val now = System.currentTimeMillis()
        if (negativeCache.size > 1024) negativeCache.values.removeIf { it <= now }
        var triggered = 0
        val seenThisLine = HashSet<String>()
        while (m.find() && triggered < 4) {
            val name = m.group(1)
            if (!seenThisLine.add(name)) continue
            if (!hasLetter(name)) continue
            if (styledByName.containsKey(name)) continue
            val neg = negativeCache[name]
            if (neg != null && neg > now) continue
            if (inFlight.size >= MAX_IN_FLIGHT) break
            if (!inFlight.add(name)) continue
            triggered++
            lookupAndCache(name)
        }
    }

    @JvmStatic
    fun ensureKnown(name: String?) {
        if (name.isNullOrEmpty() || !fishmod.utils.config.values.FishSettings.remoteNicksEnabled) return
        if (styledByName.containsKey(name) || !hasLetter(name) || name.length !in 3..16) return
        val neg = negativeCache[name]
        if (neg != null && neg > System.currentTimeMillis()) return
        if (inFlight.size >= MAX_IN_FLIGHT || !inFlight.add(name)) return
        lookupAndCache(name)
    }

    @JvmStatic
    fun styledFor(name: String): Component? {
        if (!fishmod.utils.config.values.FishSettings.remoteNicksEnabled) return null
        ensureKnown(name)
        if (NickState.isActive() && name == NickState.realName()) return null
        return styledByName[name]
    }

    @JvmStatic
    fun plainFor(name: String): String = styledFor(name)?.string?.takeIf { it.isNotBlank() } ?: name

    private fun hasLetter(s: String): Boolean {
        for (i in s.indices) if (Character.isLetter(s[i])) return true
        return false
    }

    private fun lookupAndCache(name: String) {
        val cachedUuid = HypixelApi.getCachedUuid(name)
        if (cachedUuid != null) {
            fetchOne(name, cachedUuid)
            return
        }
        HypixelApi.resolveUuidAsync(name) { uuid ->
            if (uuid != null) fetchOne(name, uuid) else markNotFound(name)
        }
    }

    private fun fetchOne(name: String, uuid: String) {
        fishmod.utils.FishProxy.fetchNicks(setOf(uuid)) { nicks ->
            inFlight.remove(name)
            val raw = nicks[uuid]?.takeUnless { isHidden(name) }
            if (raw != null && raw.isNotEmpty()) {
                val styled = FishDiag.guard("RemoteNicks.3", "remote nick parse failed for $name") { NickState.parse(ProfanityFilter.censorIncoming(raw)) } ?: return@fetchNicks
                val prev = styledByName.put(name, styled)
                version++
                negativeCache.remove(name)
                if (prev == null) ChatNickRefresher.requestRefresh()
            } else {
                negativeCache[name] = System.currentTimeMillis() + NEGATIVE_TTL_MS
            }
        }
    }

    private fun markNotFound(name: String) {
        inFlight.remove(name)
        negativeCache[name] = System.currentTimeMillis() + NEGATIVE_TTL_MS
    }

    @JvmStatic
    fun apply(text: Component?): Component? {
        if (text == null) return text
        if (!fishmod.utils.config.values.FishSettings.remoteNicksEnabled) return text
        ensureKnownFromChat(text.string)
        return applyResolvedOnly(text)
    }

    @JvmStatic
    fun applyResolvedOnly(text: Component?): Component? {
        if (text == null) return text
        if (!fishmod.utils.config.values.FishSettings.remoteNicksEnabled || styledByName.isEmpty()) return text
        val s = text.string
        if (s.length < 3) return text
        if (s.trimStart().startsWith("[NPC]")) return text
        val own = if (NickState.isActive()) NickState.realName() else null
        val ver = version
        val slot = System.identityHashCode(text) and 63
        val hit = memo[slot]
        if (hit != null && hit.input === text && hit.ver == ver && hit.own == own && hit.str == s) return hit.out
        val result = rewrite(text, s, own)
        memo[slot] = Memo(text, ver, s, own, result)
        return result
    }

    private fun rewrite(text: Component, s0: String, own: String?): Component {
        var s = s0
        var out = text
        val hits = LinkedHashSet<String>()
        val m = IGN_PAT.matcher(if (s.indexOf('§') >= 0) TextStrip.plain(s) else s)
        while (m.find()) { val n = m.group(1); if (styledByName.containsKey(n)) hits += n }
        if (hits.isEmpty()) return text
        for (k in hits) {
            val v = styledByName[k] ?: continue
            if (k == own) continue
            if (s.contains(k)) {
                val replaced = NameRewriter.replaceName(out, k, v) ?: continue
                out = replaced
                s = replaced.string
            }
        }
        return out
    }
}
