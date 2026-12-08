package fishmod.features.dungeon.map

import fishmod.utils.TextStrip
import fishmod.utils.debug.FishDiag
import net.minecraft.client.Minecraft
import net.minecraft.world.level.Level
import net.minecraft.world.scores.DisplaySlot
import java.util.regex.Pattern

object DungeonState {

    private val SIDEBAR_FLOOR = Pattern.compile("The Catacombs \\(([FM])?(\\d|E)\\)")
    private val ENTERED_FLOOR = Pattern.compile("entered (?:§.)*(MM )?(?:§.)*The Catacombs, (?:Floor )?(?:§.)*(\\w+)!")

    private var chatFloor = -1
    private var inBoss = false

    private val BOSS_ENTRY = arrayOf(
        "[BOSS] Bonzo: Alright, maybe I'm just weak after all..",
        "[BOSS] Scarf: This is where the journey ends for you, Adventurers.",
        "[BOSS] The Professor: I was burdened with terrible news recently...",
        "[BOSS] Thorn: Welcome Adventurers! I am Thorn, the Spirit! And host of the Vegan Trials!",
        "[BOSS] Livid: Welcome, you've arrived right on time. I am Livid, the Master of Shadows.",
        "[BOSS] Sadan: So you made it all the way here... Now you wish to defy me? Sadan?!",
        "[BOSS] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!"
    )

    private val WITHER_KEY_CLAIM = Pattern.compile("(?:\\[[A-Za-z+]+] )?([A-Za-z0-9_]+) has obtained Wither Key!")
    private val WITHER_DOOR_OPEN = Pattern.compile("([A-Za-z0-9_]+) opened a WITHER door!")
    private val BLOOD_KEY_CLAIM = Pattern.compile("(?:\\[[A-Za-z+]+] )?([A-Za-z0-9_]+) has obtained Blood Key!")

    private var chatMaster = false
    private var witherKeys = 0
    private var bloodKey = false
    @JvmStatic
    var bloodOpened = false
        private set

    @JvmStatic
    fun isInBoss() = inBoss

    @JvmStatic
    fun hasWitherKey() = witherKeys > 0

    @JvmStatic
    fun hasBloodKey() = bloodKey

    @JvmStatic
    fun onChatMessage(msg: String?) {
        if (msg == null) return

        val fm = ENTERED_FLOOR.matcher(msg)
        if (fm.find()) {
            val f = parseRomanFloor(fm.group(2))
            fishmod.utils.debug.FishTrace.log("run") { "entered floor msg: floor=$f master=${fm.group(1) != null}" }
            if (f >= 0) { chatFloor = f; chatMaster = fm.group(1) != null }
            else FishDiag.fail("DungeonState.1", "couldn't parse floor from entered message: '${fm.group(2)}'")
        }

        for (b in BOSS_ENTRY) {
            if (msg == b) {
                fishmod.utils.debug.FishTrace.log("run") { "boss entry: '$msg'" }
                inBoss = true
                return
            }
        }

        val s = TextStrip.plainAmp(msg)
        if (WITHER_KEY_CLAIM.matcher(s).matches() || s == "A Wither Key was picked up!") {
            witherKeys++
            fishmod.utils.debug.FishTrace.log("run") { "wither key +1 -> $witherKeys" }
        } else if (WITHER_DOOR_OPEN.matcher(s).matches()) {
            witherKeys = maxOf(0, witherKeys - 1)
            fishmod.utils.debug.FishTrace.log("run") { "wither door open, keys=$witherKeys" }
        } else if (BLOOD_KEY_CLAIM.matcher(s).matches() || s == "A Blood Key was picked up!") {
            bloodKey = true
            fishmod.utils.debug.FishTrace.log("run") { "blood key picked up" }
        } else if (s == "The BLOOD DOOR has been opened!") {
            bloodKey = false
            bloodOpened = true
            fishmod.utils.debug.FishTrace.log("run") { "blood door opened" }
        }
    }


