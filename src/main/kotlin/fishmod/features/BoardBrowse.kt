package fishmod.features

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fishmod.utils.Http
import net.minecraft.client.Minecraft
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

object BoardBrowse {

    private const val BASE = "https://fishmod.dev/dashboard/api"

    class Card(val id: Int, val title: String, val description: String, val tag: String, val status: String, var votes: Int, var voted: Boolean) {
        val bug get() = tag.equals("Bug", ignoreCase = true)
    }

    @Volatile var cards: List<Card> = emptyList()
    @Volatile var status = ""
    @Volatile var loading = false
    private var loadedAt = 0L

    private fun req(path: String) = HttpRequest.newBuilder(URI.create(BASE + path))
        .timeout(Duration.ofSeconds(15))
        .header("user-agent", "FishModDungeons")

    class Release(val id: Int, val version: String, val notes: String, val publishedAt: Long)

    @Volatile var releases: List<Release> = emptyList()
    val releaseItems = java.util.concurrent.ConcurrentHashMap<Int, List<Card>>()
    private val releaseLoading = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    private fun get(path: String, done: (JsonObject?) -> Unit) {
        Http.CLIENT.sendAsync(req(path).GET().build(), HttpResponse.BodyHandlers.ofString()).whenComplete { r, e ->
            val o = try { if (e == null && r.statusCode() in 200..299) JsonParser.parseString(r.body()).asJsonObject else null } catch (_: Throwable) { null }
            Minecraft.getInstance().execute { done(o) }
        }
    }

    fun loadRelease(id: Int) {
        if (releaseItems.containsKey(id) || !releaseLoading.add(id)) return
        get("/release?id=$id") { o ->
            releaseLoading.remove(id)
            val items = o?.getAsJsonArray("items")?.mapNotNull { parse(it.asJsonObject) }
            if (items != null) releaseItems[id] = items.sortedBy { it.bug } else status = "Couldn't load that release"
        }
    }

    fun load(force: Boolean = false) {
        if (loading || (!force && System.currentTimeMillis() - loadedAt < 60_000)) return
        get("/releases") { o ->
            val list = try { o?.getAsJsonArray("releases")?.map { val r = it.asJsonObject; Release(r["id"].asInt, str(r, "version"), str(r, "notes"), r["published_at"]?.asLong ?: 0L) } } catch (_: Throwable) { null }
            if (list != null) releases = list
        }
        loading = true
        status = "Loading…"
        Http.CLIENT.sendAsync(req("/roadmap").GET().build(), HttpResponse.BodyHandlers.ofString()).whenComplete { r, e ->
            val parsed = try {
                if (e != null || r.statusCode() !in 200..299) null
                else JsonParser.parseString(r.body()).asJsonObject.getAsJsonArray("items").mapNotNull { parse(it.asJsonObject) }
                    .filter { it.status != "done" }
                    .sortedWith(compareBy<Card> { it.bug }.thenBy { if (it.status == "testing") 0 else if (it.status == "in_progress") 1 else 2 }.thenByDescending { it.votes })
            } catch (_: Throwable) { null }
            Minecraft.getInstance().execute {
                loading = false
                if (parsed == null) status = "Couldn't load the board"
                else { cards = parsed; status = ""; loadedAt = System.currentTimeMillis() }
            }
        }
    }

    private fun parse(o: JsonObject): Card? = try {
        Card(o["id"].asInt, o["title"]?.asString ?: "", str(o, "description"), str(o, "tag"), str(o, "status"),
            o["votes"]?.asInt ?: 0, o["voted"]?.asBoolean == true)
    } catch (_: Throwable) { null }

    private fun str(o: JsonObject, k: String): String = o[k]?.takeIf { !it.isJsonNull }?.asString ?: ""

    fun vote(c: Card) {
        if (c.bug) return
        val body = JsonObject().apply { addProperty("id", c.id) }.toString()
        val r = req("/roadmap-vote").header("content-type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build()
        Http.CLIENT.sendAsync(r, HttpResponse.BodyHandlers.ofString()).whenComplete { resp, e ->
            val o = try { if (e == null) JsonParser.parseString(resp.body()).asJsonObject else null } catch (_: Throwable) { null }
            Minecraft.getInstance().execute {
                if (o?.get("success")?.asBoolean == true) { c.voted = o["voted"].asBoolean; c.votes = o["votes"].asInt }
                else status = "Vote failed: " + (o?.get("cause")?.asString ?: "couldn't reach the board")
            }
        }
    }
}
