package fishmod.features.mining

import fishmod.shaded.practicalconfig.manager.ConfigValue

object MiningSettings {

    @ConfigValue @JvmField var miningMuteHeat: Boolean = false
    @ConfigValue @JvmField var miningMetalDetector: Boolean = false
    @ConfigValue @JvmField var miningMetalDetectorColor: Int = 0xFFFFFF55.toInt()
    @ConfigValue @JvmField var hollowsWaypoints: Boolean = false
    @ConfigValue @JvmField var hollowsWpStructures: Boolean = true
    @ConfigValue @JvmField var hollowsWpZones: Boolean = true
    @ConfigValue @JvmField var hollowsWpFairy: Boolean = true
    @ConfigValue @JvmField var hollowsWpDistance: Boolean = true
    @ConfigValue @JvmField var hollowsWpScale: Int = 100
    @ConfigValue @JvmField var hollowsMap: Boolean = false
    @ConfigValue @JvmField var hollowsMapZones: Boolean = true
    @ConfigValue @JvmField var hollowsMapX: Int = 5
    @ConfigValue @JvmField var hollowsMapY: Int = 100
    @ConfigValue @JvmField var hollowsMapScale: Double = 1.0
    @ConfigValue @JvmField var hollowsMapOpacity: Int = 60
    @ConfigValue @JvmField var foragingHoneyhive: Boolean = false
    @ConfigValue @JvmField var foragingHoneyhiveMin: Int = 60
    @ConfigValue @JvmField var foragingQueenBee: Boolean = true
    @ConfigValue @JvmField var foragingHideTreeGift: Boolean = false
    @ConfigValue @JvmField var miningGemDesyncFix: Boolean = false

    @ConfigValue @JvmField var miningNucleusBoxes: Boolean = false
    @ConfigValue @JvmField var miningNucleusFilled: Boolean = true
    @ConfigValue @JvmField var miningNucleusOpacity: Int = 35
    @ConfigValue @JvmField var miningNucleusOnlyInside: Boolean = true
    @ConfigValue @JvmField var miningNucleusAmber: Int = 0xFFFFAA00.toInt()
    @ConfigValue @JvmField var miningNucleusAmethyst: Int = 0xFFAA00AA.toInt()
    @ConfigValue @JvmField var miningNucleusTopaz: Int = 0xFFFFFF55.toInt()
    @ConfigValue @JvmField var miningNucleusJade: Int = 0xFF55FF55.toInt()
    @ConfigValue @JvmField var miningNucleusSapphire: Int = 0xFF55FFFF.toInt()

    @ConfigValue @JvmField var miningPity: Boolean = false
    @ConfigValue @JvmField var miningPityBreakdown: Boolean = false
    @ConfigValue @JvmField var miningPityShowChance: Boolean = true
    @ConfigValue @JvmField var miningPityGraceSec: Int = 30
    @ConfigValue @JvmField var miningPityPoints: Int = 0
    @ConfigValue @JvmField var miningPityBlocks: Int = 0
    @ConfigValue @JvmField var miningPityHudX: Int = 5
    @ConfigValue @JvmField var miningPityHudY: Int = 120
    @ConfigValue @JvmField var miningPityHudScale: Double = 1.0

    @ConfigValue @JvmField var miningGemLines: Boolean = false
    @ConfigValue @JvmField var miningGemPaths: Boolean = true
    @ConfigValue @JvmField var miningGemWaypoints: Boolean = true
    @ConfigValue @JvmField var miningGemLineWidth: Int = 3

    @ConfigValue @JvmField var miningFossilSolver: Boolean = false
    @ConfigValue @JvmField var miningFossilColor: Int = 0xFF55FF55.toInt()
    @ConfigValue @JvmField var miningFossilOpacity: Int = 55
    @ConfigValue @JvmField var miningFossilPercent: Boolean = true
    @ConfigValue @JvmField var miningFossilHudX: Int = 5
    @ConfigValue @JvmField var miningFossilHudY: Int = 40
    @ConfigValue @JvmField var miningFossilHudScale: Double = 1.0

