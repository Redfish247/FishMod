package fishmod.features.fishing

import fishmod.features.hunting.FusionKeys

import fishmod.features.FishModScreen.Column
import fishmod.features.FishModScreen.Feature
import fishmod.features.FishModScreen.SliderIntSetting
import fishmod.features.FishModScreen.ToggleSetting
import fishmod.features.fishing.FishingSettings as S

object FishingMenu {

    fun column(): Column {
        val col = Column("Fishing")

        val core = Feature("Fishing", S::class.java, "fishing")
        core.sub.add(ToggleSetting("Any Area", "Detect catches in every world, not just fishing worlds", S::class.java, "fishingAnyArea"))
        core.sub.add(ToggleSetting("Debug Catch Log", "Print each detected catch or drop to chat", S::class.java, "fishingDebug"))
        core.sub.add(0, fishmod.features.FishHudEditor.editButton("Fishing Sea Creatures", "Fishing Profit", "Fishing Efficiency", "Barn Fishing Timer", "Fishing Festival", "Fishing Area Tracker"))
        col.features.add(core)
        col.features.add(Feature("Current Bait HUD", FishingWorldSettings::class.java, "baitHud"))
        run {
            val f = Feature("Bobbin and Legion Hud", FishingWorldSettings::class.java, "bobbinLegionEnabled")
            f.sub.add(0, fishmod.features.FishHudEditor.editButton("Bobbin Time", "Legion"))
            f.sub.add(ToggleSetting("Bobbin Time Bobbers", "HUD with the bobbers within 10 blocks (Bobbin' Time armor)", FishingWorldSettings::class.java, "bobbinHud"))
            f.sub.add(ToggleSetting("Legion Players", "HUD with the players within 30 blocks (Legion armor)", FishingWorldSettings::class.java, "legionHud"))
            f.sub.add(ToggleSetting("Only With Armor Perk", "Hide the HUDs unless your armor has the perk", FishingWorldSettings::class.java, "overlayNeedArmor"))
            col.features.add(f)
        }
        col.features.add(Feature("Lilypad Size", FishingWorldSettings::class.java, "lilypadSize"))
        col.features.add(Feature("Rod Cast Timer", FishingWorldSettings::class.java, "rodTimer"))
        col.features.add(Feature("Golden Fish Timer", FishingWorldSettings::class.java, "goldenFishTimer"))
        val totem = Feature("Totem of Corruption Overlay", FishingWorldSettings::class.java, "totemOverlay")
        totem.sub.add(ToggleSetting("Range Ring", "Draw the 16-block effect radius", FishingWorldSettings::class.java, "totemRing"))
        totem.sub.add(SliderIntSetting("Max Distance", "Only track totems this close", { FishingWorldSettings.totemDistance }, { FishingWorldSettings.totemDistance = it }, 5, 64))
        totem.sub.add(fishmod.features.FishModScreen.ColorPickerSetting("Ring Color", "", FishingWorldSettings::class.java, "totemColor"))
        col.features.add(totem)
        val gb = Feature("Geyser Box", FishingWorldSettings::class.java, "geyserBox")
        gb.sub.add(fishmod.features.FishModScreen.ColorPickerSetting("Color", "", FishingWorldSettings::class.java, "geyserColor"))
        col.features.add(gb)
        val sk = Feature("Sulphur Skitter Box", FishingWorldSettings::class.java, "skitterBox")
        sk.sub.add(ToggleSetting("Filled", "Fill the box instead of outline only", FishingWorldSettings::class.java, "skitterFilled"))
        sk.sub.add(fishmod.features.FishModScreen.ColorPickerSetting("Color", "", FishingWorldSettings::class.java, "skitterColor"))
        col.features.add(sk)
        col.features.add(Feature("Sea Creature Kill Timer", FishingWorldSettings::class.java, "scKillTimer"))
        val cap = Feature("Sea Creature Cap Warning", FishingWorldSettings::class.java, "scCap")
        cap.sub.add(SliderIntSetting("Cap", "Alive creatures that trigger the warning", { FishingWorldSettings.scCapMax }, { FishingWorldSettings.scCapMax = it }, 1, 60))
        cap.sub.add(ToggleSetting("Server Count", "Also count every sea creature near you against the server cap", FishingWorldSettings::class.java, "scServerCap"))
        cap.sub.add(SliderIntSetting("Server Cap", "", { FishingWorldSettings.scServerMax }, { FishingWorldSettings.scServerMax = it }, 10, 60))
        cap.sub.add(ToggleSetting("Count HUD", "Show your alive creature count", FishingWorldSettings::class.java, "scCapHud"))
        cap.sub.add(0, fishmod.features.FishHudEditor.editButton("Sea Creature Count"))
        cap.sub.add(fishmod.features.FishModScreen.SoundSearchSetting("Sound", "", { FishingWorldSettings.scCapSound }, { v -> FishingWorldSettings.scCapSound = v }, { 100 }))
        col.features.add(cap)
        col.features.add(Feature("Trophy Fish HUD", FishingWorldSettings::class.java, "trophyHud"))

        FishingAlerts.addMenu(col)
        FishingTrackers.addMenu(col)
        FishingWorld.addMenu(col)
        return col
    }

