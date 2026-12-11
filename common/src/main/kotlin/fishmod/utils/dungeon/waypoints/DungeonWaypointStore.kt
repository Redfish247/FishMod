package fishmod.utils.dungeon.waypoints

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileReader
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

object DungeonWaypointStore {

    private const val FILE_PATH = "config/fishmod-dungeon-waypoints.json"
    private val GSON: Gson = GsonBuilder().setPrettyPrinting().create()

    private var data: MutableMap<String, MutableList<StoredWaypoint>> = HashMap()

    init {
        load()
    }

    @JvmStatic
    fun get(roomKey: String): List<StoredWaypoint> = data.getOrDefault(roomKey, emptyList())

    @JvmStatic
    fun add(roomKey: String, waypoint: StoredWaypoint) {
        data.computeIfAbsent(roomKey) { ArrayList() }.add(waypoint)
        save()
    }

    @JvmStatic
    fun addAll(entries: Map<String, List<StoredWaypoint>>, epsilon: Double): Int {
        var added = 0
        for ((key, list) in entries) {
            val dest = data.computeIfAbsent(key) { ArrayList() }
            for (w in list) {
                if (dest.any { Math.abs(it.x - w.x) < epsilon && Math.abs(it.y - w.y) < epsilon && Math.abs(it.z - w.z) < epsilon }) continue
                dest.add(w); added++
            }
        }
        if (added > 0) save()
        return added
    }

    @JvmStatic
    fun removeNear(roomKey: String, x: Double, y: Double, z: Double, epsilon: Double): Boolean {
        val list = data[roomKey] ?: return false
        val removed = list.removeIf { w ->
            Math.abs(w.x - x) < epsilon && Math.abs(w.y - y) < epsilon && Math.abs(w.z - z) < epsilon
        }
        if (removed) save()
        return removed
    }

    @JvmStatic
    fun clearRoom(roomKey: String) {
        if (data.remove(roomKey) != null) save()
    }

    @JvmStatic
    fun removeRoute(routeId: String): Int {
        var removed = 0
        for (list in data.values) {
            removed += list.count { it.routeId == routeId }
            list.removeIf { it.routeId == routeId }
        }
        if (removed > 0) save()
        return removed
    }

    @JvmStatic
    fun allData(): MutableMap<String, MutableList<StoredWaypoint>> = data

    @JvmStatic
    fun replaceAll(newData: MutableMap<String, MutableList<StoredWaypoint>>?) {
        data = newData ?: HashMap()
        save()
    }

    @JvmStatic
    fun exportBase64(): String? {
        return try {
            val json = GSON.toJson(data)
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { gz ->
                gz.write(json.toByteArray(StandardCharsets.UTF_8))
            }
            Base64.getEncoder().encodeToString(baos.toByteArray())
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    fun importBase64(base64: String?): Boolean {
        if (base64 == null || base64.isBlank()) return false
        return try {
            val compressed = Base64.getDecoder().decode(base64.trim())
            val bais = ByteArrayInputStream(compressed)
            val sb = StringBuilder()
            GZIPInputStream(bais).use { gz ->
                val buf = ByteArray(4096)
                var n: Int
                while (gz.read(buf).also { n = it } > 0) {
                    sb.append(String(buf, 0, n, StandardCharsets.UTF_8))
                }
            }
            val type = object : TypeToken<MutableMap<String, MutableList<StoredWaypoint>>>() {}.type
            val loaded: MutableMap<String, MutableList<StoredWaypoint>>? = GSON.fromJson(sb.toString(), type)
            if (loaded == null) return false
            replaceAll(loaded)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun load() {
        val file = File(FILE_PATH)
        if (!file.exists()) return
        try {
            FileReader(file).use { reader ->
                val type = object : TypeToken<MutableMap<String, MutableList<StoredWaypoint>>>() {}.type
                val loaded: MutableMap<String, MutableList<StoredWaypoint>>? = GSON.fromJson(reader, type)
                if (loaded != null) data = loaded
            }
        } catch (e: Exception) {
            fishmod.utils.SafeFiles.quarantine(file, e)
        }
    }

    private fun save() {
        try {
            fishmod.utils.SafeFiles.writeAtomic(File(FILE_PATH), GSON.toJson(data))
        } catch (e: Exception) {
            org.slf4j.LoggerFactory.getLogger("fishmod").error("Failed to save {}", FILE_PATH, e)
        }
    }
}
