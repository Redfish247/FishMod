package fishmod.devcmd

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import fishmod.features.dungeon.solvers.FishPuzzleDisplay
import fishmod.features.hud.CooldownOverlay
import fishmod.features.hud.PetHud
import fishmod.utils.FishConstants
import fishmod.utils.FishUtil
import fishmod.utils.SkyblockLocation
import fishmod.utils.TickScheduler
import fishmod.utils.config.values.FishSettings
import fishmod.utils.data.ItemTools
import fishmod.utils.debug.FishDebug
import fishmod.utils.debug.FishDiag
import fishmod.utils.debug.FishTrace
import fishmod.utils.dungeon.BossPhase
import fishmod.utils.dungeon.DungeonRole
import fishmod.utils.dungeon.GoldorSection
import fishmod.utils.events.FishEvents
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.Objective
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import net.minecraft.world.scores.Scoreboard
import java.util.function.Consumer

object DevCommands : Consumer<CommandDispatcher<FabricClientCommandSource>> {

    override fun accept(dispatcher: CommandDispatcher<FabricClientCommandSource>) {
        registerFmDev(dispatcher)
        registerDumps(dispatcher)
    }

    private fun petState(): String =
        String.format("petHudEnabled=%s | name=%s | level=%d | currentXP=%.0f | nextXP=%.0f",
            FishSettings.petHudEnabled, PetHud.activePetName(), PetHud.activePetLevel(), PetHud.xpCurrent, PetHud.xpNext)

    private fun cooldownState(): String {
        val sb = StringBuilder()
        sb.append("cooldownOverlayEnabled=").append(FishSettings.cooldownOverlayEnabled).append(" | active=")
        if (CooldownOverlay.active.isEmpty()) {
            sb.append("(none)")
        } else {
            val now = System.currentTimeMillis()
            for (e in CooldownOverlay.active.entries) {
                sb.append(e.key).append("(").append(Math.max(0, e.value - now)).append("ms) ")
            }
        }
        val mc = Minecraft.getInstance()
        if (mc.player != null) {
            val held = mc.player!!.mainHandItem
            sb.append(" | heldId=").append(if (held == null || held.isEmpty) "none" else ItemTools.getId(held))
        }
        return sb.toString()
    }

    private fun bisectLine(): String = with(FishDebug) {
        "extract=${if (skipExtract) "OFF" else "on"} cull=${if (skipCull) "OFF" else "on"} scale=${if (skipScale) "OFF" else "on"} " +
            "name=${if (skipName) "OFF" else "on"} ec=${if (skipEcCompat) "OFF" else "on"}"
    }

    private fun bisect(what: String): Boolean {
        FishDebug.apply {
            when (what) {
                "extract" -> skipExtract = !skipExtract
                "cull" -> skipCull = !skipCull
                "scale" -> skipScale = !skipScale
                "name" -> skipName = !skipName
                "ec" -> skipEcCompat = !skipEcCompat
                "all" -> { val v = !(skipExtract && skipCull && skipScale && skipName && skipEcCompat); skipExtract = v; skipCull = v; skipScale = v; skipName = v; skipEcCompat = v }
                "reset" -> { skipExtract = false; skipCull = false; skipScale = false; skipName = false; skipEcCompat = false }
                "" -> {}
                else -> return false
            }
        }
        FishUtil.addChatMessage(Component.literal("Bisect: " + bisectLine()))
        return true
    }

    private fun sendRunInfo() {
        FishUtil.addChatMessage(Component.literal("§7boss phase §f" + BossPhase.getPhase()))
        FishUtil.addChatMessage(Component.literal("§7goldor section §f" + GoldorSection.getSection()))
        FishUtil.addChatMessage(Component.literal("§7gate down §f" + GoldorSection.isGateBlownUp()))
        FishUtil.addChatMessage(Component.literal("§7on F7 §f" + BossPhase.isInFloor7()))
    }

