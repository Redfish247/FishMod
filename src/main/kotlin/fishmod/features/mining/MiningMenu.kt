package fishmod.features.mining

import fishmod.compat.showScreen
import fishmod.features.FishModScreen.ButtonSetting
import fishmod.features.FishModScreen.ColorPickerSetting
import fishmod.features.FishModScreen.Column
import fishmod.features.FishModScreen.DropdownSetting
import fishmod.features.FishModScreen.Feature
import fishmod.features.FishModScreen.InputSetting
import fishmod.features.FishModScreen.SliderIntSetting
import fishmod.features.FishModScreen.SubcategoryHeader
import fishmod.features.FishModScreen.ToggleSetting
import fishmod.features.mining.MiningSettings as S

object MiningMenu {

    fun column(): Column {
        val col = Column("Mining")

        val nuc = Feature("Crystal Nucleus Highlights", S::class.java, "miningNucleusBoxes")
        nuc.sub.add(ToggleSetting("Only In Nucleus", "Hide unless you're in the Crystal Nucleus area", S::class.java, "miningNucleusOnlyInside"))
        nuc.sub.add(ToggleSetting("Filled", "Fill the boxes, not just outline", S::class.java, "miningNucleusFilled"))
        nuc.sub.add(SliderIntSetting("Fill Opacity %", "", S::class.java, "miningNucleusOpacity", 5, 100).gatedBy { S.miningNucleusFilled })
        nuc.sub.add(ColorPickerSetting("Amber", "", S::class.java, "miningNucleusAmber"))
        nuc.sub.add(ColorPickerSetting("Amethyst", "", S::class.java, "miningNucleusAmethyst"))
        nuc.sub.add(ColorPickerSetting("Topaz", "", S::class.java, "miningNucleusTopaz"))
        nuc.sub.add(ColorPickerSetting("Jade", "", S::class.java, "miningNucleusJade"))
        nuc.sub.add(ColorPickerSetting("Sapphire", "", S::class.java, "miningNucleusSapphire"))
        col.features.add(nuc)

        val hwp = Feature("Crystal Hollows Waypoints", S::class.java, "hollowsWaypoints")
        hwp.sub.add(SubcategoryHeader("Structures are learned as you walk into them (Hollows layouts are random per lobby)"))
        hwp.sub.add(ToggleSetting("Structures", "Precursor City, Mines of Divan, Khazad-dum, Jungle Temple, Goblin Queen's Den, Dragon's Lair, Nucleus, King Yolkar, Odawa, Corleone, Bal", S::class.java, "hollowsWpStructures"))
        hwp.sub.add(ToggleSetting("Fairy Grotto", "", S::class.java, "hollowsWpFairy"))
        hwp.sub.add(ToggleSetting("Zone Labels", "Jungle, Mithril Deposits, Goblin Holdout, Precursor Remnants labels in the world", S::class.java, "hollowsWpZones"))
        hwp.sub.add(ToggleSetting("Show Distance", "", S::class.java, "hollowsWpDistance"))
        hwp.sub.add(SliderIntSetting("Label Size %", "", S::class.java, "hollowsWpScale", 50, 250, 10))
        col.features.add(hwp)

        val hmap = Feature("Crystal Hollows Map", S::class.java, "hollowsMap")
        hmap.sub.add(SubcategoryHeader("Minimap HUD of the whole Hollows (drag with Edit HUD)"))
        hmap.sub.add(0, fishmod.features.FishHudEditor.editButton("Hollows Map"))
        hmap.sub.add(ToggleSetting("Show Zones", "Tint the four regional zones", S::class.java, "hollowsMapZones"))
        hmap.sub.add(SliderIntSetting("Background Opacity %", "", S::class.java, "hollowsMapOpacity", 0, 100, 5))
        col.features.add(hmap)

        val pity = Feature("Mineshaft Pity Display", S::class.java, "miningPity")
        pity.sub.add(SliderIntSetting("Grace After Shaft (s)", "Don't count blocks this long after entering a shaft", S::class.java, "miningPityGraceSec", 0, 120, 5))
        pity.sub.add(ToggleSetting("Show Chance", "", S::class.java, "miningPityShowChance"))
        pity.sub.add(ToggleSetting("Blocks Left Breakdown", "Blocks of each type until pity", S::class.java, "miningPityBreakdown"))
        pity.sub.add(ButtonSetting("Reset Counter", "", "Reset") { S.miningPityPoints = 0; S.miningPityBlocks = 0 })
        col.features.add(pity)

        val gem = Feature("Commission Gemstone Lines", S::class.java, "miningGemLines")
        gem.sub.add(ToggleSetting("Waypoints", "A marker with the gem name and distance at the spot, without any line", S::class.java, "miningGemWaypoints"))
        gem.sub.add(ToggleSetting("Walking Paths", "Lines along the tunnels to the nearest spot for each gem (SkyHanni map)", S::class.java, "miningGemPaths"))
        gem.sub.add(SliderIntSetting("Line Width", "", S::class.java, "miningGemLineWidth", 1, 10))
        col.features.add(gem)

        val fossil = Feature("Fossil Excavator Solver", S::class.java, "miningFossilSolver")
        fossil.sub.add(0, fishmod.features.FishHudEditor.editButton("Fossil Solver"))
        fossil.sub.add(ColorPickerSetting("Highlight Color", "", S::class.java, "miningFossilColor"))
        fossil.sub.add(SliderIntSetting("Highlight Opacity %", "", S::class.java, "miningFossilOpacity", 10, 100))
        fossil.sub.add(ToggleSetting("Show Chance", "Fossil chance on the slot", S::class.java, "miningFossilPercent"))
        col.features.add(fossil)

        val profit = Feature("Mining Profit Tracker", S::class.java, "miningProfit")
        profit.sub.add(ToggleSetting("Separate HUDs", "One HUD per category, each only where it happens (move them in the HUD editor)", S::class.java, "miningProfitSplit"))
        profit.sub.add(ToggleSetting("Mining HUD", "Separate HUDs: Dwarven Mines and Glacite", S::class.java, "mpMiningOn"))
        profit.sub.add(ToggleSetting("Corpses HUD", "Separate HUDs: Mineshafts", S::class.java, "mpCorpseOn"))
        profit.sub.add(ToggleSetting("Nucleus HUD", "Separate HUDs: inside the Crystal Nucleus", S::class.java, "mpNucleusOn"))
        profit.sub.add(ToggleSetting("Fossil HUD", "Separate HUDs: Glacite Tunnels", S::class.java, "mpFossilOn"))
        profit.sub.add(ToggleSetting("Powder Chests HUD", "Separate HUDs: Crystal Hollows", S::class.java, "mpChestOn"))
        profit.sub.add(DropdownSetting("Category", "", MiningProfitTracker.CATEGORIES, { S.miningProfitCategory }, { v -> S.miningProfitCategory = v }))
        profit.sub.add(DropdownSetting("Sort", "", MiningProfitTracker.SORTS, { S.miningProfitSort }, { v -> S.miningProfitSort = v }))
        profit.sub.add(DropdownSetting("Tracker", "", arrayOf("Session", "Total"), { S.miningProfitMode }, { v -> S.miningProfitMode = v }))
        profit.sub.add(SliderIntSetting("Visible Lines", "Scroll over the HUD in your inventory for the rest", S::class.java, "miningProfitLines", 5, 25))
        profit.sub.add(ToggleSetting("Show Powder", "", S::class.java, "miningProfitShowPowder"))
        profit.sub.add(ToggleSetting("Show Sources", "Per-source counts after merged items", S::class.java, "miningProfitShowSources"))
        profit.sub.add(ToggleSetting("Ignore Key Cost", "Count corpse keys as free, e.g. when you craft them yourself", S::class.java, "miningProfitIgnoreKeys"))
        profit.sub.add(DropdownSetting("Bazaar Price", "", arrayOf("Sell Offer", "Insta Sell", "NPC"), { S.miningProfitPriceMode }, { v -> S.miningProfitPriceMode = v }))
        profit.sub.add(SliderIntSetting("AFK Timeout (s)", "", S::class.java, "miningProfitAfkSec", 10, 900, 5))
        profit.sub.add(ButtonSetting("Reset Session", "", "Reset") { MiningProfitTracker.resetSession() })
        profit.sub.add(ButtonSetting("Reset Total", "", "Reset") { MiningProfitTracker.resetTotal() })
        col.features.add(profit)

        val ab = Feature("Mining Abilities", S::class.java, "miningAbilities")
        ab.sub.add(SubcategoryHeader("Ability Ready Title"))
        ab.sub.add(ToggleSetting("Ready Title", "Title when a pickaxe ability is off cooldown", S::class.java, "miningAbilityTitle"))
        ab.sub.add(InputSetting("Title Text", "{ability} = ability name", S::class.java, "miningAbilityTitleText").gatedBy { S.miningAbilityTitle })
        ab.sub.add(SliderIntSetting("Title Time (ms)", "", S::class.java, "miningAbilityTitleMs", 500, 5000, 100).gatedBy { S.miningAbilityTitle })
        ab.sub.add(ToggleSetting("Sound", "", S::class.java, "miningAbilitySound").gatedBy { S.miningAbilityTitle })
        ab.sub.add(SubcategoryHeader("Pickobulus"))
        ab.sub.add(ToggleSetting("Pickobulus Overlay", "Outline the blocks Pickobulus will break", S::class.java, "miningPickobulus"))
        ab.sub.add(ToggleSetting("Pickobulus HUD", "Block count by type", S::class.java, "miningPickobulusHud"))
        ab.sub.add(ColorPickerSetting("Overlay Color", "", S::class.java, "miningPickobulusColor").gatedBy { S.miningPickobulus })
        ab.sub.add(SliderIntSetting("Fill Opacity %", "0 = outline only", S::class.java, "miningPickobulusOpacity", 0, 100).gatedBy { S.miningPickobulus })
        ab.sub.add(SubcategoryHeader("Other"))
        ab.sub.add(ToggleSetting("Ability Cooldown HUD", "Every pickaxe ability in your tab list, ready or cooldown", S::class.java, "miningAbilityHud"))
        ab.sub.add(ToggleSetting("Maniac Miner HUD", "Blocks broken during Maniac Miner", S::class.java, "miningManiac"))
        ab.sub.add(ToggleSetting("SkyMall HUD", "Current SkyMall perk (from chat)", S::class.java, "miningSkyMall"))
        ab.sub.add(0, fishmod.features.FishHudEditor.editButton("Ability Cooldowns", "SkyMall", "Pickobulus", "Maniac Miner"))
        col.features.add(ab)

        val comm = Feature("Commissions", S::class.java, "miningCommissions")
        comm.sub.add(ToggleSetting("Commission HUD", "Current commissions from the tab list", S::class.java, "miningCommHud"))
        comm.sub.add(ToggleSetting("Completed Title", "", S::class.java, "miningCommTitle"))
        comm.sub.add(InputSetting("Title Text", "", S::class.java, "miningCommTitleText").gatedBy { S.miningCommTitle })
        comm.sub.add(ToggleSetting("Highlight Completed", "In the Commissions menu", S::class.java, "miningCommHighlight"))
        comm.sub.add(ColorPickerSetting("Highlight Color", "", S::class.java, "miningCommHighlightColor").gatedBy { S.miningCommHighlight })
        comm.sub.add(SliderIntSetting("Highlight Opacity %", "", S::class.java, "miningCommHighlightOpacity", 10, 100).gatedBy { S.miningCommHighlight })
        col.features.add(comm)

        val precision = Feature("Precision Mining Helper", S::class.java, "miningPrecision")
        precision.sub.add(ColorPickerSetting("Color", "", S::class.java, "miningPrecisionColor"))
        precision.sub.add(ColorPickerSetting("Looking Color", "When your crosshair is on it", S::class.java, "miningPrecisionLookColor"))
        precision.sub.add(SliderIntSetting("Opacity %", "", S::class.java, "miningPrecisionOpacity", 5, 100))
        col.features.add(precision)

        val chest = Feature("Powder Chest Overlay", S::class.java, "miningChests")
        chest.sub.add(ToggleSetting("Line", "Line to the closest chest", S::class.java, "miningChestLine"))
        chest.sub.add(ColorPickerSetting("Color", "", S::class.java, "miningChestColor"))
        chest.sub.add(SliderIntSetting("Opacity %", "", S::class.java, "miningChestOpacity", 5, 100))
        chest.sub.add(SliderIntSetting("Line Width", "", S::class.java, "miningChestLineWidth", 1, 10).gatedBy { S.miningChestLine })
        col.features.add(chest)

        val corpse = Feature("Corpse Announcer", S::class.java, "miningCorpseAnnounce")
        corpse.sub.add(InputSetting("Message", "{x} {y} {z} {type}", S::class.java, "miningCorpseFormat"))
        corpse.sub.add(ToggleSetting("Lapis", "", S::class.java, "miningCorpseLapis"))
        corpse.sub.add(ToggleSetting("Umber", "", S::class.java, "miningCorpseUmber"))
        corpse.sub.add(ToggleSetting("Tungsten", "", S::class.java, "miningCorpseTungsten"))
        corpse.sub.add(ToggleSetting("Vanguard", "", S::class.java, "miningCorpseVanguard"))
        col.features.add(corpse)

        val shaft = Feature("Mineshaft Announce", S::class.java, "miningShaftTitle")
        shaft.sub.add(ToggleSetting("Party Message", "Tell party the shaft type and corpses", S::class.java, "miningShaftParty"))
        shaft.sub.add(InputSetting("Format", "{type} {corpses}, e.g. Ruby 2 | 2L 1U", S::class.java, "miningShaftFormat"))
        shaft.sub.add(SliderIntSetting("Title Time (ms)", "", S::class.java, "miningShaftTitleMs", 500, 8000, 100))
        col.features.add(shaft)

        col.features.add(Feature("Fallen Star Alert", S::class.java, "miningFallenStar"))
        col.features.add(Feature("Mineshaft Timer", S::class.java, "miningShaftTimer"))
        col.features.add(Feature("HOTM Upgrade Reminder", S::class.java, "miningHotmReminder"))
        col.features.add(Feature("Scrap Tracker", S::class.java, "miningScrap"))

        val md = Feature("Metal Detector Solver", S::class.java, "miningMetalDetector")
        md.sub.add(ColorPickerSetting("Color", "", S::class.java, "miningMetalDetectorColor"))
        col.features.add(md)
        col.features.add(Feature("Mute High Heat", S::class.java, "miningMuteHeat"))
        col.features.add(Feature("Gemstone Desync Fix", S::class.java, "miningGemDesyncFix"))
        val ghost = Feature("Ghost Counter", fishmod.features.slayer.BossToolsSettings::class.java, "ghostCounter")
        ghost.sub.add(ButtonSetting("Reset Counts", "", "Reset") { GhostCounter.reset() })
        col.features.add(ghost)
        val scatha = Feature("Scatha Tracker", S::class.java, "scathaTracker")
        scatha.sub.add(ToggleSetting("Spawn Alerts", "Title and sound on worm, Scatha and pet drop", S::class.java, "scathaAlert"))
        scatha.sub.add(ButtonSetting("Reset Counts", "", "Reset") { ScathaTracker.reset() })
        col.features.add(scatha)

        val route = Feature("Waypoint Routes", S::class.java, "route")
        route.sub.add(SubcategoryHeader("Named routes, auto-load per area. /fm routes list|load|record|import|export|skip|back|free|area|delete"))
        route.sub.add(ButtonSetting("Route Browser", "Browse, load, rename, import and export routes (/fm routes gui)", "Open") { net.minecraft.client.Minecraft.getInstance().let { mc -> mc.schedule { mc.showScreen(RouteBrowserScreen()) } } })
        route.sub.add(ButtonSetting("Import From Clipboard", "ColeWeight/Skytils JSON or x y z lines; becomes a new route", "Import") { OrderedWaypoints.import(null) })
        route.sub.add(ButtonSetting("Export To Clipboard", "Loaded route as ColeWeight JSON", "Export") { OrderedWaypoints.export() })
        route.sub.add(ButtonSetting("List Routes", "", "List") { OrderedWaypoints.list() })
        route.sub.add(ButtonSetting("Add Point Here", "Adds the block under you", "Add") { OrderedWaypoints.addHere() })
        route.sub.add(ButtonSetting("Remove Last Point", "", "Remove") { OrderedWaypoints.removeLast() })
        route.sub.add(ButtonSetting("Restart Route", "", "Restart") { OrderedWaypoints.index = 0 })
        route.sub.add(ButtonSetting("Clear Route", "", "Clear") { OrderedWaypoints.clear() })
        route.sub.add(SliderIntSetting("Reach Radius", "", S::class.java, "routeRadius", 1, 10))
        route.sub.add(ToggleSetting("Show Next Point", "", S::class.java, "routeShowNext"))
        route.sub.add(ToggleSetting("Point Names", "Names you gave points, shown above them", S::class.java, "routeShowNames"))
        route.sub.add(ToggleSetting("Point Numbers", "#1, #2... above points without a name", S::class.java, "routeShowNumbers"))
        route.sub.add(ColorPickerSetting("Color", "", S::class.java, "routeColor"))
        col.features.add(route)

        return col
    }

