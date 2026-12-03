package fishmod.utils.debug

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import fishmod.utils.FishUtil
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.SharedConstants
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

object BoardReport {

    private const val ENDPOINT = "https://fishmod.dev/api/report"
    private const val MANUAL_COOLDOWN_MS = 30_000L
    private const val HOUR_MS = 3_600_000L
    private val IP_REGEX = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b")

    private val sentFile get() = FabricLoader.getInstance().configDir.resolve("FishMod").resolve("board-reported.txt")
    private val sentKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var loaded = false
    private val autoTimes = ArrayDeque<Long>()
    @Volatile private var lastManualAt = 0L

    private val underTest: Boolean by lazy {
        System.getProperty("fishmod.test") != null || Thread.currentThread().name.startsWith("Test worker") ||
            runCatching { Class.forName("org.junit.platform.launcher.Launcher", false, BoardReport::class.java.classLoader) }.isSuccess
    }

    fun command(kind: String): LiteralArgumentBuilder<FabricClientCommandSource> =
        ClientCommands.literal(kind)
            .executes { FishUtil.addChatMessage(Component.literal("§7Usage: /fm $kind <text>")); 1 }
            .then(ClientCommands.argument("text", StringArgumentType.greedyString()).executes { c ->
                manual(if (kind == "bug") "bug" else "suggest", StringArgumentType.getString(c, "text")); 1
            })

    private fun manual(kind: String, text: String) {
        val label = if (kind == "bug") "Bug report" else "Suggestion"
        submit(kind, text.take(80), text) { ok, msg ->
            FishUtil.addChatMessage(Component.literal(if (ok) "§a[FishMod] $label sent, thanks!" else "§c[FishMod] $label not sent: $msg"))
        }
    }

    fun submit(kind: String, title: String, text: String, done: (Boolean, String) -> Unit) {
        if (!FishSettings.boardReports) return done(false, "board reports are off (General > Board Reports)")
        if (title.isBlank() && text.isBlank()) return done(false, "write something first")
        val now = System.currentTimeMillis()
        if (now - lastManualAt < MANUAL_COOLDOWN_MS) return done(false, "wait ${(MANUAL_COOLDOWN_MS - (now - lastManualAt)) / 1000}s before sending another")
        lastManualAt = now
        send(kind, title.take(120), text, null) { ok, msg ->
            if (ok) fishmod.features.achievements.AchUsage.onReportSent(kind)
            done(ok, msg)
        }
    }

    @JvmStatic
    fun auto(code: String, message: String, t: Throwable?) {
        try {
            if (underTest || DevReload.enabled) return
            if (!FishSettings.boardReports || !FishSettings.boardAutoSend) return
            val key = dedupKey(code, t)
            loadSent()
            if (key in sentKeys) return
            val now = System.currentTimeMillis()
            synchronized(autoTimes) {
                while (autoTimes.isNotEmpty() && now - autoTimes.first() > HOUR_MS) autoTimes.removeFirst()
                if (autoTimes.size >= FishSettings.boardAutoPerHour.coerceAtLeast(1)) return
                autoTimes.addLast(now)
            }
            sentKeys.add(key)
            val text = if (t == null) message else "$message\n${t.javaClass.name}: ${scrub(t.message ?: "")}\n" +
                t.stackTrace.take(40).joinToString("\n") { "  at $it" } +
                (t.cause?.let { c -> "\nCaused by: ${c.javaClass.name}: ${scrub(c.message ?: "")}\n" + c.stackTrace.take(20).joinToString("\n") { "  at $it" } } ?: "")
            val title = if (t == null) "[$code] $message" else "[$code] ${t.javaClass.simpleName}: $message"
            send("auto", title.take(120), text, key) { ok, _ ->
                if (ok) saveSent() else sentKeys.remove(key)
            }
        } catch (_: Throwable) {
        }
    }

    private fun dedupKey(code: String, t: Throwable?): String {
        if (t == null) return code
        val frame = t.stackTrace.firstOrNull { it.className.startsWith("fishmod.") }
        return "$code|${t.javaClass.name}|${frame?.let { it.className + "." + it.methodName } ?: "?"}"
    }

    private fun send(kind: String, title: String, text: String, key: String?, done: (Boolean, String) -> Unit) {
        if (underTest) return done(false, "board reports are disabled under unit tests")
        val body = JsonObject().apply {
            addProperty("kind", kind)
            addProperty("title", scrub(title))
            addProperty("text", scrub(text).take(6000))
            if (key != null) addProperty("key", key)
            addProperty("mod", modVersion())
            addProperty("mc", mcVersion())
            addProperty("loc", area())
            if (kind != "auto") try { addProperty("player", Minecraft.getInstance().user.name) } catch (_: Throwable) {}
            if (kind != "suggest") addProperty("log", scrub(fullLog()).take(LOG_MAX))
        }
        val req = HttpRequest.newBuilder(URI.create(ENDPOINT))
            .timeout(Duration.ofSeconds(15))
            .header("content-type", "application/json")
            .header("X-FishMod-Token", fishmod.utils.HypixelApi.MOD_TOKEN)
            .header("user-agent", "FishModDungeons/${modVersion()}")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
        fishmod.utils.Http.CLIENT.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete { r, e ->
            when {
                e != null -> done(false, "couldn't reach the board")
                r.statusCode() == 429 -> done(false, "too many reports, try later")
                r.statusCode() == 404 -> done(false, "report inbox isn't live yet")
                r.statusCode() == 413 -> done(false, "report too large")
                r.statusCode() !in 200..299 -> done(false, "HTTP ${r.statusCode()}")
                else -> done(isOk(r.body()), "board said no")
            }
        }
    }