    fun huntingColumn(): Column {
        val col = Column("Hunting & Foraging")
        val shards = Feature("Shard Tracker", FishingWorldSettings::class.java, "shardTracker")
        shards.sub.add(ToggleSetting("Reset On World Change", "Clear the counts when you change servers", FishingWorldSettings::class.java, "shardTrackerResetOnSwap"))
        shards.sub.add(SliderIntSetting("Rows", "How many shard types to list", { FishingWorldSettings.shardTrackerRows }, { FishingWorldSettings.shardTrackerRows = it }, 1, 20))
        shards.sub.add(ToggleSetting("Show Profit", "Bazaar value of the shards and coins per hour", FishingWorldSettings::class.java, "shardTrackerProfit"))
        col.features.add(shards)
        val ft = Feature("Foraging Tracker", FishingWorldSettings::class.java, "foragingTracker")
        ft.sub.add(ToggleSetting("Reset On World Change", "Clear the session when you change servers", FishingWorldSettings::class.java, "foragingTrackerResetOnSwap"))
        ft.sub.add(SliderIntSetting("Rows", "How many items to list", { FishingWorldSettings.foragingTrackerRows }, { FishingWorldSettings.foragingTrackerRows = it }, 1, 20))
        col.features.add(ft)
        val tc = Feature("Treecapitator Cooldown", FishingWorldSettings::class.java, "treecapTimer")
        tc.sub.add(SliderIntSetting("Cooldown (ms)", "Length of the axe cooldown", { FishingWorldSettings.treecapCooldownMs }, { FishingWorldSettings.treecapCooldownMs = it }, 200, 3000, 100))
        col.features.add(tc)
        val fk = Feature("Fusion Keybinds", FishingWorldSettings::class.java, "fusionKeys")
        fk.sub.add(fishmod.features.FishModScreen.KeybindSetting("Repeat Fusion", "Clicks Repeat Previous Fusion in the Fusion Box", { FusionKeys.repeat }))
        fk.sub.add(fishmod.features.FishModScreen.KeybindSetting("Confirm", "Clicks the green confirm button", { FusionKeys.confirm }))
        fk.sub.add(fishmod.features.FishModScreen.KeybindSetting("Cancel", "Clicks the red cancel button", { FusionKeys.cancel }))
        fk.sub.add(0, fishmod.features.FishHudEditor.editButton("Fusion: Repeat", "Fusion: Confirm", "Fusion: Cancel"))
        col.features.add(fk)
        col.features.add(Feature("Mute Phantoms", FishingWorldSettings::class.java, "mutePhantoms"))
        val cb = Feature("Cinderbat Highlight", FishingWorldSettings::class.java, "cinderbatHighlight")
        cb.sub.add(fishmod.features.FishModScreen.ColorPickerSetting("Color", "", FishingWorldSettings::class.java, "cinderbatColor"))
        col.features.add(cb)
        val ib = Feature("Invisibug Highlight", FishingWorldSettings::class.java, "invisibugHighlight")
        ib.sub.add(fishmod.features.FishModScreen.ColorPickerSetting("Color", "", FishingWorldSettings::class.java, "invisibugColor"))
        col.features.add(ib)
        val la = Feature("Lasso Reel Alert", FishingWorldSettings::class.java, "lassoAlert")
        la.sub.add(fishmod.features.FishModScreen.SoundSearchSetting("Sound", "", { FishingWorldSettings.lassoSound }, { v -> FishingWorldSettings.lassoSound = v }, { 100 }))
        la.sub.add(ToggleSetting("Show Popup", "Off = sound only", FishingWorldSettings::class.java, "lassoPopup"))
        col.features.add(la)
        val hive = Feature("Honeyhive Reminder", fishmod.features.mining.MiningSettings::class.java, "foragingHoneyhive")
        hive.sub.add(fishmod.features.FishModScreen.SliderIntSetting("Remind After (min)", "Minutes after you loot a honeyhive", fishmod.features.mining.MiningSettings::class.java, "foragingHoneyhiveMin", 5, 180))
        hive.sub.add(ToggleSetting("Queen Bee Title", "Title when a Queen Bee refills the hive", fishmod.features.mining.MiningSettings::class.java, "foragingQueenBee"))
        col.features.add(hive)
        col.features.add(Feature("Hide Tree Gift", fishmod.features.mining.MiningSettings::class.java, "foragingHideTreeGift"))
        return col
    }

