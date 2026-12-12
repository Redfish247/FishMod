package fishmod.utils

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fishmod.utils.debug.FishDebug
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

object MayorApi {

    private const val URL = "https://api.hypixel.net/v2/resources/skyblock/election"
    private const val CACHE_MS = 10 * 60 * 1000L
    private const val FAIL_CACHE_MS = 60 * 1000L
    private const val MAX_BACKOFF_MS = 30 * 60 * 1000L
    private const val SWITCH_CACHE_MS = 60 * 1000L
    private const val SWITCH_WINDOW_MS = 15 * 60 * 1000L
    private const val SB_EPOCH_MS = 1560275700_000L
    private const val YEAR_MS = 1200_000L * 372
    private const val ELECTION_OFFSET_MS = 1200_000L * 88
    private val HTTP: HttpClient = fishmod.utils.Http.CLIENT

    @Volatile
    private var paulDungeonBonus = false
    @Volatile
    private var dianaRitual = false
    @Volatile
    private var mayorLine: String? = null
    @Volatile
    private var mayorName: String? = null
    @Volatile
    private var mayorPerks: List<String> = emptyList()
    @Volatile
    private var ministerName: String? = null
    @Volatile
    private var ministerPerk: String? = null
    @Volatile
    private var lastFetch = 0L
    @Volatile
    private var fetching = false
    @Volatile
    private var retryAt = 0L
    @Volatile
    private var failures = 0
    @Volatile
    private var httpErrorReported = false

    private fun backoff() {
        failures = (failures + 1).coerceAtMost(6)
        retryAt = System.currentTimeMillis() + (FAIL_CACHE_MS shl (failures - 1)).coerceAtMost(MAX_BACKOFF_MS)
    }

    private fun lastSwitchMs(now: Long): Long {
        val t = now - SB_EPOCH_MS - ELECTION_OFFSET_MS
        return SB_EPOCH_MS + ELECTION_OFFSET_MS + Math.floorDiv(t, YEAR_MS) * YEAR_MS
    }

    private fun stale(): Boolean {
        val now = System.currentTimeMillis()
        if (now < retryAt) return false
        val sw = lastSwitchMs(now)
        if (lastFetch < sw) return true
        val ttl = if (now - sw < SWITCH_WINDOW_MS) SWITCH_CACHE_MS else CACHE_MS
        return now - lastFetch > ttl
    }

    private fun refreshIfStale() { if (stale()) refresh() }

    @JvmStatic
    fun init() {
        ClientPlayConnectionEvents.JOIN.register { _, _, _ -> refreshIfStale() }
    }

    @JvmStatic
    fun isPaulDungeonBonusActive(): Boolean {
        refreshIfStale()
        return paulDungeonBonus
    }

    @JvmStatic
    fun isDianaRitualActive(): Boolean {
        refreshIfStale()
        return dianaRitual
    }

    @JvmStatic
    fun mayorLine(): String? {
        refreshIfStale()
        return mayorLine
    }

    @JvmStatic
    fun refresh() {
        if (fetching) return
        fetching = true
        val req = HttpRequest.newBuilder()
            .uri(URI.create(URL))
            .header("User-Agent", "FishMod")
            .header("Accept", "application/json")
            .GET()
            .timeout(Duration.ofSeconds(8))
            .build()
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept { resp ->
            try {
                val code = resp.statusCode()
                if (code !in 200..299) {
                    val snippet = resp.body().orEmpty().take(80).replace(Regex("\\s+"), " ")
                    FishDebug.LOGGER.warn("MayorApi: HTTP {} - {}", code, snippet)
                    if (!httpErrorReported && code != 403 && code != 429 && code < 500) {
                        httpErrorReported = true
                        FishDiag.fail("MayorApi.1", "election API returned HTTP $code: $snippet")
                    }
                    backoff()
                    return@thenAccept
                }
                val root = JsonParser.parseString(resp.body()).asJsonObject
                paulDungeonBonus = parsePaul(root)
                dianaRitual = hasPerk(root, "diana", "mythological ritual")
                mayorLine = parseMayorLine(root)
                parseMayorDetail(root)
                lastFetch = System.currentTimeMillis()
                failures = 0
                retryAt = 0L
            } catch (e: Exception) {
                FishDiag.fail("MayorApi.2", "election response parse failed", e)
                FishDebug.LOGGER.warn("MayorApi: parse failed - {}", e.message)
                backoff()
            } finally {
                fetching = false
            }
        }.exceptionally { e ->
            FishDiag.fail("MayorApi.3", "election request failed", e)
            FishDebug.LOGGER.warn("MayorApi: fetch failed - {}", e.message)
            backoff()
            fetching = false
            null
        }
    }

