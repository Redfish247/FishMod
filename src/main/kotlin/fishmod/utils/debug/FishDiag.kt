package fishmod.utils.debug

import fishmod.utils.config.values.FishSettings
import net.minecraft.SharedConstants
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

object FishDiag {

    class Entry(val code: String, val message: String, val error: String?, val time: String, val context: String)

    private const val MAX_ENTRIES = 300
    private const val FULL_LOGS_PER_CODE = 3
    private const val CHAT_COOLDOWN_MS = 60_000L

    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    private val recent = ArrayDeque<Entry>()
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "FishMod-Diag").apply { isDaemon = true } }
    private val logFile: File by lazy {
        File(Minecraft.getInstance().gameDirectory, "logs/fishmod-debug.log").also { it.parentFile.mkdirs() }
    }
    @Volatile private var lastChatAt = 0L
    @Volatile private var headerWritten = false
    @Volatile private var diskFullLogged = false

    @JvmStatic
    fun fail(code: String, message: String) = record(code, message, null)

    @JvmStatic
    fun fail(code: String, message: String, t: Throwable?) = record(code, message, t)

    inline fun check(ok: Boolean, code: String, message: () -> String): Boolean {
        if (!ok) fail(code, message())
        return ok
    }

    inline fun <T> notNull(value: T?, code: String, message: () -> String): T? {
        if (value == null) fail(code, message())
        return value
    }

    inline fun <T> guard(code: String, message: String, block: () -> T): T? =
        try { block() } catch (t: Throwable) { fail(code, message, t); null }

    /** Waits briefly for queued log lines to hit disk (before a crash kills the process). */
    @JvmStatic
    fun flushNow() {
        try { writer.submit {}.get(1500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) {}
    }

    @JvmStatic
    fun count(): Int = counts.size

    @JvmStatic
    fun clear() {
        counts.clear()
        synchronized(recent) { recent.clear() }
    }

    private fun record(code: String, message: String, t: Throwable?) {
        if (isTransientNetwork(t)) return
        if (isDiskFull(t)) {
            if (!diskFullLogged) {
                diskFullLogged = true
                FishDebug.LOGGER.warn("[FishDiag {}] {}: disk is full, not reporting", code, message, t)
            }
            return
        }
        try {
            val n = counts.computeIfAbsent(code) { AtomicInteger() }.incrementAndGet()
            if (n > FULL_LOGS_PER_CODE) {
                if (n == FULL_LOGS_PER_CODE + 1) FishDebug.LOGGER.warn("[FishDiag {}] repeating, further hits only counted", code)
                return
            }
            val entry = Entry(code, message, t?.let { stackSummary(it) }, LocalDateTime.now().format(timeFmt), context())
            synchronized(recent) {
                recent.addLast(entry)
                while (recent.size > MAX_ENTRIES) recent.removeFirst()
            }
            if (t != null) FishDebug.LOGGER.warn("[FishDiag {}] {}", code, message, t)
            else FishDebug.LOGGER.warn("[FishDiag {}] {}", code, message)
            writer.execute { appendToFile(entry) }
            if (n == 1) DevReload.error(code, message, t)
            if (n == 1) notifyChat(code)
            if (n == 1) BoardReport.auto(code, message, t)
        } catch (_: Throwable) {
        }
    }

    private fun context(): String = try {
        val loc = fishmod.utils.SkyblockLocation.getCurrentLocation()
        "loc=$loc thread=${Thread.currentThread().name}"
    } catch (_: Throwable) {
        "thread=${Thread.currentThread().name}"
    }

    private fun stackSummary(t: Throwable): String {
        val sb = StringBuilder(t.toString())
        t.stackTrace.take(6).forEach { sb.append("\n    at ").append(it) }
        t.cause?.let { sb.append("\n  caused by ").append(it) }
        return sb.toString()
    }

    private fun appendToFile(e: Entry) {
        try {
            if (!headerWritten) {
                headerWritten = true
                logFile.appendText("\n==== FishMod ${modVersion()} | MC ${mcVersion()} | session ${LocalDateTime.now()} ====\n")
            }
            logFile.appendText(format(e) + "\n")
        } catch (_: Throwable) {
        }
    }

    private fun format(e: Entry): String {
        val sb = StringBuilder("[${e.time}] ${e.code} x${counts[e.code]?.get() ?: 1}: ${e.message} (${e.context})")
        e.error?.let { sb.append("\n  ").append(it) }
        return sb.toString()
    }

    private fun notifyChat(code: String) {
        if (!FishSettings.debugReports || !FishSettings.debugChatNotices) return
        val now = System.currentTimeMillis()
        if (now - lastChatAt < CHAT_COOLDOWN_MS) return
        lastChatAt = now
        val msg = Component.literal("§8[FishMod] §7Something didn't work right (§e$code§7). ")
            .append(Component.literal("§b§n[Copy report]").withStyle { s ->
                s.withClickEvent(ClickEvent.RunCommand("/fm debug"))
                    .withHoverEvent(HoverEvent.ShowText(Component.literal("Copies a debug report to send to RedFish2471")))
            })
        fishmod.utils.FishUtil.addChatMessage(msg)
    }

    @JvmStatic
    fun buildReport(): String {
        val sb = StringBuilder()
        sb.append("FishMod debug report\n")
        sb.append("Version: ${modVersion()} | MC ${mcVersion()} | ${LocalDateTime.now()}\n")
        sb.append("Location: ").append(context()).append('\n')
        sb.append("Codes (${counts.size}):\n")
        counts.entries.sortedByDescending { it.value.get() }.forEach { sb.append("  ${it.key} x${it.value.get()}\n") }
        sb.append("Recent:\n")
        val snapshot = synchronized(recent) { recent.toList() }
        snapshot.takeLast(60).forEach { sb.append(format(it)).append('\n') }
        return sb.toString()
    }

    @JvmStatic
    fun recentLines(limit: Int): List<String> = synchronized(recent) { recent.toList() }.takeLast(limit).map { format(it) }

    @JvmStatic
    fun summaryLines(limit: Int = 10): List<String> =
        counts.entries.sortedByDescending { it.value.get() }.take(limit).map { "${it.key} x${it.value.get()}" }

    @JvmStatic
    fun logPath(): String = logFile.absolutePath

    private fun isTransientNetwork(t: Throwable?): Boolean {
        var c = t
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c is java.net.http.HttpTimeoutException || c is java.net.ConnectException ||
                c is java.net.SocketTimeoutException || c is java.net.UnknownHostException ||
                c is java.nio.channels.ClosedChannelException || c is javax.net.ssl.SSLException ||
                c is java.net.SocketException || c is java.io.EOFException || c is com.google.gson.stream.MalformedJsonException ||
                (c is com.google.gson.JsonParseException && c.message?.let { it.contains("End of input") || it.contains("Unterminated") || it.contains("Use JsonReader.setStrictness") } == true)) return true
            if (c is java.io.IOException && (c.message?.contains("closed", ignoreCase = true) == true || c.message?.contains("GOAWAY") == true || c.message?.contains("no bytes") == true ||
                    c.message?.contains("too many concurrent streams", ignoreCase = true) == true ||
                    c.message?.contains("reset by peer", ignoreCase = true) == true ||
                    c.message?.contains("not processed by peer", ignoreCase = true) == true ||
                    c.message?.contains("broken pipe", ignoreCase = true) == true ||
                    c.stackTrace.any { it.className.startsWith("sun.nio.ch.Socket") || it.className.startsWith("jdk.internal.net.http.") })) return true
            c = c.cause
        }
        return false
    }

    private fun isDiskFull(t: Throwable?): Boolean {
        var c = t
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c is java.io.IOException) {
                val msg = c.message.orEmpty()
                if (msg.contains("not enough space on the disk", ignoreCase = true) ||
                    msg.contains("No space left on device", ignoreCase = true) ||
                    msg.contains("Disk quota exceeded", ignoreCase = true)) return true
            }
            c = c.cause
        }
        return false
    }

    private fun modVersion(): String = try {
        net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("fishmod-dungeons")
            .map { it.metadata.version.friendlyString }.orElse("?")
    } catch (_: Throwable) { "?" }

    private fun mcVersion(): String = try { SharedConstants.getCurrentVersion().name() } catch (_: Throwable) { "?" }
}
