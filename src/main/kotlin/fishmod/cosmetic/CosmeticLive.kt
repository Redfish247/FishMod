package fishmod.cosmetic

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fishmod.utils.FishUtil
import fishmod.utils.debug.FishDiag
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.net.URI
import java.net.http.WebSocket
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object CosmeticLive {
    private const val URL = "wss://fishmod.dev/live"
    private const val PING_MS = 30_000L
    private const val DEAD_MS = 75_000L
    private const val MIN_BACKOFF_MS = 5_000L
    private const val MAX_BACKOFF_MS = 5 * 60_000L

    class Slice(
        val nicks: Map<String, String>, val items: Map<String, String>, val scales: Map<String, String>,
        val badges: Map<String, String>, val blocked: Set<String>, val cleared: Map<String, Long>, val capes: Map<String, String>,
    )

    @Volatile var ready = false; private set
    @Volatile var rev = 0L; private set
    @Volatile var socketGen = 0; private set

    private val nicks = ConcurrentHashMap<String, String>()
    private val items = ConcurrentHashMap<String, String>()
    private val scales = ConcurrentHashMap<String, String>()
    private val capes = ConcurrentHashMap<String, String>()
    private val badges = ConcurrentHashMap<String, String>()
    private val cleared = ConcurrentHashMap<String, Long>()
    @Volatile private var blocked: Set<String> = emptySet()
    private val seenMsgs = LinkedHashSet<Long>()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var connecting = false
    @Volatile private var retryAt = 0L
    @Volatile private var backoff = MIN_BACKOFF_MS
    @Volatile private var lastPing = 0L
    @Volatile private var lastRx = 0L

    @JvmStatic
    fun init() {
        ClientTickEvents.END_CLIENT_TICK.register { mc -> FishDiag.guard("CosmeticLive.1", "live cosmetics tick failed") { tick(mc) } }
        ClientPlayConnectionEvents.DISCONNECT.register { _, _ -> close() }
        ClientLifecycleEvents.CLIENT_STOPPING.register { shutdown() }
    }

    /**
     * Game is closing: tell the worker so it announces the leave straight away ("bye"), then close the socket
     * cleanly. A killed socket otherwise lingers server-side until it times out. Not used for world/server
     * changes (those reconnect, and the worker waits a short grace before announcing a leave).
     */
    @JvmStatic
    fun shutdown() {
        val s = ws ?: return
        ws = null
        ready = false
        try { s.sendText("{\"t\":\"bye\"}", true).orTimeout(800, TimeUnit.MILLISECONDS).join() } catch (_: Throwable) {}
        try { s.sendClose(WebSocket.NORMAL_CLOSURE, "bye").orTimeout(800, TimeUnit.MILLISECONDS).join() } catch (_: Throwable) { try { s.abort() } catch (_: Throwable) {} }
    }

    private fun wanted(): Boolean =
        FishSettings.remoteNicksEnabled || FishSettings.remoteItemsEnabled || FishSettings.playerSizeShared || FishSettings.badgesEnabled ||
            FishSettings.fishChatEnabled || fishmod.features.party.finder.Finder.wantsLive()

    @Synchronized
    fun sendText(text: String): Boolean {
        val s = ws ?: return false
        return try { s.sendText(text, true); true } catch (_: Exception) { false }
    }

    private fun tick(mc: Minecraft) {
        val player = mc.player
        if (mc.connection == null || player == null || !wanted()) { if (ws != null) close(); return }
        val now = System.currentTimeMillis()
        val socket = ws
        if (socket != null) {
            if (now - lastRx > DEAD_MS) {
                fishmod.utils.debug.FishDebug.LOGGER.info("[CosmeticLive] live socket silent {}s, reconnecting", (now - lastRx) / 1000)
                ws = null
                try { socket.abort() } catch (_: Exception) {}
                failed()
                backoff = MIN_BACKOFF_MS
                retryAt = now + 1_000L
                return
            }
            if (now - lastPing >= PING_MS) { lastPing = now; sendText("ping") }
            return
        }
        if (connecting || now < retryAt) return
        connecting = true
        fishmod.utils.FishProxy.auth().thenCompose {
            val b = fishmod.utils.Http.CLIENT.newWebSocketBuilder()
            fishmod.utils.FishProxy.eachHeader { k, v -> b.header(k, v) }
            b.buildAsync(URI.create(URL), Listener())
        }.whenComplete { s, t ->
                connecting = false
                if (t != null || s == null) { failed(); return@whenComplete }
                ws = s
                socketGen++
                lastPing = System.currentTimeMillis()
                lastRx = lastPing
                backoff = MIN_BACKOFF_MS
            }
    }

    private fun failed() {
        ws = null
        ready = false
        retryAt = System.currentTimeMillis() + backoff
        backoff = minOf(backoff * 2, MAX_BACKOFF_MS)
    }

    private fun close() {
        val s = ws
        ws = null
        ready = false
        backoff = MIN_BACKOFF_MS
        retryAt = 0L
        try { s?.sendClose(WebSocket.NORMAL_CLOSURE, "bye") } catch (_: Exception) {}
    }

    fun slice(uuids: Set<String>): Slice? {
        if (!ready) return null
        fun <V> pick(m: Map<String, V>) = HashMap<String, V>().also { out -> for (u in uuids) m[u]?.let { out[u] = it } }
        val b = blocked
        return Slice(pick(nicks), pick(items), pick(scales), pick(badges), uuids.filterTo(HashSet()) { it in b }, pick(cleared), pick(capes))
    }

    private fun accept(text: String) {
        if (text == "pong") return
        val root = JsonParser.parseString(text).takeIf { it.isJsonObject }?.asJsonObject ?: return
        val type = root.get("t")?.asString
        if (type == "msg") { dashboardMessage(root); return }
        if (type == "chat") { FishChat.receive(root); return }
        if (type == "drop") { FishChat.receiveDrop(root); return }
        if (type != null && type.startsWith("finder.")) { fishmod.features.party.finder.Finder.receive(root); return }
        val full = type == "snap"
        if (full) { ready = false; nicks.clear(); items.clear(); scales.clear(); capes.clear(); badges.clear(); cleared.clear() }
        mergeStrings(root, "nicks", nicks)
        mergeStrings(root, "items", items)
        mergeStrings(root, "scales", scales)
        mergeStrings(root, "capes", capes)
        mergeStrings(root, "badges", badges)
        root.get("cleared")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (k, v) -> if (v.isJsonNull) cleared.remove(k) else cleared[k] = v.asLong }
        root.get("blocked")?.takeIf { it.isJsonArray }?.asJsonArray?.let { arr -> blocked = arr.mapTo(HashSet()) { it.asString } }
        if (full) ready = true
        rev++
    }

    private fun dashboardMessage(root: JsonObject) {
        val id = root.get("id")?.takeIf { !it.isJsonNull }?.asLong ?: return
        val text = root.get("text")?.takeIf { !it.isJsonNull }?.asString?.take(256)?.takeIf { it.isNotBlank() } ?: return
        val from = root.get("from")?.takeIf { !it.isJsonNull }?.asString?.take(32)?.takeIf { it.isNotBlank() } ?: "FishMod"
        synchronized(seenMsgs) {
            if (!seenMsgs.add(id)) return
            if (seenMsgs.size > 200) seenMsgs.remove(seenMsgs.first())
        }
        Minecraft.getInstance().execute {
            FishUtil.addChatMessage(
                Component.literal("[FishMod] ").withStyle(ChatFormatting.AQUA)
                    .append(Component.literal("$from: ").withStyle(ChatFormatting.GOLD))
                    .append(Component.literal(text).withStyle(ChatFormatting.WHITE))
            )
            FishUtil.sendSound2D(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f)
        }
    }

    private fun mergeStrings(root: JsonObject, key: String, into: MutableMap<String, String>) {
        root.get(key)?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (k, v) -> if (v.isJsonNull) into.remove(k) else into[k] = v.asString }
    }

    private class Listener : WebSocket.Listener {
        private val buf = StringBuilder()

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            lastRx = System.currentTimeMillis()
            buf.append(data)
            if (last) {
                val text = buf.toString()
                buf.setLength(0)
                FishDiag.guard("CosmeticLive.2", "live cosmetics message failed (${text.length} chars)") { accept(text) }
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            if (ws === webSocket) failed()
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            if (ws === webSocket || ws == null) failed()
        }
    }
}