    fun describe(name: String): String? = FishingAlerts.describe(name) ?: FishingTrackers.describe(name) ?: FishingWorld.describe(name) ?: when (name) {
        "Bobbin and Legion Hud" -> "Bobber count (Bobbin' Time) and nearby player count (Legion) HUDs"
        "Lilypad Size" -> "Lotus Atoll: size of a lilypad as a percent, shown for 5s after it changes"
        "Rod Cast Timer" -> "Shows how long your rod has been cast, above the bobber"
        "Current Bait HUD" -> "Bait in your last hotbar slot and how much is left"
        "Shard Tracker" -> "Shard profit HUD: time, shards/hour, captures and bazaar value; shows for 60s after a shard"
        "Foraging Tracker" -> "Logs and drops per hour plus coin value while chopping trees"
        "Treecapitator Cooldown" -> "HUD with the Treecapitator / foraging axe cooldown while you hold one"
        "Totem of Corruption Overlay" -> "HUD with the nearest totem's time left and owner, plus its range ring"
        "Geyser Box" -> "Blazing Volcano: box the active geyser area for Sulphur trophy fish"
        "Sulphur Skitter Box" -> "Crimson Isle: box the 4-block range around the nearest sponge"
        "Sea Creature Kill Timer" -> "Chat line with how long each of your sea creatures took to die"
        "Sea Creature Cap Warning" -> "Title and sound when your alive sea creatures reach the cap"
        "Trophy Fish HUD" -> "Session trophy fish caught per fish and tier"
        "Fusion Keybinds" -> "One key = one click on Repeat, Confirm or Cancel in the fusion menu you opened"
        "Mute Phantoms" -> "Silence phantom sounds on Galatea and the Safari"
        "Cinderbat Highlight" -> "Box the Cinderbats on the Crimson Isle"
        "Invisibug Highlight" -> "Box Invisibugs on Moonglade Marsh from their particle trail"
        "Lasso Reel Alert" -> "Title and sound when your lassoed mob shows REEL"
        "Golden Fish Timer" -> "Lava fishing HUD: spawn window, hits and despawn countdown for the Golden Fish"
        "Fishing" -> "Master switch for all fishing features (all off by default)"
        else -> null
    }
}