    fun describe(name: String): String? = when (name) {
        "Crystal Hollows Waypoints" -> "Waypoints for key Hollows structures and zone labels"
        "Crystal Hollows Map" -> "Minimap HUD of the Hollows zones and structures"
        "Crystal Nucleus Highlights" ->"Boxes where each crystal is placed in the Nucleus"
        "Mineshaft Pity Display" -> "Pity counter HUD in the Glacite Tunnels"
        "Commission Gemstone Lines" -> "Lines to gemstones your commissions want"
        "Fossil Excavator Solver" -> "Highlights the best slot to excavate"
        "Mining Profit Tracker" -> "Corpses, mining, fossils, nucleus and chest profit"
        "Mining Abilities" -> "Ready title, Pickobulus overlay, Maniac Miner, SkyMall"
        "Commissions" -> "Commission HUD, completed title and menu highlight"
        "Precision Mining Helper" -> "Highlights the precision mining particle spot on the block you mine"
        "Powder Chest Overlay" -> "Boxes on treasure chests with a despawn timer, line to the closest"
        "Corpse Announcer" -> "Party chat once per corpse you see in a mineshaft"
        "HOTM Upgrade Reminder" -> "Chat and title once when you can afford a HOTM perk upgrade (open the HOTM menu to refresh costs)"
        "Mineshaft Timer" -> "HUD with time spent in the current mineshaft"
        "Scrap Tracker" -> "HUD counting Suspicious Scraps found in the current mineshaft"
        "Waypoint Routes" -> "Your own route of points, walked in order (works anywhere)"
        "Metal Detector Solver" -> "Mines of Divan: stand still with the detector to narrow down the treasure spot"
        "Ghost Counter" -> "The Mist HUD: ghost kills (needs Bestiary tab widget), kills/h, sorrows, bags of cash, MF drops"
        "Scatha Tracker" -> "Crystal Hollows HUD: worm spawn cooldown, worm and Scatha kills, Scatha pet drops, spawn alerts"
        "Mute High Heat" -> "Crystal Hollows: mute the panting sound at 90+ heat"
        "Gemstone Desync Fix" -> "Lone gemstone panes keep their full shape so mining them doesn't desync (restart world to apply)"
        "Honeyhive Reminder" -> "Torrhus Canyon: chat reminder when honeyhives can be looted again"
        "Hide Tree Gift" -> "Hides the TREE GIFT chat block (rewards and bonus gifts) after a tree is cut"
        "Fallen Star Alert" -> "Title with the location when a Fallen Star crashes"
        "Mineshaft Announce" -> "Title (and party message) with shaft type and corpses"
        else -> null
    }
}
