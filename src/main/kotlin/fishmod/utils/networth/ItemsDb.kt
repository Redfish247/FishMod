package fishmod.utils.networth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fishmod.utils.TextStrip
import fishmod.utils.debug.FishDiag
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

object ItemsDb {

    private const val ITEMS_URL = "https://api.hypixel.net/v2/resources/skyblock/items"
    private const val REFRESH_MS = 12L * 60 * 60 * 1000L
    private const val RETRY_MS = 5L * 60 * 1000L
    @Volatile private var retryAfter = 0L

    private val HTTP: HttpClient = fishmod.utils.Http.CLIENT

    @Volatile private var items: Map<String, JsonObject> = emptyMap()
    @Volatile private var nameToId: Map<String, String> = emptyMap()
    @Volatile private var npcSellPrice: Map<String, Double> = emptyMap()
    @Volatile private var loadedAt: Long = 0
    @Volatile private var loadedFromDisk = false
    private val fetching = java.util.concurrent.atomic.AtomicBoolean(false)

    @JvmStatic
    fun get(id: String?): JsonObject? {
        if (id == null) return null
        return items[id]
    }

    @JvmStatic
    fun allItems(): Collection<JsonObject> = items.values

    @JvmStatic
    fun initAsync() = ensureLoaded()

    @JvmStatic
    fun isLoaded(): Boolean = items.isNotEmpty()

    @JvmStatic
    fun idFor(name: String?): String? {
        if (name == null) return null
        return nameToId[name] ?: if (name.contains("Raw Cod")) nameToId[name.replace("Raw Cod", "Raw Fish")] else null
    }

    @JvmStatic
    fun names(): Collection<String> = nameToId.keys

    @JvmStatic
    fun npcSellPriceFor(id: String?): Double {
        if (id == null) return 0.0
        return npcSellPrice[id] ?: 0.0
    }

    @JvmStatic
    fun npcSellPriceMap(): Map<String, Double> = npcSellPrice

    private fun stale(): Boolean = items.isEmpty() || (System.currentTimeMillis() - loadedAt) > REFRESH_MS

    @JvmStatic
    fun ensureLoaded() {
        if ((!loadedFromDisk || stale()) && System.currentTimeMillis() >= retryAfter && fetching.compareAndSet(false, true)) {
            try {
                Thread(ItemsDb::loadAndRefresh, "FishMod-ItemsDb").apply { isDaemon = true }.start()
            } catch (e: Throwable) {
                fetching.set(false)
                fishmod.utils.debug.FishDebug.LOGGER.warn("[ItemsDb] failed to start fetch thread: {}", e.toString())
                FishDiag.fail("ItemsDb.1", "start items fetch thread", e)
            }
        }
    }

    private fun loadAndRefresh() {
        try {
            if (!loadedFromDisk) {
                loadedFromDisk = true
                try {
                    loadFromDisk()
                } catch (e: Exception) {
                    fishmod.utils.debug.FishDebug.LOGGER.warn("[ItemsDb] loadFromDisk failed: {}", e.toString())
                    FishDiag.fail("ItemsDb.2", "load cached items.json", e)
                }
            }
            if (stale()) {
                fetch()
                if (stale()) retryAfter = System.currentTimeMillis() + RETRY_MS
            }
        } catch (t: Throwable) {
            FishDiag.fail("ItemsDb.3", "items db load/refresh thread", t)
        } finally {
            fetching.set(false)
        }
    }

    private fun file(): Path {
        val dir = Minecraft.getInstance().gameDirectory.toPath().resolve("fishmod-networth")
        return dir.resolve("items.json")
    }

    @Throws(Exception::class)
    private fun loadFromDisk() {
        val f = file()
        if (!Files.exists(f)) return
        val json = Files.readString(f, StandardCharsets.UTF_8)
        if (!FishDiag.check(json.isNotBlank(), "ItemsDb.4") { "cached items.json is empty ($f)" }) return
        val parsed = JsonParser.parseString(json)
        if (!FishDiag.check(parsed.isJsonObject, "ItemsDb.5") { "cached items.json root not an object" }) return
        index(parsed.asJsonObject)
        loadedAt = Files.getLastModifiedTime(f).toMillis()
    }

    private fun fetch() {
        try {
            val req = HttpRequest.newBuilder()
                .uri(URI.create(ITEMS_URL))
                .header("User-Agent", "FishMod")
                .timeout(Duration.ofSeconds(20)).GET().build()
            val r = HTTP.send(req, HttpResponse.BodyHandlers.ofString())
            if (r.statusCode() == 200) {
                val parsed = JsonParser.parseString(r.body())
                if (!FishDiag.check(parsed.isJsonObject, "ItemsDb.6") { "items API root not an object: ${r.body().take(120)}" }) return
                val root = parsed.asJsonObject
                FishDiag.check(!root.has("success") || root.get("success").let { it.isJsonPrimitive && it.asBoolean }, "ItemsDb.7") { "items API success=false cause=${root.get("cause")}" }
                index(root)
                loadedAt = System.currentTimeMillis()
                try {
                    val f = file()
                    Files.createDirectories(f.parent)
                    Files.writeString(f, r.body(), StandardCharsets.UTF_8)
                } catch (ignored: Exception) {
                    FishDiag.fail("ItemsDb.8", "write items.json cache", ignored)
                }
            } else {
                fishmod.utils.debug.FishDebug.LOGGER.warn("[ItemsDb] items API HTTP {}", r.statusCode())
            }
        } catch (e: Exception) {
            fishmod.utils.debug.FishDebug.LOGGER.warn("[ItemsDb] fetch: {}", e.toString())
            if (e !is java.io.IOException) FishDiag.fail("ItemsDb.10", "fetch items API", e)
        }
    }

    private fun index(root: JsonObject?) {
        if (!FishDiag.check(root != null && root.has("items") && root.get("items").isJsonArray, "ItemsDb.11") { "items JSON missing 'items' array keys=${root?.keySet()?.take(8)}" }) return
        if (root == null) return
        val next = HashMap<String, JsonObject>()
        val nextNames = HashMap<String, String>()
        val nextNpc = HashMap<String, Double>()
        for (el: JsonElement in root.getAsJsonArray("items")) {
            if (!el.isJsonObject) continue
            val o = el.asJsonObject
            if (o.has("id") && o.get("id").isJsonPrimitive) {
                val id = o.get("id").asString
                next[id] = o
                if (o.has("name") && o.get("name").isJsonPrimitive) {
                    val name = TextStrip.plain(o.get("name").asString).trim()
                    if (name.isNotEmpty()) nextNames[name] = id
                }
                if (o.has("npc_sell_price")) {
                    try {
                        nextNpc[id] = o.get("npc_sell_price").asDouble
                    } catch (ignored: Exception) {
                        FishDiag.fail("ItemsDb.12", "bad npc_sell_price for $id: ${o.get("npc_sell_price")}", ignored)
                    }
                }
            }
        }
        FishDiag.check(next.isNotEmpty(), "ItemsDb.13") { "items JSON had array but 0 usable items" }
        if (next.isNotEmpty()) {
            items = next
            nameToId = nextNames
            npcSellPrice = nextNpc
            fishmod.utils.debug.FishDebug.LOGGER.info("[ItemsDb] indexed {} items ({} names, {} with NPC sell price)", next.size, nextNames.size, nextNpc.size)
            FishDiag.guard("ItemsDb.14", "apply croesus price mode after items index") { fishmod.features.dungeon.trackers.CroesusPrices.applyPriceMode() }
        }
    }
}
