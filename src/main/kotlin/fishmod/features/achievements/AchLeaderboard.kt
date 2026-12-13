package fishmod.features.achievements

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.blaze3d.vertex.PoseStack
import fishmod.utils.FishMsg
import fishmod.utils.Http
import fishmod.utils.SkyblockLocation
import fishmod.utils.config.FishConfig
import fishmod.utils.debug.FishDiag
import fishmod.utils.rendering.FishDraw
import fishmod.utils.rendering.RenderHooks
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.Vec3
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

object AchLeaderboard {

    class Entry(val name: String, val points: Int, val secrets: Int)
    class Me(val points: Int, val secrets: Int, val pointsRank: Int, val secretsRank: Int)

    private const val BASE = "https://fishmod.dev/api/achievements"
    private const val SUBMIT_GAP_MS = 3 * 60_000L
    private const val FETCH_GAP_MS = 2 * 60_000L
    private const val FETCH_RETRY_MS = 30_000L
    private const val RANGE = 48.0
    private const val LINE_H = 0.25
    private val SECRET_TOTAL: Int by lazy { AchRegistry.ALL.count { it.section == "Secret Achievements" } }
    private val MAX_POINTS: Int by lazy { AchRegistry.ALL.sumOf { it.points } }

    @Volatile var points: List<Entry> = emptyList(); private set
    @Volatile var secrets: List<Entry> = emptyList(); private set
    @Volatile var me: Me? = null; private set
    @Volatile var generatedAt = 0L; private set
    @Volatile var offline = false; private set
    @Volatile var loaded = false; private set

    @Volatile private var fetching = false
    @Volatile private var submitting = false
    @Volatile private var lastFetch = 0L
    @Volatile private var lastSubmit = 0L
    @Volatile private var lastSubmittedKey = ""
    @Volatile private var wantedAt = 0L
    @Volatile private var fullAt = 0L
    @Volatile private var loadedLimit = 0
    @Volatile var total = 0; private set
    private var registered = false

    private var secretData: Any? = null
    private var secretSize = -1
    private var secretCache = 0

    fun secretCount(): Int {
        val n = AchStore.data.unlocked.size
        if (n != secretSize || AchStore.data !== secretData) {
            secretData = AchStore.data; secretSize = n
            secretCache = AchRegistry.ALL.count { it.section == "Secret Achievements" && AchEngine.unlocked(it) }
        }
        return secretCache
    }

    private fun key(): String = "${AchEngine.points()}/${secretCount()}/${AchStore.data.unlocked.size}"

    fun want() { wantedAt = System.currentTimeMillis() }

    fun wantFull() { fullAt = System.currentTimeMillis(); wantedAt = fullAt }

    private fun limit(): Int = if (System.currentTimeMillis() - fullAt < 3000) 200 else 10

    fun init() {
        if (registered) return
        registered = true
        RenderHooks.NO_DEPTH_LINE.register { ctx, m, _ ->
            if (!AchSettings.achEnabled || !AchSettings.achLbEnabled) return@register
            FishDiag.guard("AchLeaderboard.1", "board render") { renderBoard(ctx, m) }
        }
    }

    private var lastKeyCheck = 0L

    fun onTick(mc: Minecraft) {
        if (mc.player == null) return
        val now = System.currentTimeMillis()
        if (!submitting && now - lastSubmit > SUBMIT_GAP_MS && now - lastKeyCheck > 1000L && SkyblockLocation.inSkyblock()) {
            lastKeyCheck = now
            if (key() != lastSubmittedKey && notBelowServer(now)) submit(false)
        }
        val gap = if (offline) FETCH_RETRY_MS else FETCH_GAP_MS
        if (!fetching && now - wantedAt < 3000 && (now - lastFetch > gap || (limit() > loadedLimit && now - lastFetch > 3000))) fetch()
    }

    @Volatile private var meFor = ""
    private var warnedFor = ""

