package fishmod.features.hud

import fishmod.features.FishHudEditor
import fishmod.features.HudExample
import fishmod.features.HudPreview
import fishmod.compat.curScreen

import fishmod.features.hud.RarityTier
import fishmod.utils.HypixelApi
import fishmod.utils.SkyblockLocation
import fishmod.utils.TabListCache
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.ItemTools
import fishmod.utils.debug.FishDiag
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import java.util.regex.Pattern

private val TRAILING_PUNCT_RE = Regex("[!.]+$")

object PetHud {

    private val TAB_NAME_LINE: Pattern = Pattern.compile("\\[Lvl\\s*(\\d+)\\]\\s+(.+)")

    private val AUTOPET_PAT: Pattern = Pattern.compile("Autopet equipped your \\[Lvl\\s*(\\d+)\\]\\s*(.+?)!")
    private val SUMMON_PAT: Pattern = Pattern.compile("You summoned your\\s+(.+?)!")
    private val LOADOUT_EQUIP_PAT: Pattern = Pattern.compile("^You equipped (.+)!$")

    private val PET_ITEM_NAME: Pattern = Pattern.compile("\\[Lvl\\s*(\\d+)\\]\\s*(.+)")
    private val PROGRESS_PAT: Pattern = Pattern.compile("Progress to Level \\d+:\\s*([\\d.]+)%")
    private val PROGRESS_XP_PAT: Pattern = Pattern.compile("([\\d.,]+)\\s*/\\s*([\\d.,]+[KMB]?)")

    @JvmField
    var debugDumpPetLines = false

    private val TAB_OVERFLOW_XP: Pattern = Pattern.compile("\\+([\\d.,]+[KMB]?)\\s*XP")

    @JvmStatic fun activePetName(): String? = petName
    @JvmStatic fun activePetLevel(): Int = petLevel
    @JvmStatic fun activePetRarity(): RarityTier = petRarity

    private var petName: String? = null
    private var petRarity: RarityTier = RarityTier.NONE
    private var petLevel = -1
    private var petOverflowLevel = -1
    private var petMaxed = false
    private var forceScanTicks = 0
    private var pendingXp = 0.0
    private var lastXpAt = 0L
    private var tickCount = 0

    private var xpCurrent = -1.0
    private var xpNext = -1.0
    private var xpPct = -1f

    private var lastTabUpdate = 0L

    private const val API_REFRESH_MS = 60_000L
    private var lastApiFetchAt = 0L
    private var apiFetchInFlight = false

    private const val CHAT_TRUST_WINDOW_MS = 15_000L
    private var lastChatPetName: String? = null
    private var lastChatPetChangeAt = 0L

    private const val TAB_CLOBBER_GUARD_MS = 2_000L

    private val SKILL_XP_BAR: Pattern = Pattern.compile(
            "\\+\\s*([\\d,.]+)\\s+(Farming|Mining|Combat|Foraging|Fishing|Enchanting|Alchemy|Carpentry|Runecrafting|Taming)\\b")
    private val PET_SKILL: Map<String, String> = java.util.Map.ofEntries(
        java.util.Map.entry("Elephant", "Farming"),
        java.util.Map.entry("Rabbit", "Farming"),
        java.util.Map.entry("Bee", "Farming"),
        java.util.Map.entry("Mooshroom Cow", "Farming"),
        java.util.Map.entry("Slug", "Farming"),
        java.util.Map.entry("Hedgehog", "Farming"),
        java.util.Map.entry("Chicken", "Farming"),
        java.util.Map.entry("Squid", "Fishing"),
        java.util.Map.entry("Megalodon", "Fishing"),
        java.util.Map.entry("Blue Whale", "Fishing"),
        java.util.Map.entry("Dolphin", "Fishing"),
        java.util.Map.entry("Flying Fish", "Fishing"),
        java.util.Map.entry("Endermite", "Mining"),
        java.util.Map.entry("Silverfish", "Mining"),
        java.util.Map.entry("Rock", "Mining"),
        java.util.Map.entry("Mole", "Mining"),
        java.util.Map.entry("Bal", "Mining"),
        java.util.Map.entry("Tiger", "Combat"),
        java.util.Map.entry("Wolf", "Combat"),
        java.util.Map.entry("Skeleton", "Combat"),
        java.util.Map.entry("Spider", "Combat"),
        java.util.Map.entry("Enderman", "Combat"),
        java.util.Map.entry("Black Cat", "Combat"),
        java.util.Map.entry("Lion", "Foraging"),
        java.util.Map.entry("Monkey", "Foraging"),
        java.util.Map.entry("Giraffe", "Foraging"),
        java.util.Map.entry("Ocelot", "Foraging"),
        java.util.Map.entry("Treasure Hunter", "Foraging")
    )

