package fishmod.features.garden

import fishmod.shaded.practicalconfig.manager.ConfigValue

object GardenExtraSettings {

    @ConfigValue @JvmField var gardenJeff: Boolean = false
    @ConfigValue @JvmField var gardenJeffOrder: String = "Rarefinder, Vermin Vaporizer, Hypercharge, Cropshot, Overdrive, Evergreen, Mechamind, Quickdraw"
    @ConfigValue @JvmField var gardenJeffColor: Int = 0xFF55FF55.toInt()
    @ConfigValue @JvmField var gardenJeffHudX: Int = 5
    @ConfigValue @JvmField var gardenJeffHudY: Int = 100
    @ConfigValue @JvmField var gardenJeffHudScale: Double = 1.0

    @ConfigValue @JvmField var gardenCharmed: Boolean = false
    @ConfigValue @JvmField var gardenCharmedHeader: String = "Charmed"
    @ConfigValue @JvmField var gardenCharmedColor: Int = 0xFFFF55FF.toInt()
    @ConfigValue @JvmField var gardenCharmedHudX: Int = 5
    @ConfigValue @JvmField var gardenCharmedHudY: Int = 130
    @ConfigValue @JvmField var gardenCharmedHudScale: Double = 1.0

    @ConfigValue @JvmField var gardenCompUpgrades: Boolean = false
    @ConfigValue @JvmField var gardenCompUpgradesColor: Int = 0xFF55FF55.toInt()

    @ConfigValue @JvmField var gardenStereo: Boolean = false
    @ConfigValue @JvmField var gardenStereoActive: String = ""
    @ConfigValue @JvmField var gardenStereoColor: Int = 0xFF55FFFF.toInt()
    @ConfigValue @JvmField var gardenStereoHudX: Int = 200
    @ConfigValue @JvmField var gardenStereoHudY: Int = 120
    @ConfigValue @JvmField var gardenStereoHudScale: Double = 1.0

    @ConfigValue @JvmField var gardenGreenhouse: Boolean = false
    @ConfigValue @JvmField var gardenGreenhouseGoodColor: Int = 0xFF55FF55.toInt()
    @ConfigValue @JvmField var gardenGreenhouseBadColor: Int = 0xFFFF5555.toInt()
    @ConfigValue @JvmField var gardenGreenhouseHudX: Int = 200
    @ConfigValue @JvmField var gardenGreenhouseHudY: Int = 150
    @ConfigValue @JvmField var gardenGreenhouseHudScale: Double = 1.0

    @ConfigValue @JvmField var gardenMutationsLinkOn: Boolean = false
    @ConfigValue @JvmField var gardenMutationsUrl: String = "https://elitebot.dev/mutations"

    @ConfigValue @JvmField var gardenAnita: Boolean = false
    @ConfigValue @JvmField var gardenAnitaColor: Int = 0xFFFFAA00.toInt()

    @ConfigValue @JvmField var gardenPlotIcons: Boolean = false
    @ConfigValue @JvmField var gardenPlotIconColor: Int = 0xFFFFFFFF.toInt()
    @ConfigValue @JvmField var gardenPlotPrices: Boolean = false
    @ConfigValue @JvmField var gardenPlotCommands: Boolean = false
    @ConfigValue @JvmField var gardenPlotPanel: Boolean = false

    @ConfigValue @JvmField var gardenToolkitIcons: Boolean = false

    @ConfigValue @JvmField var gardenAngles: Boolean = false
    @ConfigValue @JvmField var gardenAnglesDecimals: Int = 2
    @ConfigValue @JvmField var gardenAnglesColor: Int = 0xFFFFAA00.toInt()
    @ConfigValue @JvmField var gardenAnglesHudX: Int = 5
    @ConfigValue @JvmField var gardenAnglesHudY: Int = 160
    @ConfigValue @JvmField var gardenAnglesHudScale: Double = 1.0

    @ConfigValue @JvmField var gardenBps: Boolean = false
    @ConfigValue @JvmField var gardenCropSpeed: Boolean = false
    @ConfigValue @JvmField var gardenBpsColor: Int = 0xFFFFAA00.toInt()
    @ConfigValue @JvmField var gardenBpsHudX: Int = 5
    @ConfigValue @JvmField var gardenBpsHudY: Int = 185
    @ConfigValue @JvmField var gardenBpsHudScale: Double = 1.0

    @ConfigValue @JvmField var gardenMantid: Boolean = false
    @ConfigValue @JvmField var gardenMantidColor: Int = 0xFF00AA00.toInt()
    @ConfigValue @JvmField var gardenMantidHudX: Int = 5
    @ConfigValue @JvmField var gardenMantidHudY: Int = 210
    @ConfigValue @JvmField var gardenMantidHudScale: Double = 1.0

    @ConfigValue @JvmField var gardenSprayAlert: Boolean = false
    @ConfigValue @JvmField var gardenSprayAlertSeconds: Int = 30
    @ConfigValue @JvmField var gardenSprayAlertColor: Int = 0xFFFF5555.toInt()

    @ConfigValue @JvmField var gardenPhantomleaf: Boolean = false
    @ConfigValue @JvmField var gardenDna: Boolean = false
    @ConfigValue @JvmField var gardenDnaColor: Int = 0x8055FF55.toInt()
    @ConfigValue @JvmField var gardenSkyMart: Boolean = false
    @ConfigValue @JvmField var gardenSkyMartColor: Int = 0xFFAAAAAA.toInt()
}