    private fun holoDump(q: String) {
        val mc = net.minecraft.client.Minecraft.getInstance()
        val p = mc.player ?: return
        val lvl = mc.level ?: return
        fun nm(e: net.minecraft.world.entity.Entity) = e.customName?.string ?: e.displayName?.string ?: ""
        val all = lvl.entitiesForRendering().filter { it !== p && it.distanceTo(p) < 64 }
        val hits = all.filter { nm(it).contains(q, true) }.sortedBy { it.distanceTo(p) }
        FishUtil.addChatMessage(Component.literal("holo: ${all.size} entities within 64 ${all.groupingBy { it.type.toShortString() }.eachCount()}; ${hits.size} match '$q'"))
        for (e in hits.take(15)) FishUtil.addChatMessage(Component.literal("${e.type.toShortString()} '${nm(e)}' d=${"%.1f".format(e.distanceTo(p))} dy=${"%.1f".format(e.y - p.y)}"))
    }

    private fun registerFmDev(dispatcher: CommandDispatcher<FabricClientCommandSource>) {
        dispatcher.register(
            ClientCommands.literal("fmdev")
                .requires { fishmod.utils.DevOnly.isDev() }
                .then(ClientCommands.literal("runInfo").executes { _ ->
                    sendRunInfo()
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("raredrop")
                    .executes { FishUtil.addChatMessage(Component.literal(fishmod.features.general.RareDropAnimation.test(null))); FishConstants.SUCCESS }
                    .then(ClientCommands.literal("list").executes {
                        fishmod.features.general.RareDropAnimation.listInfo().forEach { FishUtil.addChatMessage(Component.literal(it)) }; FishConstants.SUCCESS
                    })
                    .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                        .suggests { _, b -> fishmod.features.general.RareDropAnimation.CATEGORIES.flatMap { it.second }.distinct().filter { it.startsWith(b.remaining, true) }.forEach { b.suggest(it) }; b.buildFuture() }
                        .executes { ctx ->
                            FishUtil.addChatMessage(Component.literal(fishmod.features.general.RareDropAnimation.test(StringArgumentType.getString(ctx, "name")))); FishConstants.SUCCESS
                        })
                )
                .then(ClientCommands.literal("fcinfo").executes { fishmod.cosmetic.FishChat.shareInfo(); FishConstants.SUCCESS })
                .then(ClientCommands.literal("fcdrop")
                    .executes { fishmod.cosmetic.FishChat.testDrop("RARE DROP! Necron Dye (+50% Magic Find)"); FishConstants.SUCCESS }
                    .then(ClientCommands.argument("line", StringArgumentType.greedyString()).executes { ctx ->
                        fishmod.cosmetic.FishChat.testDrop(StringArgumentType.getString(ctx, "line")); FishConstants.SUCCESS
                    })
                )

                .then(ClientCommands.literal("hudinfo").executes { _ ->
                    fishmod.features.FishHudEditor.debugInfo().forEach { FishUtil.addChatMessage(Component.literal(it)) }
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("welcome").executes { _ ->
                    fishmod.utils.InstallHeartbeat.testWelcome()
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("debug").executes { _ ->
                    FishDebug.sendDebug = !FishDebug.sendDebug
                    FishUtil.addChatMessage(Component.literal("Debug chat: ").append(FishUtil.getStatusText(FishDebug.sendDebug)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("sound").executes { _ ->
                    FishDebug.sendSound = !FishDebug.sendSound
                    FishUtil.addChatMessage(Component.literal("Sound ids: ").append(FishUtil.getStatusText(FishDebug.sendSound)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("trace")
                    .executes { FishUtil.addChatMessage(Component.literal(FishTrace.status() + " | cats: " + FishTrace.CATEGORIES.joinToString(" ") + " | all off chat | file: " + FishTrace.logPath())); FishConstants.SUCCESS }
                    .then(ClientCommands.argument("cat", StringArgumentType.word()).executes { ctx ->
                        when (val c = StringArgumentType.getString(ctx, "cat")) {
                            "all" -> FishTrace.allOn()
                            "off" -> FishTrace.allOff()
                            "chat" -> FishTrace.toChat = !FishTrace.toChat
                            in FishTrace.CATEGORIES -> FishTrace.set(c, !FishTrace.on(c))
                            else -> FishUtil.addChatMessage(Component.literal("Unknown category: $c"))
                        }
                        FishUtil.addChatMessage(Component.literal(FishTrace.status()))
                        FishConstants.SUCCESS
                    }))

                .then(ClientCommands.literal("ssDebug").executes { _ ->
                    FishDebug.ssDebug = !FishDebug.ssDebug
                    FishUtil.addChatMessage(Component.literal("Simon Says debug: ").append(FishUtil.getStatusText(FishDebug.ssDebug)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("roomCores").executes { _ ->
                    FishDebug.roomCores = !FishDebug.roomCores
                    FishUtil.addChatMessage(Component.literal("Room core hashes: ").append(FishUtil.getStatusText(FishDebug.roomCores)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("dragonDebug").executes { _ ->
                    FishDebug.dragonDebug = !FishDebug.dragonDebug
                    FishUtil.addChatMessage(Component.literal("Wither dragon debug: ").append(FishUtil.getStatusText(FishDebug.dragonDebug)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("dragonStats").executes { _ ->
                    val wd = fishmod.features.dungeon.floor7.dragons.WitherDragons
                    val red = fishmod.features.dungeon.floor7.dragons.WitherDragon.RED
                    val orange = fishmod.features.dungeon.floor7.dragons.WitherDragon.ORANGE
                    red.reset(); red.arrowsHit = 12; red.lbHits = 3; red.sprayedTick = 23; red.twilight = true
                    orange.reset(); orange.leth = true
                    wd.priorityDragon = red
                    wd.onDragonDead(red, 84)
                    wd.onDragonDead(orange, 130)
                    red.reset(); orange.reset()
                    wd.priorityDragon = fishmod.features.dungeon.floor7.dragons.WitherDragon.NONE
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("bisect")
                    .executes { bisect(""); FishConstants.SUCCESS }
                    .then(ClientCommands.argument("hook", StringArgumentType.word()).executes { ctx ->
                        if (!bisect(StringArgumentType.getString(ctx, "hook")))
                            FishUtil.addChatMessage(Component.literal("Hooks: extract cull scale name ec all reset"))
                        FishConstants.SUCCESS
                    }))

                .then(ClientCommands.literal("leapSort").executes { _ ->
                    FishDebug.leapDebug = !FishDebug.leapDebug
                    FishUtil.addChatMessage(Component.literal("Leap sort debug: ").append(FishUtil.getStatusText(FishDebug.leapDebug)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("termInfo").executes { _ ->
                    FishDebug.termInfo = !FishDebug.termInfo
                    FishUtil.addChatMessage(Component.literal("P3 trace: ").append(FishUtil.getStatusText(FishDebug.termInfo)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("drawPositionBoxes").executes { _ ->
                    FishDebug.renderPositions = !FishDebug.renderPositions
                    FishUtil.addChatMessage(Component.literal("Position boxes: ").append(FishUtil.getStatusText(FishDebug.renderPositions)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("testString").then(ClientCommands.argument("message", StringArgumentType.string()).executes { context ->
                    val message = StringArgumentType.getString(context, "message")
                    FishEvents.chat.invoke { gameMessageEvent -> gameMessageEvent.onGameMessage(Component.literal(message)) }
                    FishConstants.SUCCESS
                }))

                .then(
                    ClientCommands.literal("skyblock")
                        .then(ClientCommands.literal("on").executes { _ ->
                            SkyblockLocation.devSetSkyblock(true)
                            FishUtil.addChatMessage(Component.literal("Fake SkyBlock: on"))
                            FishConstants.SUCCESS
                        })
                        .then(ClientCommands.literal("off").executes { _ ->
                            SkyblockLocation.devSetSkyblock(false)
                            FishUtil.addChatMessage(Component.literal("Fake SkyBlock: off"))
                            FishConstants.SUCCESS
                        })
                )

                .then(ClientCommands.literal("latetext").executes { _ ->
                    fishmod.utils.config.values.VisualSettings.lateWorldText = !fishmod.utils.config.values.VisualSettings.lateWorldText
                    FishUtil.addChatMessage(Component.literal("Late world text (26.2): ").append(FishUtil.getStatusText(fishmod.utils.config.values.VisualSettings.lateWorldText)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("gizmos").executes { _ ->
                    fishmod.utils.config.values.VisualSettings.gizmoOverlays = !fishmod.utils.config.values.VisualSettings.gizmoOverlays
                    FishUtil.addChatMessage(Component.literal("Highlights via gizmos (26.2): ").append(FishUtil.getStatusText(fishmod.utils.config.values.VisualSettings.gizmoOverlays)))
                    FishConstants.SUCCESS
                })

                .then(ClientCommands.literal("holo").then(ClientCommands.argument("q", StringArgumentType.greedyString()).executes { c -> holoDump(StringArgumentType.getString(c, "q")); FishConstants.SUCCESS }).executes { _ ->
                    val mc = net.minecraft.client.Minecraft.getInstance()
                    val p = mc.player
                    val lvl = mc.level
                    if (p != null && lvl != null) {
                        val all = lvl.entitiesForRendering().filter { it !== p && it.distanceTo(p) < 24 }
                        FishUtil.addChatMessage(Component.literal("holo: ${all.size} entities within 24: " + all.groupingBy { it.type.toShortString() }.eachCount()))
                        for (e in all.filter { it.hasCustomName() || it is net.minecraft.world.entity.Display || it.displayName?.string?.contains("Hunter") == true }.take(12)) FishUtil.addChatMessage(Component.literal("${e.type.toShortString()} '${e.customName?.string ?: e.displayName?.string}' d=${"%.1f".format(e.distanceTo(p))} y=${"%.1f".format(e.y - p.y)}"))
                    }
                    FishConstants.SUCCESS
                })

                .then(
                    ClientCommands.literal("location")
                        .then(
                            ClientCommands.literal("current")
                                .executes { _ ->
                                    FishUtil.addChatMessage(Component.literal(SkyblockLocation.getCurrentLocation().toString()))
                                    FishConstants.SUCCESS
                                })

                        .then(
                            ClientCommands.literal("set")
                                .then(
                                    ClientCommands.argument("name", StringArgumentType.string())
                                        .executes { context ->
                                            val name = StringArgumentType.getString(context, "name").uppercase()
                                            val location = SkyblockLocation.getLocation(name)
                                            SkyblockLocation.changeLocation(location)
                                            FishUtil.addChatMessage(Component.literal("Island set to " + location.name))
                                            FishConstants.SUCCESS
                                        }
                                )
                        )
                )

                .then(
                    ClientCommands.literal("chatNoti")
                        .then(
                            ClientCommands.literal("sendDebug")
                                .executes { _ ->
                                    FishDebug.sendNotiDebug = !FishDebug.sendNotiDebug
                                    FishUtil.addChatMessage(Component.literal("Chat rule debug: ").append(FishUtil.getStatusText(FishDebug.sendNotiDebug)))
                                    FishConstants.SUCCESS
                                }

                        )
                )

                .then(ClientCommands.literal("estInfo").executes { _ ->
                    fishmod.features.dungeon.FishEstTotal.printDebugInfo()
                    FishConstants.SUCCESS
                })

                .then(
                    ClientCommands.literal("classes")
                        .executes { _ ->
                            DungeonRole.printClasses()
                            FishConstants.SUCCESS
                        }
                )
                .then(
                    ClientCommands.literal("currentClass")
                        .executes { _ ->
                            FishUtil.addChatMessage(Component.literal("Your role: " + DungeonRole.currentClass))
                            FishConstants.SUCCESS
                        }
                )
        )
    }

    private fun registerDumps(dispatcher: CommandDispatcher<FabricClientCommandSource>) {
        dispatcher.register(
            ClientCommands.literal("fmnicktest")
                .executes { ctx ->
                    if (fishmod.utils.DevOnly.deny(ctx.source)) return@executes FishConstants.SUCCESS
                    val mc = Minecraft.getInstance()
                    if (mc.player == null || mc.connection == null) {
                        FishUtil.addChatMessage(Component.literal("§cNot in a world."))
                        return@executes FishConstants.SUCCESS
                    }
                    val remoteOn = fishmod.utils.config.values.FishSettings.remoteNicksEnabled
                    FishUtil.addChatMessage(
                        Component.literal(
                            "§b[fmnicktest] §7See Others: §f$remoteOn" +
                                " §8|§7 own nick active: §f" + fishmod.cosmetic.NickState.isActive() +
                                " §8|§7 raw: §f" + (fishmod.cosmetic.NickState.getRaw() ?: "(none)")
                        )
                    )
                    fishmod.cosmetic.RemoteNicks.uploadOwn()
                    FishUtil.addChatMessage(Component.literal("§b[fmnicktest] §7re-uploaded own nick."))
                    fishmod.cosmetic.RemoteNicks.forceRefresh()
                    FishUtil.addChatMessage(Component.literal("§b[fmnicktest] §7triggered RemoteNicks.refresh()…"))
                    TickScheduler.scheduleTask({
                        val cache = fishmod.cosmetic.RemoteNicks.snapshot()
                        FishUtil.addChatMessage(Component.literal("§b[fmnicktest] §7styledByName cache: §f" + cache.size + " §7entries"))
                        var count = 0
                        for (e in cache.entries) {
                            val line: MutableComponent = Component.literal("§7  " + e.key + " §8→ ").copy()
                            line.append(e.value)
                            FishUtil.addChatMessage(line)
                            if (++count > 10) {
                                FishUtil.addChatMessage(Component.literal("§8  (…more)")); break
                            }
                        }
                        FishUtil.addChatMessage(Component.literal("§b[fmnicktest] §7live ready: §f" + fishmod.cosmetic.CosmeticLive.ready + " §8|§7 rev: §f" + fishmod.cosmetic.CosmeticLive.rev))
                        val self = mc.player?.uuid
                        val me = mc.player
                        mc.level?.players()?.filter { it.uuid != self }?.sortedBy { if (me == null) 0.0 else it.distanceToSqr(me) }?.take(8)?.forEach { p ->
                            val u = p.uuid.toString().replace("-", "")
                            val live = fishmod.cosmetic.CosmeticLive.slice(setOf(u))?.nicks?.get(u)
                            fishmod.utils.FishProxy.fetchNicks(setOf(u)) { nicks ->
                                mc.execute {
                                    FishUtil.addChatMessage(Component.literal("§7  " + p.gameProfile.name() + " §8v" + p.uuid.version() +
                                        " §7live: §f" + (live ?: "-") + " §7server: §f" + (nicks[u] ?: "-")))
                                }
                            }
                        }
                        if (cache.isEmpty()) {
                            FishUtil.addChatMessage(Component.literal("§c[fmnicktest] cache is empty — chat rewrite has nothing to apply. Check See Others toggle."))
                        } else {
                            FishUtil.addChatMessage(Component.literal("§a[fmnicktest] cache populated. If chat still shows IGNs, the mixin path isn't covering Hypixel's chat handler — paste a chat screenshot."))
                        }
                    }, 24)
                    FishConstants.SUCCESS
                }
        )

        dispatcher.register(
            ClientCommands.literal("fmpet").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                val mc = Minecraft.getInstance()
                mc.schedule {
                    FishUtil.addChatMessage(Component.literal("§b--- Pet HUD ---"))
                    FishUtil.addChatMessage(Component.literal("§7" + petState()))
                    FishUtil.addChatMessage(Component.literal("§b--- Cooldown Overlay ---"))
                    FishUtil.addChatMessage(Component.literal("§7" + cooldownState()))
                }
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmpetdump").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                PetHud.debugDumpPetLines = !PetHud.debugDumpPetLines
                FishUtil.addChatMessage(Component.literal("§b[fmpet] dump pet-related chat lines: §f" + PetHud.debugDumpPetLines))
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmcddump").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                CooldownOverlay.debugDumpSound = !CooldownOverlay.debugDumpSound
                FishUtil.addChatMessage(Component.literal("§b[fmcd] dump cooldown sound events: §f" + CooldownOverlay.debugDumpSound))
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmcatadump").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                fishmod.features.hud.CatacombsOverflowOverlay.debugDumpLines = !fishmod.features.hud.CatacombsOverflowOverlay.debugDumpLines
                FishUtil.addChatMessage(Component.literal("§b[fmcata] dump Catacombs/class menu item lines: §f" + fishmod.features.hud.CatacombsOverflowOverlay.debugDumpLines))
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmblocks").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                val mc = Minecraft.getInstance()
                mc.schedule {
                    if (mc.player == null || mc.level == null) {
                        FishUtil.addChatMessage(Component.literal("§cNo world")); return@schedule
                    }
                    val c = mc.player!!.blockPosition()
                    val counts = HashMap<String, Int>()
                    val R = 7
                    val m = BlockPos.MutableBlockPos()
                    for (dx in -R..R) for (dy in -R..R) for (dz in -R..R) {
                        m.set(c.x + dx, c.y + dy, c.z + dz)
                        val b: Block = mc.level!!.getBlockState(m).block
                        if (b == Blocks.AIR) continue
                        val id = BuiltInRegistries.BLOCK.getKey(b).toString()
                        counts.merge(id, 1, Integer::sum)
                    }
                    FishUtil.addChatMessage(Component.literal("§b--- Blocks within $R (top 20) ---"))
                    counts.entries.sortedByDescending { it.value }.take(20)
                        .forEach { e -> FishUtil.addChatMessage(Component.literal("§7" + e.value + "x §f" + e.key)) }
                }
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmssdebug").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                fishmod.features.dungeon.solvers.SimonSaysTracker.debug = !fishmod.features.dungeon.solvers.SimonSaysTracker.debug
                FishUtil.addChatMessage(Component.literal("§b[ssdbg] log Simon Says block transitions: §f" + fishmod.features.dungeon.solvers.SimonSaysTracker.debug))
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmnuc").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                fishmod.utils.HypixelApi.dumpNucleus(Minecraft.getInstance())
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmgarden").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                fishmod.utils.HypixelApi.dumpGarden(Minecraft.getInstance())
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmprofile").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                fishmod.utils.HypixelApi.dumpEconomy(Minecraft.getInstance())
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmtabdump").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                val mc = Minecraft.getInstance()
                mc.schedule {
                    if (mc.connection == null) {
                        FishUtil.addChatMessage(Component.literal("§cNo network")); return@schedule
                    }
                    FishUtil.addChatMessage(Component.literal("§b--- Tab entries (non-empty) ---"))
                    var n = 0
                    for (te in fishmod.utils.TabListCache.entries) {
                        if (te.info.tabListDisplayName == null) continue
                        val s = te.stripped.trim()
                        if (s.isEmpty()) continue
                        if (s.lowercase().contains("pet") || s.contains("Lvl") || s.contains("XP") || s.contains("/")) {
                            FishUtil.addChatMessage(Component.literal("§7$s"))
                            if (++n > 30) break
                        }
                    }
                    FishUtil.addChatMessage(Component.literal("§b--- End ($n) ---"))
                }
                FishConstants.SUCCESS
            }
        )

        dispatcher.register(
            ClientCommands.literal("fmdbg").executes { context ->
                if (fishmod.utils.DevOnly.deny(context.source)) return@executes FishConstants.SUCCESS
                val mc = Minecraft.getInstance()
                mc.schedule {
                    FishUtil.addChatMessage(Component.literal("§b--- FishMod Debug ---"))
                    FishUtil.addChatMessage(Component.literal("§7Location: §f" + SkyblockLocation.getCurrentLocation()))
                    FishUtil.addChatMessage(Component.literal("§7inSkyblock: §f" + SkyblockLocation.inSkyblock()))
                    FishUtil.addChatMessage(Component.literal("§7inDungeon: §f" + SkyblockLocation.inDungeon()))
                    FishUtil.addChatMessage(Component.literal("§7showPuzzles: §f" + fishmod.utils.config.values.FishSettings.showPuzzles))
                    FishUtil.addChatMessage(Component.literal("§7Puzzle list (" + FishPuzzleDisplay.getPuzzles().size + "): §f" + FishPuzzleDisplay.getPuzzles()))
                    try {
                        FishUtil.addChatMessage(Component.literal("§7Phase.runStarted: §f" + BossPhase.runStarted()))
                    } catch (t: Throwable) {
                        FishDiag.fail("FishModInit.110", "fmdbg BossPhase.runStarted failed", t)
                        FishUtil.addChatMessage(Component.literal("§cPhase.runStarted ERR: " + t.message))
                    }
                    try {
                        FishUtil.addChatMessage(Component.literal("§7Phase.enableSplits: §f" + BossPhase.runSplitsEnabled))
                    } catch (t: Throwable) {
                        FishDiag.fail("FishModInit.111", "fmdbg BossPhase.enableSplits failed", t)
                        FishUtil.addChatMessage(Component.literal("§cPhase.enableSplits ERR: " + t.message))
                    }
                    try {
                        FishUtil.addChatMessage(Component.literal("§7Blade compat: §f" + fishmod.compat.BladeCompat.active))
                    } catch (t: Throwable) {
                        FishDiag.fail("FishModInit.112", "fmdbg mod loader query failed", t)
                        FishUtil.addChatMessage(Component.literal("§cloader ERR"))
                    }
                    val handler: ClientPacketListener? = mc.connection
                    if (handler == null) {
                        FishUtil.addChatMessage(Component.literal("§cNo network handler"))
                    } else {
                        var total = 0
                        var nullName = 0
                        for (te in fishmod.utils.TabListCache.entries) {
                            total++
                            if (te.info.tabListDisplayName == null) {
                                nullName++; continue
                            }
                            val clean = te.stripped.trim()
                            if (clean.isNotEmpty())
                                FishUtil.addChatMessage(Component.literal("§8TAB: §7$clean"))
                        }
                        FishUtil.addChatMessage(Component.literal("§7Tab entries: §f$total (§c$nullName null§7)"))
                    }
                    if (mc.level != null) {
                        val sb: Scoreboard = mc.level!!.scoreboard
                        val sidebar: Objective? = sb.getDisplayObjective(DisplaySlot.SIDEBAR)
                        if (sidebar == null) {
                            FishUtil.addChatMessage(Component.literal("§7Sidebar: §cnone"))
                        } else {
                            FishUtil.addChatMessage(Component.literal("§7Sidebar obj: §f" + sidebar.displayName.string))
                            for (entry: PlayerScoreEntry in sb.listPlayerScores(sidebar)) {
                                val owner = entry.owner
                                val team: PlayerTeam? = sb.getPlayersTeam(owner)
                                val line = if (team != null)
                                    team.playerPrefix.string + owner + team.playerSuffix.string
                                else
                                    entry.ownerName().string
                                val clean = line.replace(fishmod.utils.FishConstants.STRIP_COLOR_REGEX, "").trim()
                                if (clean.isNotEmpty())
                                    FishUtil.addChatMessage(Component.literal("§8SB: §7$clean"))
                            }
                        }
                    }
                    FishUtil.addChatMessage(Component.literal("§b--- End Debug ---"))
                }
                FishConstants.SUCCESS
            }.then(
                ClientCommands.argument("sub", StringArgumentType.greedyString())
                    .executes { ctx ->
                        val arg = StringArgumentType.getString(ctx, "sub")
                        val mc = Minecraft.getInstance()
                        val parts = arg.trim().split(Regex("\\s+"), 2)
                        if (parts[0] == "cprice") {
                            if (parts.size < 2) {
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§cUsage: /fmdbg cprice <ITEM_ID>")) }
                                return@executes FishConstants.SUCCESS
                            }
                            val pid = parts[1].trim().uppercase()
                            fishmod.features.dungeon.trackers.CroesusPrices.refreshIfStale().whenComplete { _, _ ->
                                mc.schedule {
                                    FishUtil.addChatMessage(
                                        Component.literal(
                                            "§b$pid §7→ §f" + fishmod.features.dungeon.trackers.CroesusPrices.debugSource(pid)
                                        )
                                    )
                                }
                            }
                            return@executes FishConstants.SUCCESS
                        }
                        if (parts[0] == "mp") {
                            val ign = if (parts.size > 1) parts[1] else mc.player?.name?.string
                            if (ign == null) {
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§cUsage: /fmdbg mp <ign>")) }
                                return@executes FishConstants.SUCCESS
                            }
                            fishmod.utils.HypixelApi.getByName(mc, ign) { data ->
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§b$ign magicalPower=§f" + data.magicalPower)) }
                            }
                            return@executes FishConstants.SUCCESS
                        }
                        if (parts[0] == "mpraw") {
                            val ign = if (parts.size > 1) parts[1] else mc.player?.name?.string
                            if (ign == null) {
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§cUsage: /fmdbg mpraw <ign>")) }
                                return@executes FishConstants.SUCCESS
                            }
                            fishmod.utils.HypixelApi.dumpMemberKeys(mc, ign)
                            return@executes FishConstants.SUCCESS
                        }
                        if (parts[0] == "sklraw") {
                            val ign = if (parts.size > 1) parts[1] else mc.player?.name?.string
                            if (ign == null) {
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§cUsage: /fmdbg sklraw <ign>")) }
                                return@executes FishConstants.SUCCESS
                            }
                            fishmod.utils.HypixelApi.dumpSkillKeys(mc, ign)
                            return@executes FishConstants.SUCCESS
                        }
                        if (parts[0] == "skl") {
                            val ign = if (parts.size > 1) parts[1] else mc.player?.name?.string
                            if (ign == null) {
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§cUsage: /fmdbg skl <ign>")) }
                                return@executes FishConstants.SUCCESS
                            }
                            fishmod.utils.HypixelApi.getByName(mc, ign) { data ->
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§b$ign skillAverage=§f" + data.skillAverage)) }
                            }
                            return@executes FishConstants.SUCCESS
                        }
                        if (parts[0] == "col") {
                            val ign = if (parts.size > 1) parts[1] else mc.player?.name?.string
                            if (ign == null) {
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§cUsage: /fmdbg col <ign>")) }
                                return@executes FishConstants.SUCCESS
                            }
                            fishmod.utils.HypixelApi.getByName(mc, ign) { data ->
                                mc.schedule {
                                    var cataTotal = 0L
                                    for (t in data.cataTimes) cataTotal += t
                                    var masterTotal = 0L
                                    for (i in 1..7) masterTotal += data.masterTimes[i]
                                    val col = cataTotal + masterTotal * 2
                                    FishUtil.addChatMessage(Component.literal("§b--- Collection debug: $ign ---"))
                                    val cata = StringBuilder("§7cata: ")
                                    for (i in 0..7) cata.append(if (i == 0) "E" else "F$i").append("=").append(data.cataTimes[i]).append(" ")
                                    FishUtil.addChatMessage(Component.literal(cata.toString()))
                                    val master = StringBuilder("§7master: ")
                                    for (i in 1..7) master.append("M").append(i).append("=").append(data.masterTimes[i]).append(" ")
                                    FishUtil.addChatMessage(Component.literal(master.toString()))
                                    FishUtil.addChatMessage(Component.literal("§7cataTotal=§f$cataTotal §7masterTotal=§f$masterTotal"))
                                    FishUtil.addChatMessage(Component.literal("§7computed col=§f$col §7(cata×1 + master×2)"))
                                }
                            }
                            return@executes FishConstants.SUCCESS
                        }
                        if (parts[0] == "runs") {
                            val ign = if (parts.size > 1) parts[1] else mc.player?.name?.string
                            if (ign == null) {
                                mc.schedule { FishUtil.addChatMessage(Component.literal("§cUsage: /fmdbg runs <ign>")) }
                                return@executes FishConstants.SUCCESS
                            }
                            fishmod.utils.HypixelApi.getByName(mc, ign) { data ->
                                mc.schedule {
                                    FishUtil.addChatMessage(Component.literal("§b--- Runs debug: $ign ---"))
                                    FishUtil.addChatMessage(Component.literal("§7totalRuns: §f" + data.totalRuns))
                                    val cata = StringBuilder("§7cataTimes: ")
                                    for (i in 0..7) cata.append("F").append(if (i == 0) "E" else i.toString()).append("=").append(data.cataTimes[i]).append(" ")
                                    FishUtil.addChatMessage(Component.literal(cata.toString()))
                                    val master = StringBuilder("§7masterTimes: ")
                                    for (i in 1..7) master.append("M").append(i).append("=").append(data.masterTimes[i]).append(" ")
                                    FishUtil.addChatMessage(Component.literal(master.toString()))
                                    FishUtil.addChatMessage(Component.literal("§b--- End ---"))
                                }
                            }
                        }
                        FishConstants.SUCCESS
                    }
            )
        )
    }
}
