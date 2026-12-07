package fishmod.features.dungeon.trackers

import fishmod.utils.events.chatRaw
import fishmod.utils.debug.FishDiag
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import fishmod.utils.FishConstants
import fishmod.utils.dungeon.DungeonRole
import fishmod.utils.dungeon.BossPhase
import fishmod.utils.events.FishEvents
import java.io.File
import java.io.FileReader
import java.lang.reflect.Type
import java.util.regex.Pattern

object CritTracker {

    private val PATTERN: Pattern = Pattern.compile(
        "Your Explosive Shot hit (\\d+) (?:enemy|enemies) for ([\\d,]+(?:\\.\\d+)?) damage"
    )

    private const val MAX_SAMPLES = 100
    private const val FILE_PATH = "config/fishmod-crit.json"
    private val GSON: Gson = GsonBuilder().setPrettyPrinting().create()

    private class Store {
        val crit: MutableList<Double> = ArrayList()
        val storm: MutableList<Double> = ArrayList()
    }

    private var data = Store()

    @JvmStatic
    fun init() {
        load()
        FishEvents.chat.register { text -> onMessage(text.chatRaw) }
    }

    private fun onMessage(s: String?): Boolean {
        if (s == null || s.indexOf("Explosive Shot") < 0) return false
        if (!BossPhase.inP1()) return false

        val m = PATTERN.matcher(s)
        if (!m.find()) {
            FishDiag.check(s.indexOf("Your Explosive Shot hit") < 0, "CritTracker.1") { "explosive shot line didn't parse: '${s.take(120)}'" }
            return false
        }

        val enemies: Int
        val total: Double
        try {
            enemies = m.group(1).toInt()
            total = m.group(2).replace(",", "").toDouble()
        } catch (e: NumberFormatException) {
            FishDiag.fail("CritTracker.2", "explosive shot numbers unparsable: '${s.take(120)}'", e)
            return false
        }
        if (enemies <= 0) return false

        add(data.crit, total / enemies)
        return false
    }

    @JvmStatic
    fun onStormDeath(seconds: Double) {
        if (seconds <= 0.0 || !DungeonRole.isClass(DungeonRole.ARCHER)) return
        add(data.storm, seconds)
    }

    private fun add(list: MutableList<Double>, value: Double) {
        list.add(value)
        while (list.size > MAX_SAMPLES) list.removeAt(0)
        save()
    }

    private fun last(list: List<Double>): Double = if (list.isEmpty()) 0.0 else list[list.size - 1]
    private fun avg(list: List<Double>): Double = if (list.isEmpty()) 0.0 else list.sum() / list.size

    private fun formatDamage(v: Double): String {
        if (v <= 0.0) return "N/A"
        if (v == Math.floor(v) && !v.isInfinite()) return String.format("%,d", v.toLong())
        return String.format("%,.1f", v)
    }

    private fun formatTime(v: Double): String = if (v <= 0.0) "N/A" else FishConstants.DECIMAL_FORMAT.format(v) + "s"

    @JvmStatic
    fun buildMessage(): String {
        return "Crit: " + formatDamage(last(data.crit)) + " (avg " + formatDamage(avg(data.crit)) + ", " + data.crit.size + ") | " +
            "Storm Kill: " + formatTime(last(data.storm)) + " (avg " + formatTime(avg(data.storm)) + ", " + data.storm.size + ")"
    }

    private fun load() {
        val file = File(FILE_PATH)
        if (!file.exists()) return
        try {
            FileReader(file).use { reader ->
                val type: Type = object : TypeToken<Store>() {}.type
                val loaded: Store? = GSON.fromJson(reader, type)
                if (loaded != null) data = loaded
            }
        } catch (e: Exception) {
            fishmod.utils.debug.FishDebug.LOGGER.debug("[CritTracker] fishmod-crit.json load failed", e)
        }
    }

    private fun save() {
        val json = GSON.toJson(data)
        fishmod.utils.IoExecutor.execute { fishmod.utils.SafeFiles.writeAtomic(File(FILE_PATH), json) }
    }
}