    @ConfigValue @JvmField var miningHotmReminder: Boolean = false
    @ConfigValue @JvmField var miningProfit: Boolean = false
    @ConfigValue @JvmField var miningProfitMode: String = "Session"
    @ConfigValue @JvmField var miningProfitCategory: String = "Combined"
    @ConfigValue @JvmField var miningProfitSort: String = "Most Profit"
    @ConfigValue @JvmField var miningProfitLines: Int = 25
    @ConfigValue @JvmField var miningProfitPriceMode: String = "Sell Offer"
    @ConfigValue @JvmField var miningProfitShowPowder: Boolean = true
    @ConfigValue @JvmField var miningProfitShowSources: Boolean = true
    @ConfigValue @JvmField var miningProfitIgnoreKeys: Boolean = false
    @ConfigValue @JvmField var miningProfitAfkSec: Int = 60
    @ConfigValue @JvmField var miningProfitHudX: Int = 5
    @ConfigValue @JvmField var miningProfitHudY: Int = 160
    @ConfigValue @JvmField var miningProfitHudScale: Double = 1.0
    @ConfigValue @JvmField var miningProfitSplit: Boolean = false
    @ConfigValue @JvmField var mpMiningOn: Boolean = true
    @ConfigValue @JvmField var mpCorpseOn: Boolean = true
    @ConfigValue @JvmField var mpNucleusOn: Boolean = true
    @ConfigValue @JvmField var mpFossilOn: Boolean = true
    @ConfigValue @JvmField var mpChestOn: Boolean = true
    @ConfigValue @JvmField var mpMiningX: Int = 5
    @ConfigValue @JvmField var mpMiningY: Int = 160
    @ConfigValue @JvmField var mpMiningScale: Double = 1.0
    @ConfigValue @JvmField var mpCorpseX: Int = 5
    @ConfigValue @JvmField var mpCorpseY: Int = 160
    @ConfigValue @JvmField var mpCorpseScale: Double = 1.0
    @ConfigValue @JvmField var mpNucleusX: Int = 5
    @ConfigValue @JvmField var mpNucleusY: Int = 160
    @ConfigValue @JvmField var mpNucleusScale: Double = 1.0
    @ConfigValue @JvmField var mpFossilX: Int = 5
    @ConfigValue @JvmField var mpFossilY: Int = 160
    @ConfigValue @JvmField var mpFossilScale: Double = 1.0
    @ConfigValue @JvmField var mpChestX: Int = 200
    @ConfigValue @JvmField var mpChestY: Int = 160
    @ConfigValue @JvmField var mpChestScale: Double = 1.0

    @ConfigValue @JvmField var miningAbilityTitle: Boolean = true
    @ConfigValue @JvmField var miningAbilityTitleText: String = "§a{ability} Ready!"
    @ConfigValue @JvmField var miningAbilityTitleMs: Int = 1500
    @ConfigValue @JvmField var miningAbilitySound: Boolean = true
    @ConfigValue @JvmField var miningPickobulus: Boolean = true
    @ConfigValue @JvmField var miningPickobulusColor: Int = 0xFF55FFFF.toInt()
    @ConfigValue @JvmField var miningPickobulusOpacity: Int = 25
    @ConfigValue @JvmField var miningPickobulusHud: Boolean = true
    @ConfigValue @JvmField var miningPickobulusHudX: Int = 200
    @ConfigValue @JvmField var miningPickobulusHudY: Int = 40
    @ConfigValue @JvmField var miningPickobulusHudScale: Double = 1.0
    @ConfigValue @JvmField var miningAbilityHud: Boolean = true
    @ConfigValue @JvmField var miningAbilityHudX: Int = 200
    @ConfigValue @JvmField var miningAbilityHudY: Int = 10
    @ConfigValue @JvmField var miningAbilityHudScale: Double = 1.0
    @ConfigValue @JvmField var miningManiac: Boolean = true
    @ConfigValue @JvmField var miningManiacHudX: Int = 200
    @ConfigValue @JvmField var miningManiacHudY: Int = 100
    @ConfigValue @JvmField var miningManiacHudScale: Double = 1.0
    @ConfigValue @JvmField var miningSkyMall: Boolean = true
    @ConfigValue @JvmField var miningSkyMallPerk: String = ""
    @ConfigValue @JvmField var miningSkyMallHudX: Int = 200
    @ConfigValue @JvmField var miningSkyMallHudY: Int = 120
    @ConfigValue @JvmField var miningSkyMallHudScale: Double = 1.0