    @JvmStatic
    private fun tracking() = FishSettings.petHudEnabled || (FishSettings.customScoreboardEnabled && FishSettings.sbSectionPet)

    fun init() {
        FishHudEditor.register("Pet",
                { FishSettings.petHudX }, { v -> FishSettings.petHudX = v },
                { FishSettings.petHudY }, { v -> FishSettings.petHudY = v },
                120, 10,
                { FishSettings.petHudScale }, { v -> FishSettings.petHudScale = v }, { FishSettings.petHudEnabled })
        registerExample()

        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register { msg, overlay ->
            if (overlay || !tracking()) return@register
            try {
            val s = HypixelApi.STRIP_COLOR.matcher(msg.string).replaceAll("").trim()

            val a = AUTOPET_PAT.matcher(s)
            if (a.find()) {
                petLevel = safeInt(a.group(1), -1)
                petName = cleanPetName(a.group(2))
                petRarity = rarityBeforeName(legacyOf(msg), petName)
                petMaxed = false
                xpCurrent = -1.0; xpNext = -1.0; pendingXp = 0.0
                lastTabUpdate = System.currentTimeMillis()
                lastChatPetName = petName; lastChatPetChangeAt = System.currentTimeMillis()
                lastApiFetchAt = 0
                forceScanTicks = 10
                if (debugDumpPetLines) fishmod.utils.FishUtil.addChatMessage(net.minecraft.network.chat.Component.literal("§d[pet] autopet → [$petLevel] $petName"))
                return@register
            }
            val su = SUMMON_PAT.matcher(s)
            if (su.find()) {
                val n = cleanPetName(su.group(1))
                petName = n
                petRarity = rarityBeforeName(legacyOf(msg), n)
                petMaxed = false
                xpCurrent = -1.0; xpNext = -1.0; pendingXp = 0.0
                lastTabUpdate = System.currentTimeMillis()
                lastChatPetName = petName; lastChatPetChangeAt = System.currentTimeMillis()
                lastApiFetchAt = 0
                forceScanTicks = 10
                if (debugDumpPetLines) fishmod.utils.FishUtil.addChatMessage(net.minecraft.network.chat.Component.literal("§d[pet] summon → $petName"))
                return@register
            }
            val lo = LOADOUT_EQUIP_PAT.matcher(s)
            if (lo.find()) {
                petRarity = RarityTier.NONE
                lastApiFetchAt = 0
                if (debugDumpPetLines) fishmod.utils.FishUtil.addChatMessage(net.minecraft.network.chat.Component.literal("§d[pet] loadout equip → re-sync"))
            }
            } catch (e: Exception) {
                FishDiag.fail("PetHud.1", "pet chat parse failed", e)
            }
        }

        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register { msg, overlay ->
            if (!FishSettings.petHudEnabled || !overlay || petName == null) return@register
            val matchSkill = PET_SKILL[petName] ?: return@register
            val s = HypixelApi.STRIP_COLOR.matcher(msg.string).replaceAll("")
            val m = SKILL_XP_BAR.matcher(s)
            while (m.find()) {
                if (!m.group(2).equals(matchSkill, ignoreCase = true)) continue
                try {
                    val rawSkillXp = m.group(1).replace(",", "").toDouble()
                    val mult = 1.0 *
                            (1 + FishSettings.petXpTamingLevel * 0.01) *
                            (1 + FishSettings.petXpBeastmasterBonus / 100.0) *
                            (1 + FishSettings.petXpPetItemBonus / 100.0) *
                            (if (FishSettings.petXpBoosterCookie) 1.20 else 1.0)
                    val gain = rawSkillXp * mult
                    pendingXp += gain
                    lastXpAt = System.currentTimeMillis()
                    if (xpCurrent >= 0 && xpNext > 0) xpCurrent = minOf(xpCurrent + gain, xpNext)
                } catch (e: NumberFormatException) {
                    FishDiag.fail("PetHud.2", "skill xp not numeric: '${m.group(1)}'", e)
                }
            }
        }

        ClientTickEvents.END_CLIENT_TICK.register { client ->
            if (!tracking() || client.connection == null) return@register
            if (!SkyblockLocation.inSkyblock()) {
                reset()
                return@register
            }
            try {

            val nowMs = System.currentTimeMillis()
            if (!apiFetchInFlight && nowMs - lastApiFetchAt >= API_REFRESH_MS) {
                lastApiFetchAt = nowMs
                apiFetchInFlight = true
                HypixelApi.getActivePet(client, ::applyApiPet)
            }

            if (SkyblockLocation.inDungeon()) return@register

            scanPetsMenuIfOpen(client.curScreen)

            if (forceScanTicks > 0) {
                forceScanTicks--
                TabListCache.forceScan()
                scanTabList()
            }

            tickCount++
            if (tickCount >= 5) {
                tickCount = 0
                scanTabList()
            }
            } catch (e: Exception) {
                FishDiag.fail("PetHud.3", "pet hud tick failed (pet=$petName)", e)
            }
        }
    }

