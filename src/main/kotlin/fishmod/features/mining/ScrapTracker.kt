package fishmod.features.mining

import fishmod.utils.SkyblockLocation
import fishmod.utils.events.FishEvents
import fishmod.features.mining.MiningSettings as S

object ScrapTracker {
    private var scraps = 0L

    fun init() {
        FishEvents.worldChange.register { scraps = 0L; false }
        FishEvents.chat.register { text -> if (S.miningScrap && Mining.inShaft() && Mining.strip(text.string).trim() == "EXCAVATOR! You found a Suspicious Scrap!") scraps++; false }
        FishEvents.locationChange.register { loc -> if (loc == SkyblockLocation.MINESHAFT) scraps = 0L; false }
        MiningHuds.reg("Scrap Tracker", "mining_scrap_tracker", 90, 10,
            { S.miningScrapX }, { S.miningScrapX = it }, { S.miningScrapY }, { S.miningScrapY = it },
            { S.miningScrapScale }, { S.miningScrapScale = it },
            { S.miningScrap && (Mining.inShaft() || fishmod.features.FishHudEditor.isOpen()) }, { S.miningScrap },
            example = { listOf("§6Suspicious Scrap: §f3") }, lines = { listOf("§6Suspicious Scrap: §f$scraps") })
    }
}