    @ConfigValue @JvmField var miningCommissions: Boolean = false
    @ConfigValue @JvmField var miningAbilities: Boolean = false
    @ConfigValue @JvmField var miningCommHud: Boolean = true
    @ConfigValue @JvmField var miningCommTitle: Boolean = true
    @ConfigValue @JvmField var miningCommTitleText: String = "§a§lCommission Complete!"
    @ConfigValue @JvmField var miningCommHighlight: Boolean = true
    @ConfigValue @JvmField var miningCommHighlightColor: Int = 0xFF55FF55.toInt()
    @ConfigValue @JvmField var miningCommHighlightOpacity: Int = 50
    @ConfigValue @JvmField var miningCommHudX: Int = 5
    @ConfigValue @JvmField var miningCommHudY: Int = 60
    @ConfigValue @JvmField var miningCommHudScale: Double = 1.0

    @ConfigValue @JvmField var miningPrecision: Boolean = false
    @ConfigValue @JvmField var miningPrecisionColor: Int = 0xFFFF5555.toInt()
    @ConfigValue @JvmField var miningPrecisionLookColor: Int = 0xFF55FF55.toInt()
    @ConfigValue @JvmField var miningPrecisionOpacity: Int = 40
    @ConfigValue @JvmField var miningChests: Boolean = false
    @ConfigValue @JvmField var miningChestLine: Boolean = true
    @ConfigValue @JvmField var miningChestColor: Int = 0xFFFFAA00.toInt()
    @ConfigValue @JvmField var miningChestOpacity: Int = 45
    @ConfigValue @JvmField var miningChestLineWidth: Int = 3

    @ConfigValue @JvmField var miningCorpseAnnounce: Boolean = false
    @ConfigValue @JvmField var miningCorpseFormat: String = "x: {x}, y: {y}, z: {z} | {type} Corpse"
    @ConfigValue @JvmField var miningCorpseLapis: Boolean = true
    @ConfigValue @JvmField var miningCorpseUmber: Boolean = true
    @ConfigValue @JvmField var miningCorpseTungsten: Boolean = true
    @ConfigValue @JvmField var miningCorpseVanguard: Boolean = true
    @ConfigValue @JvmField var miningShaftTitle: Boolean = false
    @ConfigValue @JvmField var miningShaftParty: Boolean = false
    @ConfigValue @JvmField var miningShaftFormat: String = "{type} | {corpses}"
    @ConfigValue @JvmField var miningShaftTitleMs: Int = 3000

    @ConfigValue @JvmField var miningFallenStar: Boolean = false

    @ConfigValue @JvmField var miningShaftTimer: Boolean = false
    @ConfigValue @JvmField var miningShaftTimerX: Int = 5
    @ConfigValue @JvmField var miningShaftTimerY: Int = 140
    @ConfigValue @JvmField var miningShaftTimerScale: Double = 1.0
    @ConfigValue @JvmField var scathaTracker: Boolean = false
    @ConfigValue @JvmField var scathaAlert: Boolean = true
    @ConfigValue @JvmField var scathaX: Int = 5
    @ConfigValue @JvmField var scathaY: Int = 170
    @ConfigValue @JvmField var scathaScale: Double = 1.0

    @ConfigValue @JvmField var miningScrap: Boolean = false
    @ConfigValue @JvmField var miningScrapX: Int = 5
    @ConfigValue @JvmField var miningScrapY: Int = 152
    @ConfigValue @JvmField var miningScrapScale: Double = 1.0

    @ConfigValue @JvmField var route: Boolean = false
    @ConfigValue @JvmField var routePoints: String = ""
    @ConfigValue @JvmField var routeRadius: Int = 3
    @ConfigValue @JvmField var routeShowNext: Boolean = true
    @ConfigValue @JvmField var routeShowNames: Boolean = true
    @ConfigValue @JvmField var routeShowNumbers: Boolean = false
    @ConfigValue @JvmField var routeColor: Int = 0xFF55FFFF.toInt()
}