    private fun notBelowServer(now: Long): Boolean {
        val u = uuid()
        if (!AchStore.ownedBy(u)) return false
        if (meFor != u) { if (!fetching && now - lastFetch > FETCH_RETRY_MS) fetch(); return false }
        val m = me ?: return true
        val p = AchEngine.points(); val s = secretCount()
        if (p >= m.points && s >= m.secrets) return true
        if (warnedFor != u) {
            warnedFor = u
            FishDiag.fail("AchLeaderboard.2", "local $p AP / $s secrets below leaderboard ${m.points} AP / ${m.secrets} secrets, auto-submit held")
            FishMsg.send("§eYour achievements here (§f%,d AP§e) are below your leaderboard score (§f%,d AP§e), so they were not sent. If you changed instance or PC, copy §fconfig/fishmod/achievements/$u.json §efrom the old one. Submit Score in the menu sends them anyway.".format(p, m.points))
        }
        return false
    }

    private fun uuid(): String = Minecraft.getInstance().player?.uuid?.toString()?.replace("-", "") ?: ""

    private fun req(path: String): HttpRequest.Builder =
        fishmod.utils.FishProxy.headers(HttpRequest.newBuilder().uri(URI.create(BASE + path)).timeout(Duration.ofSeconds(10)))

    fun submit(manual: Boolean) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        // Never submit progress loaded for another account (copied config folders)
        if (submitting || !AchStore.ownedBy(uuid())) return
        submitting = true
        lastSubmit = System.currentTimeMillis()
        val k = key()
        val body = JsonObject().apply {
            addProperty("uuid", uuid())
            addProperty("name", player.gameProfile.name)
            addProperty("points", AchEngine.points())
            addProperty("secrets", secretCount())
            addProperty("unlocked", AchStore.data.unlocked.size)
            addProperty("maxPoints", MAX_POINTS)
            addProperty("maxSecrets", SECRET_TOTAL)
        }
        fishmod.utils.FishProxy.auth().thenCompose {
            Http.CLIENT.sendAsync(req("/submit").header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString())
        }.thenAccept { resp ->
            submitting = false
            val ok = resp.statusCode() == 200
            if (ok) { lastSubmittedKey = k; lastFetch = 0L }
            if (manual) mc.execute {
                FishMsg.send(
                    if (ok) "§aLeaderboard score submitted. §7(${AchEngine.points()} AP, ${secretCount()} secrets)"
                    else if (resp.statusCode() == 429) "§7Score was already submitted recently."
                    else "§cLeaderboard submit failed (${resp.statusCode()})."
                )
            }
        }.exceptionally { _ ->
            submitting = false
            if (manual) mc.execute { FishMsg.send("§cLeaderboard offline.") }
            null
        }
    }

    fun fetch() {
        if (fetching) return
        fetching = true
        lastFetch = System.currentTimeMillis()
        val lim = limit()
        val u = uuid()
        val r = try { req("/leaderboard?limit=$lim&uuid=" + u).GET().build() } catch (t: Throwable) { fetching = false; offline = true; return }
        Http.CLIENT.sendAsync(r, HttpResponse.BodyHandlers.ofString()).thenAccept { resp ->
            try {
                val o = JsonParser.parseString(resp.body()).asJsonObject
                if (resp.statusCode() != 200 || !o.get("success").asBoolean) throw IllegalStateException("status ${resp.statusCode()}")
                points = parse(o, "points"); secrets = parse(o, "secrets")
                total = o.get("total")?.asInt ?: 0; loadedLimit = lim
                generatedAt = o.get("generatedAt")?.asLong ?: System.currentTimeMillis()
                me = o.get("me")?.takeIf { it.isJsonObject }?.asJsonObject?.let {
                    Me(it.get("points").asInt, it.get("secrets").asInt, it.get("pointsRank").asInt, it.get("secretsRank").asInt)
                }
                meFor = u
                offline = false; loaded = true
            } catch (t: Throwable) { offline = true }
            fetching = false
        }.exceptionally { _ -> offline = true; fetching = false; null }
    }

    private fun parse(o: JsonObject, k: String): List<Entry> = o.getAsJsonArray(k).mapNotNull {
        runCatching { val e = it.asJsonObject; Entry(e.get("name").asString, e.get("points").asInt, e.get("secrets").asInt) }.getOrNull()
    }

    fun ago(): String {
        if (generatedAt == 0L) return ""
        val m = ((System.currentTimeMillis() - generatedAt) / 60_000L).coerceAtLeast(0)
        return if (m < 1) "updated just now" else "updated ${m}m ago"
    }

    fun medal(rank: Int): String = when (rank) { 1 -> "§6"; 2 -> "§f"; 3 -> "§c"; else -> "§7" }

    fun value(e: Entry, secretList: Boolean): String = if (secretList) "${e.secrets}/${SECRET_TOTAL}" else "%,d AP".format(e.points)

    fun meLine(secretList: Boolean): String? {
        val m = me ?: return null
        val rank = if (secretList) m.secretsRank else m.pointsRank
        if (rank <= 10) return null
        val v = if (secretList) "${m.secrets}/${SECRET_TOTAL}" else "%,d AP".format(m.points)
        return "§a#$rank §fYou §e$v"
    }

    private fun lines(secretList: Boolean): List<String> {
        val list = (if (secretList) secrets else points).take(10)
        val out = ArrayList<String>()
        for (e in list) fishmod.cosmetic.RemoteNicks.ensureKnown(e.name)
        for ((i, e) in list.withIndex()) out.add("${medal(i + 1)}#${i + 1} §f${e.name} §e${value(e, secretList)}")
        meLine(secretList)?.let { out.add("§8..."); out.add(it) }
        return out
    }

    private fun areaOk(): Boolean {
        if (AchSettings.achLbVillageOnly && !(SkyblockLocation.getCurrentLocation() == SkyblockLocation.HUB)) return false
        val a = AchSettings.achLbArea
        return a.isEmpty() || a == "Any" || SkyblockLocation.getCurrentLocation().label == a
    }

    private fun renderBoard(ctx: LevelRenderContext, m: PoseStack) {
        val p = Minecraft.getInstance().player ?: return
        if (!areaOk()) return
        val eye = p.position()
        val sc = AchSettings.achLbScale.coerceIn(0.3, 5.0)
        val lh = LINE_H * sc
        val status = when {
            !loaded && offline -> "§cLeaderboard offline"
            !loaded -> "§7Loading..."
            offline -> "§c(offline) §8${ago()}"
            else -> "§8${ago()}"
        }
        val boards = listOf(
            Triple(Vec3(AchSettings.achPtsX, AchSettings.achPtsY, AchSettings.achPtsZ), "§b§lTop Achievement Points", false),
            Triple(Vec3(AchSettings.achSecX, AchSettings.achSecY, AchSettings.achSecZ), "§d§lTop Secret Hunters", true)
        )
        for ((base, title, secretList) in boards) {
            if (eye.distanceToSqr(base) > RANGE * RANGE) continue
            want()
            val yaw = Math.atan2(eye.x - base.x, eye.z - base.z).toFloat()
            val ls = lines(secretList)
            val rows = if (loaded) ls.size else 0
            var y = 0.8 + (rows + 2) * lh
            FishDraw.renderBoardText(m, Component.literal(title), base, yaw, 0.0, y, (sc * 1.1).toFloat())
            y -= lh * 1.4
            for (l in ls) { FishDraw.renderBoardText(m, fishmod.cosmetic.RemoteNicks.applyResolvedOnly(Component.literal(l)) ?: Component.literal(l), base, yaw, 0.0, y, sc.toFloat()); y -= lh }
            FishDraw.renderBoardText(m, Component.literal(status), base, yaw, 0.0, 0.8, (sc * 0.9).toFloat())
        }
    }

    fun here(secretList: Boolean) {
        val p = Minecraft.getInstance().player ?: return
        val x = Math.round(p.x * 100) / 100.0
        val y = Math.round(p.y * 100) / 100.0
        val z = Math.round(p.z * 100) / 100.0
        if (secretList) { AchSettings.achSecX = x; AchSettings.achSecY = y; AchSettings.achSecZ = z }
        else { AchSettings.achPtsX = x; AchSettings.achPtsY = y; AchSettings.achPtsZ = z }
        try { FishConfig.manager.save() } catch (t: Throwable) { FishDiag.fail("AchLeaderboard.2", "config save failed", t) }
        FishMsg.send("§a${if (secretList) "Secret Hunters" else "Points"} board moved to §f$x, $y, $z")
    }
}
