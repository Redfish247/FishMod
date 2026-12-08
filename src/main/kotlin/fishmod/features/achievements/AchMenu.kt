package fishmod.features.achievements
import fishmod.compat.curScreen
import fishmod.compat.showScreen

import fishmod.features.FishModScreen.ButtonSetting
import fishmod.features.FishModScreen.Column
import fishmod.features.FishModScreen.Feature
import fishmod.features.FishModScreen.DropdownSetting
import fishmod.features.FishModScreen.InputDoubleSetting
import fishmod.features.FishModScreen.InputIntSetting
import fishmod.features.FishModScreen.LabelSetting
import fishmod.features.FishModScreen.SliderDoubleSetting
import fishmod.features.FishModScreen.SliderIntSetting
import fishmod.features.FishModScreen.SoundSearchSetting
import fishmod.features.FishModScreen.SubcategoryHeader
import fishmod.features.FishModScreen.ToggleSetting
import fishmod.features.achievements.AchSettings as S

object AchMenu {

    private var summary: LabelSetting? = null

    fun column(): Column {
        val col = Column("Achievements")

        val main = Feature("Achievements", S::class.java, "achEnabled")
        summary = LabelSetting("", "").also { main.sub.add(it) }
        main.sub.add(ButtonSetting("Open Achievements", "Browse every achievement", "Open") {
            val mc = net.minecraft.client.Minecraft.getInstance()
            mc.showScreen(AchScreen(mc.curScreen))
        })
        main.sub.add(ToggleSetting("Unlock Popup", "Banner at the top of the screen on unlock (move it in the HUD editor)", S::class.java, "achToast"))
        main.sub.add(SliderDoubleSetting("Popup Scale", "", S::class.java, "achPopupScale", 0.5, 2.5).gatedBy { S.achToast })
        main.sub.add(0, fishmod.features.FishHudEditor.editButton("Achievement Popup"))
        main.sub.add(ButtonSetting("Test Popup", "Preview the popup and sound, nothing is saved", "Test") { AchPopup.test() })
        main.sub.add(ToggleSetting("Chat Message", "", S::class.java, "achChat"))
        main.sub.add(ToggleSetting("Sound", "", S::class.java, "achSound"))
        main.sub.add(DropdownSetting("Sound Style", "Layered unlock sound", AchPopup.STYLES, { S.achSoundStyle }, { v -> S.achSoundStyle = v }).gatedBy { S.achSound })
        main.sub.add(SoundSearchSetting("Vanilla Sound", "Used by the Vanilla style",
            { S.achSoundName }, { v -> S.achSoundName = v }, { S.achSoundVolume }, { S.achSoundPitch }).gatedBy { S.achSound && S.achSoundStyle == "Vanilla" })
        main.sub.add(SliderIntSetting("Sound Volume %", "", S::class.java, "achSoundVolume", 0, 200, 10).gatedBy { S.achSound })
        main.sub.add(SliderDoubleSetting("Sound Pitch", "", S::class.java, "achSoundPitch", 0.5, 2.0).gatedBy { S.achSound })
        main.sub.add(ToggleSetting("API Sync On Login", "One Hypixel profile pull per launch", S::class.java, "achApiSyncOnLogin"))
        main.sub.add(ButtonSetting("Sync Now", "Same as /fm ach sync", "Sync") { AchApiSync.sync(true) })
        main.sub.add(InputIntSetting("RNG Min Value", "Drops worth at least this count as RNG", { S.achRngMinValue }, { v -> S.achRngMinValue = v.coerceAtLeast(0) }))
        main.sub.add(ToggleSetting("Hide Untracked", "Hide ones FishMod can't track yet", S::class.java, "achHideUntracked"))
        col.features.add(main)

        val lb = main
        lb.sub.add(SubcategoryHeader("Leaderboard Board"))
        lb.sub.add(ToggleSetting("Leaderboard Board", "In-world top 10 of achievement points or secrets at a spot you set", S::class.java, "achLbEnabled"))
        lb.sub.add(LabelSetting("In-world top 10", "Shows within 48 blocks of the spot; /fm ach lb here [points|secrets] sets it to your feet"))
        lb.sub.add(InputDoubleSetting("Points X", "", { S.achPtsX }, { v -> S.achPtsX = v }))
        lb.sub.add(InputDoubleSetting("Points Y", "", { S.achPtsY }, { v -> S.achPtsY = v }))
        lb.sub.add(InputDoubleSetting("Points Z", "", { S.achPtsZ }, { v -> S.achPtsZ = v }))
        lb.sub.add(InputDoubleSetting("Secrets X", "", { S.achSecX }, { v -> S.achSecX = v }))
        lb.sub.add(InputDoubleSetting("Secrets Y", "", { S.achSecY }, { v -> S.achSecY = v }))
        lb.sub.add(InputDoubleSetting("Secrets Z", "", { S.achSecZ }, { v -> S.achSecZ = v }))
        lb.sub.add(SliderDoubleSetting("Scale", "", S::class.java, "achLbScale", 0.5, 4.0))
        lb.sub.add(ToggleSetting("Hub Only", "Only show the board while in the Hub", S::class.java, "achLbVillageOnly"))
        lb.sub.add(DropdownSetting("Area", "Only show in this area (Any = everywhere)", arrayOf("Any") + fishmod.utils.SkyblockLocation.values().map { it.label }.filter { it != "Unknown" }.toTypedArray(), { S.achLbArea }, { v -> S.achLbArea = v }))
        lb.sub.add(ButtonSetting("Points Board To Me", "Same as /fm ach lb here points", "Here") { AchLeaderboard.here(false) })
        lb.sub.add(ButtonSetting("Secrets Board To Me", "Same as /fm ach lb here secrets", "Here") { AchLeaderboard.here(true) })
        lb.sub.add(ButtonSetting("Submit Score", "Send your totals now", "Submit") { AchLeaderboard.submit(true) })

        refresh()
        return col
    }

    private var shownFor: Any? = null
    private var shownData: Any? = null
    private var shownSize = -1

    fun refresh() {
        summary?.let {
            val n = AchStore.data.unlocked.size
            if (it === shownFor && AchStore.data === shownData && n == shownSize) return
            shownFor = it; shownData = AchStore.data; shownSize = n
            val all = AchRegistry.ALL
            it.name = "${all.count { a -> AchEngine.unlocked(a) }}/${all.size} unlocked"
            it.description = "${AchEngine.points()}/${AchEngine.maxPoints()} AP"
        }
    }

    fun describe(name: String): String? = when (name) {
        "Achievements" -> "Unlock toasts, API sync, settings and the in-world leaderboard"
        else -> null
    }
}