    private const val LOG_MAX = 60_000

    private fun fullLog(): String {
        val sb = StringBuilder()
        sb.append("--- setup ---\n").append(setup()).append('\n')
        sb.append("--- mods ---\n")
        try {
            FabricLoader.getInstance().allMods.map { it.metadata }
                .filter { !it.id.startsWith("fabric-") && it.id !in setOf("java", "minecraft", "fabricloader", "mixinextras") }
                .sortedBy { it.id }
                .joinTo(sb, ", ") { "${it.id} ${it.version.friendlyString}" }
        } catch (_: Throwable) {}
        sb.append("\n--- fishdiag ---\n").append(FishDiag.recentLines(40).joinToString("\n"))
        sb.append("\n--- latest.log ---\n")
        try {
            val f = FabricLoader.getInstance().gameDir.resolve("logs").resolve("latest.log")
            val lines = String(Files.readAllBytes(f), Charsets.UTF_8).lines()
            if (lines.size > 460) sb.append(lines.take(60).joinToString("\n")).append("\n... (${lines.size - 460} lines skipped) ...\n")
            sb.append(lines.takeLast(400).joinToString("\n").takeLast((LOG_MAX - sb.length).coerceAtLeast(0)))
        } catch (_: Throwable) {}
        return sb.toString()
    }

    private fun setup(): String {
        val p = mutableListOf<String>()
        fun add(k: String, v: () -> Any?) { p += "$k: " + (try { v()?.toString() } catch (_: Throwable) { null } ?: "?") }
        val fl = FabricLoader.getInstance()
        fun ver(id: String) = fl.getModContainer(id).map { it.metadata.version.friendlyString }.orElse("none")
        add("mod") { modVersion() }
        add("mc") { mcVersion() }
        add("loader") { ver("fabricloader") }
        add("fabric-api") { ver("fabric-api") }
        add("java") { System.getProperty("java.version") + " " + System.getProperty("java.vendor") }
        add("os") { System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch") }
        add("ram") { "${Runtime.getRuntime().maxMemory() / 1_048_576} MB max" }
        add("cpus") { Runtime.getRuntime().availableProcessors() }
        add("launcher") { System.getProperty("minecraft.launcher.brand") ?: System.getProperty("java.class.path")?.let { cp -> listOf("lunar", "feather", "badlion", "prism", "multimc", "curseforge", "modrinth", "atlauncher").firstOrNull { cp.contains(it, true) } } }
        add("window") { Minecraft.getInstance().window.let { "${it.width}x${it.height} gui ${it.guiScale}" } }
        add("lang") { Minecraft.getInstance().options.languageCode }
        add("mod count") { fl.allMods.size }
        return p.joinToString("\n")
    }

    private fun isOk(s: String): Boolean = try {
        JsonParser.parseString(s).asJsonObject.get("ok")?.asBoolean == true
    } catch (_: Throwable) { false }

    private fun scrub(s: String): String {
        var out = s
        try {
            val name = Minecraft.getInstance().user.name
            if (name.length >= 3) out = out.replace(name, "<player>", ignoreCase = true)
        } catch (_: Throwable) {
        }
        try {
            val home = System.getProperty("user.home")
            if (!home.isNullOrBlank()) out = out.replace(home, "~", ignoreCase = true).replace(home.replace('\\', '/'), "~", ignoreCase = true)
        } catch (_: Throwable) {
        }
        return out.replace(IP_REGEX, "<ip>")
    }

    private fun loadSent() {
        if (loaded) return
        loaded = true
        try {
            val f = sentFile
            if (Files.exists(f)) Files.readAllLines(f).filter { it.isNotBlank() }.forEach { sentKeys.add(it) }
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    private fun saveSent() {
        try {
            val f = sentFile
            Files.createDirectories(f.parent)
            Files.write(f, sentKeys.toList().takeLast(500))
        } catch (_: Throwable) {
        }
    }

    private fun area(): String = try { fishmod.utils.SkyblockLocation.getCurrentLocation().toString() } catch (_: Throwable) { "?" }

    private fun modVersion(): String = try {
        FabricLoader.getInstance().getModContainer("fishmod-dungeons").map { it.metadata.version.friendlyString }.orElse("?")
    } catch (_: Throwable) { "?" }

    private fun mcVersion(): String = try { SharedConstants.getCurrentVersion().name() } catch (_: Throwable) { "?" }
}