    @JvmStatic
    fun mayorName(): String? { refreshIfStale(); return mayorName }

    @JvmStatic
    fun mayorPerks(): List<String> { refreshIfStale(); return mayorPerks }
    fun ministerName(): String? { refreshIfStale(); return ministerName }
    fun ministerPerk(): String? = ministerPerk

    @JvmStatic
    fun termMsLeft(): Long { val now = System.currentTimeMillis(); return lastSwitchMs(now) + YEAR_MS - now }

    private fun parseMayorDetail(root: JsonObject) {
        val mayor = root.get("mayor")?.takeIf { it.isJsonObject }?.asJsonObject
        mayorName = mayor?.get("name")?.takeIf { it.isJsonPrimitive }?.asString
        mayorPerks = runCatching { mayor?.getAsJsonArray("perks")?.mapNotNull { it.asJsonObject.get("name")?.asString } }.getOrNull() ?: emptyList()
        val minister = mayor?.get("minister")?.takeIf { it.isJsonObject }?.asJsonObject
        ministerName = minister?.get("name")?.takeIf { it.isJsonPrimitive }?.asString
        ministerPerk = minister?.get("perk")?.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.asString
    }

    private fun parseMayorLine(root: JsonObject): String? {
        val mayor = root.get("mayor")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val name = (mayor.get("name") ?: mayor.get("key"))?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
            ?.replaceFirstChar { it.uppercaseChar() } ?: return null
        val perk = runCatching { mayor.getAsJsonArray("perks")?.firstOrNull()?.asJsonObject?.get("name")?.asString }.getOrNull()
        return if (perk != null) "§7Mayor: §e$name §7($perk)" else "§7Mayor: §e$name"
    }

    private fun parsePaul(root: JsonObject): Boolean {
        val mayor = root.get("mayor")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        if ("paul".equals(mayor.get("key")?.asString, ignoreCase = true) && hasEzpz(mayor.get("perks")?.takeIf { it.isJsonArray }?.asJsonArray)) {
            return true
        }
        val minister = mayor.get("minister")?.takeIf { it.isJsonObject }?.asJsonObject
        if (minister != null) {
            if ("paul".equals(minister.get("key")?.asString, ignoreCase = true)) {
                val perkName = minister.get("perk")?.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.asString?.lowercase() ?: return false
                return perkName.contains("ezpz")
            }
        }
        return false
    }

    private fun hasPerk(root: JsonObject, key: String, perk: String): Boolean {
        val mayor = root.get("mayor")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        if (key.equals(mayor.get("key")?.asString, ignoreCase = true)) {
            val perks = mayor.get("perks")?.takeIf { it.isJsonArray }?.asJsonArray ?: return false
            return perks.any { runCatching { it.asJsonObject.get("name").asString }.getOrNull()?.lowercase()?.contains(perk) == true }
        }
        val minister = mayor.get("minister")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        if (!key.equals(minister.get("key")?.asString, ignoreCase = true)) return false
        return minister.get("perk")?.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.asString?.lowercase()?.contains(perk) == true
    }

    private fun hasEzpz(perks: com.google.gson.JsonArray?): Boolean {
        if (perks == null) return false
        for (p in perks) {
            val n = runCatching { p.asJsonObject.get("name").asString }
                .onFailure { FishDiag.fail("MayorApi.4", "mayor perk without name: $p", it) }.getOrNull() ?: continue
            if (n.lowercase().contains("ezpz")) return true
        }
        return false
    }
}