    private fun parseRomanFloor(s0: String?): Int {
        if (s0 == null) return -1
        val s = s0.trim()
        if (s.equals("Entrance", ignoreCase = true)) return 0
        return when (s.uppercase()) {
            "I" -> 1
            "II" -> 2
            "III" -> 3
            "IV" -> 4
            "V" -> 5
            "VI" -> 6
            "VII" -> 7
            else -> try {
                s.toInt()
            } catch (e: Exception) {
                FishDiag.fail("DungeonState.2", "unknown floor numeral '$s'", e)
                -1
            }
        }
    }

    @JvmStatic
    fun reset() {
        fishmod.utils.debug.FishTrace.log("run") { "DungeonState reset" }
        inBoss = false
        chatFloor = -1
        chatMaster = false
        witherKeys = 0
        bloodKey = false
        bloodOpened = false
        inDungeonCacheLevel = null
    }

    private var inDungeonCacheLevel: Level? = null
    private var inDungeonCacheStamp = 0L
    private var inDungeonCacheValue = false
    private var tabScanVersion = -1
    private var tabScanLevel: Level? = null
    private var tabScanHit = false

    init { fishmod.utils.events.FishEvents.worldChange.register { inDungeonCacheLevel = null; false } }
    private const val IN_DUNGEON_TTL_MS = 1000L

    @JvmStatic
    fun isInDungeon(): Boolean {
        val mc = Minecraft.getInstance()
        val level = mc.level
        val now = System.currentTimeMillis()
        if (level === inDungeonCacheLevel && now - inDungeonCacheStamp < IN_DUNGEON_TTL_MS) return inDungeonCacheValue
        inDungeonCacheLevel = level
        inDungeonCacheStamp = now
        inDungeonCacheValue = computeInDungeon(mc)
        return inDungeonCacheValue
    }

    private fun computeInDungeon(mc: Minecraft): Boolean {
        try {
            if (mc.player == null || mc.connection == null) return false
            if (!fishmod.utils.SkyblockLocation.inSkyblock()) return false

            val tabVer = fishmod.utils.TabListCache.version
            if (tabVer != tabScanVersion || mc.level !== tabScanLevel) {
                tabScanVersion = tabVer
                tabScanLevel = mc.level
                tabScanHit = fishmod.utils.TabListCache.entries.any { TextStrip.plainAmp(it.stripped).contains("Dungeon: Catacombs") }
            }
            if (tabScanHit) return true
        } catch (e: Exception) {
            FishDiag.fail("DungeonState.3", "tab list dungeon check failed", e)
        }

        return sidebarFloorNumber() >= 0
    }

    @JvmStatic
    fun floorNumber(): Int = if (chatFloor >= 0) chatFloor else sidebarFloorNumber()

    @JvmStatic
    fun currentFloorKey(): String? {
        val f = floorNumber()
        if (f < 0) return null
        if (f == 0) return "E"
        return (if (isMasterMode()) "M" else "F") + f
    }

    private var sidebarLevel: Any? = null

    init { fishmod.utils.events.FishEvents.worldChange.register { sidebarLevel = null; false } }
    private var sidebarAt = 0L
    private var sidebarFloor = -1
    private var sidebarMaster = false

    private fun refreshSidebar() {
        val level = Minecraft.getInstance().level
        val now = System.currentTimeMillis()
        if (level === sidebarLevel && now - sidebarAt < 1000L) return
        sidebarLevel = level
        sidebarAt = now
        sidebarFloor = -1
        sidebarMaster = false
        if (level == null) return
        for (entry in fishmod.utils.SidebarCache.entries) {
            val team = entry.team
            val m = SIDEBAR_FLOOR.matcher(TextStrip.plainAmp(entry.raw))
            if (m.find()) {
                val f = m.group(2)
                sidebarFloor = if (f == "E") 0 else FishDiag.notNull(f.toIntOrNull(), "DungeonState.4") { "sidebar floor not numeric: '$f'" } ?: 1
                sidebarMaster = team != null && m.group(1) == "M"
                return
            }
        }
    }

    private fun sidebarFloorNumber(): Int {
        refreshSidebar()
        return sidebarFloor
    }

    @JvmStatic
    fun isMasterMode(): Boolean {
        if (chatFloor >= 0) return chatMaster
        refreshSidebar()
        return sidebarMaster
    }
}