    private fun scanTabList() {
        var tempName: String? = null
        var tempLevel = -1
        var tempRarity = RarityTier.NONE
        var maxed = false
        var overflowXp = -1.0

        for (entry in TabListCache.entries) {
            val dn = entry.info.tabListDisplayName ?: continue
            val text = entry.stripped.trim()
            val nameMatch = TAB_NAME_LINE.matcher(text)
            if (nameMatch.find()) {
                tempLevel = safeInt(nameMatch.group(1), -1)
                tempName = nameMatch.group(2).replace("✦", "").trim()
                tempRarity = rarityBeforeName(legacyOf(dn), tempName)
            } else if (text.equals("MAX LEVEL", ignoreCase = true)) {
                maxed = true
            } else {
                val ov = TAB_OVERFLOW_XP.matcher(text)
                if (ov.find()) overflowXp = parseAbbrev(ov.group(1))
            }
        }

        if (tempName != null) {
            val withinClobberGuard = System.currentTimeMillis() - lastChatPetChangeAt < TAB_CLOBBER_GUARD_MS
            if (withinClobberGuard && lastChatPetName != null && !tempName.equals(lastChatPetName, ignoreCase = true)) {
                return
            }
            if (!tempName.equals(petName, ignoreCase = true)) petRarity = RarityTier.NONE
            petName = tempName
            petLevel = tempLevel
            if (tempRarity != RarityTier.NONE) petRarity = tempRarity
            petMaxed = maxed
            if (maxed) {
                xpNext = -1.0
                if (overflowXp >= 0 && tempLevel > 0) {
                    val rar = overflowRarity(petRarity)
                    val total = overflowXp + OverflowPetLevels.getCalculativeXpForLevel(tempLevel, rar)
                    petOverflowLevel = OverflowPetLevels.calcLevel(total, rar)
                } else {
                    petOverflowLevel = tempLevel
                }
            } else {
                petOverflowLevel = -1
            }
            lastTabUpdate = System.currentTimeMillis()
        }
    }

