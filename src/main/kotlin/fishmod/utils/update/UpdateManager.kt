package fishmod.utils.update
import fishmod.compat.curScreen
import fishmod.compat.showScreen

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import fishmod.utils.FishConstants
import fishmod.utils.FishMsg
import fishmod.utils.SkyblockLocation
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.minecraft.network.chat.HoverEvent
import fishmod.utils.FishUtil
import fishmod.utils.debug.FishDebug
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object UpdateManager {

    private const val MOD_ID = "fishmod-dungeons"
    private const val CHECK_INTERVAL_MS = 10 * 60 * 1000L
    private const val FAILURE_BACKOFF_MS = 30 * 60 * 1000L
    private const val JOIN_SETTLE_TICKS = 100

    data class Release(
        val version: String = "",
        val tag: String = "",
        val name: String = "",
        val body: String = "",
        val htmlUrl: String = "",
        val publishedAt: String = "",
        val assetName: String = "",
        val assetUrl: String = "",
        val assetSize: Long = 0,
        val assetSha256: String = "",
    )

    private class State {
        var lastCheckAt = 0L
        var nextCheckAt = 0L
        var etag: String? = null
        var release: Release? = null
        var lastShownAt = 0L
        var dismissedVersion: String? = null
    }


    private val container = FabricLoader.getInstance().getModContainer(MOD_ID).orElse(null)
    val currentVersion: String = container?.metadata?.version?.friendlyString ?: "0.0.0"
    private val mcVersion: String = FabricLoader.getInstance().getModContainer("minecraft")
        .map { it.metadata.version.friendlyString }.orElse("")
    private val updaterMeta = container?.metadata?.getCustomValue("fishmod:updater")?.asObject
    private val repo: String? = updaterMeta?.get("github")?.asString?.takeIf { Regex("""^[\w.-]{1,64}/[\w.-]{1,100}$""").matches(it) }
    val releasesUrl: String? = repo?.let { "https://github.com/$it/releases" }
    val downloadUrl: String? = updaterMeta?.get("modrinth")?.asString?.takeIf { Regex("""^[\w-]{1,64}$""").matches(it) }?.let { "https://modrinth.com/mod/$it/versions" } ?: releasesUrl
    // Same owner, any repo name: GitHub's rename redirect returns URLs under the new name.
    private fun isOwnReleaseUrl(u: String, sub: String = ""): Boolean = repo != null &&
        Regex("""^https://github\.com/${Regex.escape(repo.substringBefore('/'))}/(?!\.\.?/)[\w.-]{1,100}/releases/${Regex.escape(sub)}""", RegexOption.IGNORE_CASE).containsMatchIn(u)

    private val stateFile: Path = FabricLoader.getInstance().configDir.resolve("fishmod").resolve("updater.json")
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val lock = Any()
    private var state = State()

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "FishMod-Updater").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val http: HttpClient by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build()
    }
    private val checking = AtomicBoolean(false)


    private var onHypixel = false
    private var shownThisLogin = false
    private var ticksSinceJoin = 0

    private val userAgent = "Redfish247/FishModDungeons/$currentVersion (github updater)"

    @JvmStatic
    fun init() {
        if (repo == null) return
        load()
        checkAsync(false)
        registerCommands()

        ClientPlayConnectionEvents.JOIN.register { _, _, mc ->
            try {
                val wasOnHypixel = onHypixel
                onHypixel = isHypixel(mc)
                ticksSinceJoin = 0
                if (onHypixel && !wasOnHypixel) shownThisLogin = false
                if (onHypixel) checkAsync(false)
            } catch (t: Throwable) {
                FishDiag.fail("UpdateManager.2", "updater join handler", t)
            }
        }
        ClientPlayConnectionEvents.DISCONNECT.register { _, _ -> onHypixel = false }
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            try { tick(mc) } catch (t: Throwable) { FishDiag.fail("UpdateManager.3", "updater tick", t) }
        }
    }

    private fun isHypixel(mc: Minecraft): Boolean {
        if (mc.isLocalServer) return false
        val host = mc.currentServer?.ip?.substringBefore(':')?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return false
        return host == "hypixel.net" || host.endsWith(".hypixel.net")
    }

    private fun tick(mc: Minecraft) {
        if (!onHypixel || shownThisLogin || mc.player == null || mc.curScreen != null) return
        if (++ticksSinceJoin < JOIN_SETTLE_TICKS || ticksSinceJoin % 20 != 0) return
        if (SkyblockLocation.inDungeon() || SkyblockLocation.`in`(SkyblockLocation.KUUDRA)) return
        val release = pendingRelease() ?: return
        if (!FishDiag.check(release.version.isNotEmpty(), "UpdateManager.4") { "pending release has empty version tag=${release.tag}" }) return
        shownThisLogin = true
        if (!FishSettings.updateNotice) return
        synchronized(lock) { state.lastShownAt = System.currentTimeMillis(); save() }
        if (FishSettings.updateNoticeStyle == "Popup") mc.showScreen(UpdateScreen(release)) else chatNotice(release)
    }

    private fun button(label: String, color: ChatFormatting, hover: String, click: ClickEvent): Component =
        Component.literal(label).withStyle { it.withColor(color).withBold(true).withClickEvent(click).withHoverEvent(HoverEvent.ShowText(Component.literal(hover))) }

    private fun chatNotice(release: Release) {
        val page = release.htmlUrl.ifEmpty { null } ?: releasesUrl
        val msg = Component.literal(FishMsg.prefix()).append(Component.literal("Update available: ").withStyle(ChatFormatting.GRAY))
            .append(Component.literal("v$currentVersion → v${release.version} ").withStyle(ChatFormatting.AQUA))
            .append(button("[Download]", ChatFormatting.GREEN, "Open the release page", ClickEvent.RunCommand("/fm update download")))
        if (page != null) msg.append(" ").append(button("[Changelog]", ChatFormatting.YELLOW, "Open the release on GitHub", ClickEvent.RunCommand("/fm update page")))
        msg.append(" ").append(button("[Ignore]", ChatFormatting.DARK_GRAY, "Don't remind me about v${release.version}", ClickEvent.RunCommand("/fm update ignore")))
        FishUtil.addChatMessage(msg)
    }

    private fun latestRelease(): Release? = synchronized(lock) { state.release?.takeIf { isNewer(it.version) } }

    private fun say(text: String, color: ChatFormatting) =
        FishUtil.addChatMessage(Component.literal(FishMsg.prefix()).append(Component.literal(text).withStyle(color)))

    private fun registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register(ClientCommandRegistrationCallback { d, _ ->
            d.register(ClientCommands.literal("fm").then(ClientCommands.literal("update")
                .then(ClientCommands.literal("download").executes { commandDownload(); FishConstants.SUCCESS })
                .then(ClientCommands.literal("page").executes {
                    (latestRelease()?.htmlUrl?.ifEmpty { null } ?: releasesUrl)?.let(::openInBrowser)
                    FishConstants.SUCCESS
                })
                .then(ClientCommands.literal("ignore").executes {
                    latestRelease()?.let { dismiss(it); say("Won't remind you about v${it.version}.", ChatFormatting.GRAY) }
                    FishConstants.SUCCESS
                })))
        })
    }

    private fun commandDownload() {
        val release = latestRelease() ?: return say("You're on the latest version.", ChatFormatting.GRAY)
        downloadUrl?.let(::openInBrowser)
    }

    fun pendingRelease(): Release? = synchronized(lock) {
        val r = state.release ?: return null
        if (!isNewer(r.version)) return null
        if (state.dismissedVersion == r.version) return null
        r
    }

    fun dismiss(release: Release) = synchronized(lock) { state.dismissedVersion = release.version; save() }

    private fun isNewer(version: String?): Boolean {
        val remote = SemVer.parse(version, mcVersion) ?: return false
        val local = FishDiag.notNull(SemVer.parse(currentVersion, mcVersion), "UpdateManager.5") { "cannot parse own version '$currentVersion' mc=$mcVersion" } ?: return false
        return remote > local
    }

    fun checkAsync(force: Boolean) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (!force && (now < state.nextCheckAt || now - state.lastCheckAt < CHECK_INTERVAL_MS)) return
        }
        if (!checking.compareAndSet(false, true)) return
        worker.execute {
            try { fetchLatest() } catch (t: Throwable) {
                FishDebug.LOGGER.warn("[FishMod updater] check failed: {}", t.toString())
                FishDiag.fail("UpdateManager.6", "update check failed repo=$repo", t)
                synchronized(lock) { state.nextCheckAt = System.currentTimeMillis() + FAILURE_BACKOFF_MS; save() }
            } finally { checking.set(false) }
        }
    }

    private fun fetchLatest() {
        val etag = synchronized(lock) { state.etag.takeIf { state.release != null } }
        val req = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/$repo/releases?per_page=15"))
            .timeout(Duration.ofSeconds(15))
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", userAgent)
            .apply { if (etag != null) header("If-None-Match", etag) }
            .GET().build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        val now = System.currentTimeMillis()
        when (res.statusCode()) {
            200 -> {
                val body = res.body()
                if (!FishDiag.check(!body.isNullOrBlank(), "UpdateManager.7") { "GitHub 200 with empty body" }) return
                val parsed = JsonParser.parseString(body)
                if (!FishDiag.check(parsed.isJsonArray, "UpdateManager.8") { "GitHub releases JSON not an array: ${body.take(120)}" }) return
                val release = parsed.asJsonArray.mapNotNull { it as? JsonObject }
                    .filter { !it.bool("draft") && !it.bool("prerelease") }
                    .mapNotNull(::parseRelease)
                    .maxByOrNull { SemVer.parse(it.version, mcVersion)!! }
                synchronized(lock) {
                    state.release = release
                    state.etag = res.headers().firstValue("etag").orElse(null)
                    state.lastCheckAt = now; state.nextCheckAt = 0
                    save()
                }
            }
            304 -> synchronized(lock) { state.lastCheckAt = now; state.nextCheckAt = 0; save() }
            404 -> synchronized(lock) { state.release = null; state.etag = null; state.lastCheckAt = now; save() }
            403, 429 -> {
                synchronized(lock) { state.nextCheckAt = rateLimitResetAt(res, now); save() }
            }
            else -> {
                if (res.statusCode() < 500) FishDiag.fail("UpdateManager.10", "GitHub release check HTTP ${res.statusCode()}")
                synchronized(lock) { state.nextCheckAt = now + FAILURE_BACKOFF_MS; save() }
            }
        }
    }

    private fun rateLimitResetAt(res: HttpResponse<*>, now: Long): Long {
        val h = res.headers()
        h.firstValue("retry-after").orElse(null)?.toLongOrNull()?.let { return now + it.coerceIn(60, 86_400) * 1000 }
        h.firstValue("x-ratelimit-reset").orElse(null)?.toLongOrNull()?.let { return (it * 1000).coerceIn(now + 60_000, now + 86_400_000) }
        return now + FAILURE_BACKOFF_MS
    }

    private fun parseRelease(o: JsonObject): Release? {
        val assets = o.getAsJsonArray("assets")?.mapNotNull { it as? JsonObject } ?: emptyList()
        val suffix = if (mcVersion.isNotEmpty()) "-$mcVersion.jar" else ".jar"
        val file = assets.firstOrNull { val n = it.str("name"); n.endsWith(suffix) && !n.contains("-sources") && !n.contains("-dev") } ?: return null
        val fname = file.str("name")
        val ver = SemVer.parse(Regex("""-(\d.*)\.jar$""").find(fname)?.groupValues?.get(1), mcVersion)
        if (!FishDiag.check(ver != null, "UpdateManager.11") { "unparseable release jar name '$fname' tag='${o.str("tag_name")}' mc=$mcVersion" }) return null
        val safeName = fname.takeIf { Regex("""^[\w.+-]+\.jar$""").matches(it) }
        val url = file.str("browser_download_url").takeIf { isOwnReleaseUrl(it, "download/") }
        if (safeName == null) FishDiag.fail("UpdateManager.12", "release asset has unsafe name '$fname'")
        if (url == null) FishDiag.fail("UpdateManager.13", "release asset url not on github.com/$repo: ${file.str("browser_download_url").take(120)}")
        val version = ver.toString()
        return Release(
            version = version,
            tag = o.str("tag_name"),
            name = o.str("name").ifBlank { "FishModDungeons $version" },
            body = o.str("body").take(8000),
            htmlUrl = o.str("html_url").takeIf { isOwnReleaseUrl(it) } ?: "",
            publishedAt = o.str("published_at"),
            assetName = if (url != null) safeName ?: "" else "",
            assetUrl = if (safeName != null) url ?: "" else "",
            assetSize = file.get("size")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0,
            assetSha256 = file.str("digest").lowercase(Locale.ROOT).takeIf { it.startsWith("sha256:") && it.length == 71 }?.substring(7) ?: "",
        )
    }

    fun openInBrowser(url: String) {
        try { fishmod.compat.GLFW.openUri(URI.create(url)) } catch (t: Throwable) {
            FishDiag.fail("UpdateManager.17", "open browser failed", t)
            reportOpenFailure(url)
        }
    }

    private fun reportOpenFailure(url: String) {
        val mc = Minecraft.getInstance()
        runCatching { mc.keyboardHandler.clipboard = url }.onFailure { FishDiag.fail("UpdateManager.18", "copy url to clipboard", it) }
        val link = Component.literal(url.removePrefix("https://")).withStyle { st ->
            runCatching { st.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(ClickEvent.OpenUrl(URI.create(url))) }
                .onFailure { FishDiag.fail("UpdateManager.19", "build clickable link for $url", it) }
                .getOrDefault(st.withColor(ChatFormatting.AQUA))
        }
        FishUtil.addChatMessage(
            Component.literal(FishMsg.prefix()).append(Component.literal("Couldn't open your browser. ").withStyle(ChatFormatting.RED))
                .append(link).append(Component.literal(" (link copied to clipboard)").withStyle(ChatFormatting.GRAY))
        )
    }

    private fun load() {
        try {
            if (Files.isRegularFile(stateFile)) {
                Files.newBufferedReader(stateFile).use { state = gson.fromJson(it, State::class.java) ?: State() }
            }
        } catch (t: Throwable) {
            FishDebug.LOGGER.warn("[FishMod updater] resetting unreadable state: {}", t.toString())
            FishDiag.fail("UpdateManager.25", "read updater.json $stateFile", t)
            state = State()
        }
    }

    private fun save() {
        try {
            Files.createDirectories(stateFile.parent)
            val tmp = stateFile.resolveSibling("updater.json.tmp")
            Files.writeString(tmp, gson.toJson(state))
            Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (t: Throwable) {
            FishDebug.LOGGER.warn("[FishMod updater] could not save state: {}", t.toString())
            FishDiag.fail("UpdateManager.26", "save updater.json $stateFile", t)
        }
    }

    private fun JsonObject.str(k: String): String = get(k)?.takeIf { it.isJsonPrimitive }?.asString ?: ""
    private fun JsonObject.bool(k: String): Boolean = get(k)?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
}