    private fun applyApiPet(info: HypixelApi.PetInfo?) {
        apiFetchInFlight = false
        if (info == null || !info.ok) return
        if (info.tier != null && rarityFromTier(info.tier) == RarityTier.NONE) FishDiag.fail("PetHud.5", "unknown pet tier '${info.tier}' for ${info.name}")

        val withinTrustWindow = System.currentTimeMillis() - lastChatPetChangeAt < CHAT_TRUST_WINDOW_MS
        if (withinTrustWindow && lastChatPetName != null && !lastChatPetName.equals(info.name, ignoreCase = true)) {
            lastApiFetchAt = System.currentTimeMillis() - API_REFRESH_MS + 3_000L
            return
        }

        if (!info.name.equals(petName, ignoreCase = true)) petRarity = RarityTier.NONE
        petName = info.name
        rarityFromTier(info.tier).let { if (it != RarityTier.NONE) petRarity = it }
        petLevel = info.level
        petMaxed = info.maxed
        petOverflowLevel = if (info.maxed) info.overflowLevel else -1
        if (info.maxed) {
            xpNext = -1.0
        } else {
            xpCurrent = info.xpIntoLevel
            xpNext = info.xpForNext
            xpPct = info.pct
        }
        pendingXp = 0.0
        lastTabUpdate = System.currentTimeMillis()
    }

    private fun scanPetsMenuIfOpen(current: Screen?) {
        if (System.currentTimeMillis() - lastTabUpdate < 2000) return

        if (current !is ContainerScreen) return
        val title = fishmod.utils.ScreenTitle.plain(current).trim()
        if (!title.startsWith("Pets")) return

        val handler: AbstractContainerMenu = current.menu
        for (slot in handler.slots) {
            val stack: ItemStack = slot.item
            if (stack == null || stack.isEmpty || !ItemTools.containsLore(stack, "Click to despawn")) continue

            val displayName = HypixelApi.STRIP_COLOR.matcher(stack.hoverName.string).replaceAll("").trim()
            val m = PET_ITEM_NAME.matcher(displayName)
            if (m.find()) {
                petLevel = safeInt(m.group(1), petLevel)
                val menuName = m.group(2).trim()
                if (!menuName.equals(petName, ignoreCase = true)) petRarity = RarityTier.NONE
                petName = menuName
                rarityBeforeName(legacyOf(stack.hoverName), petName).let { if (it != RarityTier.NONE) petRarity = it }
            } else {
                FishDiag.fail("PetHud.6", "active pet item name unparsed: '$displayName'")
            }
            scanProgressFromLore(stack)
            return
        }
    }

    private fun scanProgressFromLore(stack: ItemStack) {
        val lore = stack.get(net.minecraft.core.component.DataComponents.LORE) ?: return
        val lines: List<net.minecraft.network.chat.Component> = lore.lines()
        for (i in lines.indices) {
            val s = HypixelApi.STRIP_COLOR.matcher(lines[i].string).replaceAll("").trim()
            val pm = PROGRESS_PAT.matcher(s)
            if (!pm.find()) continue
            try { xpPct = pm.group(1).toFloat() } catch (e: NumberFormatException) { FishDiag.fail("PetHud.7", "pet progress % not numeric: '$s'", e) }
            if (i + 1 < lines.size) {
                val s2 = HypixelApi.STRIP_COLOR.matcher(lines[i + 1].string).replaceAll("").trim()
                val xm = PROGRESS_XP_PAT.matcher(s2)
                if (xm.find()) {
                    xpCurrent = parseAbbrev(xm.group(1))
                    xpNext = parseAbbrev(xm.group(2))
                } else {
                    FishDiag.fail("PetHud.8", "pet xp line after progress unparsed: '$s2'")
                }
            }
            return
        }
    }

    private fun parseAbbrev(sIn: String?): Double {
        if (sIn == null) return -1.0
        var s = sIn.replace(",", "").trim().uppercase()
        var mult = 1.0
        if (s.endsWith("K")) { mult = 1_000.0; s = s.substring(0, s.length - 1) }
        else if (s.endsWith("M")) { mult = 1_000_000.0; s = s.substring(0, s.length - 1) }
        else if (s.endsWith("B")) { mult = 1_000_000_000.0; s = s.substring(0, s.length - 1) }
        if (s == "NAN" || s.endsWith("INFINITY")) return -1.0
        return try { (s.toDouble() * mult).takeIf { it.isFinite() } ?: -1.0 } catch (e: NumberFormatException) { FishDiag.fail("PetHud.9", "abbrev number unparsed: '$sIn'", e); -1.0 }
    }

    private fun reset() {
        petName = null
        petRarity = RarityTier.NONE
        petLevel = -1
        petOverflowLevel = -1
        petMaxed = false
        pendingXp = 0.0
        xpCurrent = -1.0
        xpNext = -1.0
        lastChatPetName = null
        lastChatPetChangeAt = 0
    }

    private fun cleanPetName(s: String?): String? {
        if (s == null) return null
        return PetSwapTitle.cleanName(s).replace(TRAILING_PUNCT_RE, "").trim()
    }

    private val RARITY_BY_CODE: Map<Char, RarityTier> = mapOf(
        'f' to RarityTier.COMMON, 'a' to RarityTier.UNCOMMON, '9' to RarityTier.RARE,
        '5' to RarityTier.EPIC, '6' to RarityTier.LEGENDARY, 'd' to RarityTier.MYTHIC,
        'b' to RarityTier.DIVINE, 'c' to RarityTier.SPECIAL
    )

    private fun legacyOf(c: net.minecraft.network.chat.Component): String {
        val sb = StringBuilder()
        c.visit({ style, text ->
            style.color?.serialize()?.let { fishmod.compat.Fmt.codeOfName(it) }?.let { sb.append('§').append(it) }
            sb.append(text)
            java.util.Optional.empty<Unit>()
        }, net.minecraft.network.chat.Style.EMPTY)
        return sb.toString()
    }

    private fun overflowRarity(r: RarityTier): OverflowPetLevels.Rarity = when (r) {
        RarityTier.COMMON -> OverflowPetLevels.Rarity.COMMON
        RarityTier.UNCOMMON -> OverflowPetLevels.Rarity.UNCOMMON
        RarityTier.RARE -> OverflowPetLevels.Rarity.RARE
        RarityTier.EPIC -> OverflowPetLevels.Rarity.EPIC
        RarityTier.NONE, RarityTier.LEGENDARY -> OverflowPetLevels.Rarity.LEGENDARY
        else -> OverflowPetLevels.Rarity.MYTHIC
    }

    private fun rarityBeforeName(raw: String?, name: String?): RarityTier {
        if (raw == null || name.isNullOrEmpty()) return RarityTier.NONE
        val plain = name.substringBefore("✦").trim()
        if (plain.isEmpty()) return RarityTier.NONE
        val idx = raw.indexOf(plain)
        if (idx < 2) return RarityTier.NONE
        var i = idx - 1
        while (i >= 1) {
            if (raw[i - 1] == '§') {
                val r = RARITY_BY_CODE[raw[i].lowercaseChar()]
                if (r != null) return r
                i -= 2
                continue
            }
            i--
        }
        return RarityTier.NONE
    }

    private fun rarityFromTier(tier: String?): RarityTier = when (tier?.uppercase()) {
        "COMMON" -> RarityTier.COMMON
        "UNCOMMON" -> RarityTier.UNCOMMON
        "RARE" -> RarityTier.RARE
        "EPIC" -> RarityTier.EPIC
        "LEGENDARY" -> RarityTier.LEGENDARY
        "MYTHIC" -> RarityTier.MYTHIC
        "DIVINE" -> RarityTier.DIVINE
        "SPECIAL" -> RarityTier.SPECIAL
        "VERY_SPECIAL", "VERY SPECIAL" -> RarityTier.VERY_SPECIAL
        else -> RarityTier.NONE
    }

    private fun rarityCode(r: RarityTier): String = when (r) {
        RarityTier.COMMON -> "§f"
        RarityTier.UNCOMMON -> "§a"
        RarityTier.RARE -> "§9"
        RarityTier.EPIC -> "§5"
        RarityTier.LEGENDARY -> "§6"
        RarityTier.MYTHIC -> "§d"
        RarityTier.DIVINE -> "§b"
        RarityTier.SPECIAL, RarityTier.VERY_SPECIAL -> "§c"
        else -> "§6"
    }

    private fun safeInt(s: String?, fallback: Int): Int {
        return try { s!!.toInt() } catch (e: NumberFormatException) { FishDiag.fail("PetHud.10", "pet level not an int: '$s'", e); fallback } catch (e: NullPointerException) { FishDiag.fail("PetHud.11", "pet level group missing", e); fallback }
    }

    @JvmStatic
    fun debugState(): String {
        return String.format("petHudEnabled=%s | name=%s | level=%d | currentXP=%.0f | nextXP=%.0f",
                FishSettings.petHudEnabled, petName, petLevel, xpCurrent, xpNext)
    }

    @JvmStatic
    fun renderHud(ctx: GuiGraphicsExtractor, tickCounter: DeltaTracker) {
        if (!FishSettings.petHudEnabled) return
        val mc = Minecraft.getInstance()
        if (mc.player == null || !SkyblockLocation.inSkyblock() || petName == null) return

        if (FishSettings.petHudFadeIdle && pendingXp > 0 && (System.currentTimeMillis() - lastXpAt) > FishSettings.petHudFadeMs) {
            pendingXp = 0.0
        }

        val name = petName ?: return
        val icon = if (FishSettings.petHudIcon) PetIcons.icon(name) else null
        val text = hudText(name, petLevel, petRarity, icon != null, petLevel >= (if ("Golden Dragon".equals(name, ignoreCase = true)) 200 else 100) || petMaxed,
            pendingXp, xpCurrent, xpNext, xpPct)

        val sc = FishSettings.petHudScale.toFloat()
        ctx.pose().pushMatrix()
        try {
            ctx.pose().translate(FishSettings.petHudX.toFloat(), FishSettings.petHudY.toFloat())
            ctx.pose().scale(sc, sc)
            drawHud(ctx, icon, text)
        } catch (e: Exception) {
            FishDiag.fail("PetHud.4", "pet hud render failed (pet=$petName)", e)
        } finally {
            ctx.pose().popMatrix()
        }
    }

    private fun hudText(name: String, level: Int, rarity: RarityTier, hasIcon: Boolean, maxed: Boolean, pending: Double, cur: Double, next: Double, pct: Float): String {
        val text = StringBuilder()
        if (FishSettings.petHudShowLevel && level >= 0) text.append("§7[Lvl ").append(level).append("] ")
        if (!hasIcon) text.append(if (FishSettings.petHudShowRarity && rarity != RarityTier.NONE) rarityCode(rarity) else "§6").append(name)

        if (maxed) {
            text.append(" §a§lMAXED")
        } else {
            if (pending > 0) text.append(" §a+").append(formatXp(pending))
            if (cur >= 0 && next > 0) {
                text.append(" §7(").append(formatXp(cur)).append("/").append(formatXp(next))
                        .append(" ").append(fishmod.utils.Fmt.f1(pct.toDouble()) + "%").append(")")
            }
        }
        return text.toString()
    }

    private fun drawHud(ctx: GuiGraphicsExtractor, icon: ItemStack?, text: String) {
        val font = Minecraft.getInstance().font
        if (icon != null) {
            ctx.item(icon, 0, 0)
            ctx.text(font, text.trimStart(), 18, 4, -1, true)
        } else {
            ctx.text(font, text, 0, 0, -1, true)
        }
    }

    private fun registerExample() {
        HudPreview.register("Pet") {
            val name = petName ?: "Ender Dragon"
            val icon = if (FishSettings.petHudIcon) PetIcons.icon(name) else null
            val text = hudText(name, 87, RarityTier.LEGENDARY, icon != null, false, 1250.0, 1_200_000.0, 3_400_000.0, 35.3f)
            val shown = if (icon != null) text.trimStart() else text
            HudExample((if (icon != null) 18 else 0) + Minecraft.getInstance().font.width(shown), if (icon != null) 16 else HudPreview.TEXT_H) { ctx -> drawHud(ctx, icon, text) }
        }
    }

    private fun formatXp(v: Double): String {
        if (v >= 1_000_000) return fishmod.utils.Fmt.f1(v / 1_000_000) + "M"
        if (v >= 1_000) return fishmod.utils.Fmt.f1(v / 1_000) + "k"
        return fishmod.utils.Fmt.f0(v)
    }
}
