package fishmod.utils.debug
import fishmod.compat.hud
import fishmod.compat.showScreen
import fishmod.compat.curScreen

import com.mojang.brigadier.CommandDispatcher
import fishmod.mixin.accessors.BossBarHudAccessor
import fishmod.utils.FishConstants
import fishmod.utils.FishUtil
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.commands.CommandBuildContext
import net.minecraft.network.chat.Component
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.function.Consumer

object FishDebug {

    @JvmField
    val LOGGER: Logger = LoggerFactory.getLogger(FishConstants.NAMESPACE)

    internal var sendDebug = false

    @JvmField
    var sendSound = false

    @JvmField
    var termInfo = false

    @JvmField
    var renderPositions = false

    @JvmField
    var sendNotiDebug = false

    @JvmField
    var ssDebug = false

    @JvmField
    var roomCores = false

    @JvmField
    var dragonDebug = false

    @JvmField
    var leapDebug = false

    @JvmField var skipExtract = false
    @JvmField var skipCull = false
    @JvmField var skipScale = false
    @JvmField var skipName = false
    @JvmField var skipEcCompat = false

    @Suppress("UNCHECKED_CAST")
    private val devCommands = runCatching {
        Class.forName("fishmod.devcmd.DevCommands").getField("INSTANCE").get(null) as Consumer<CommandDispatcher<FabricClientCommandSource>>
    }.getOrNull()

    @JvmStatic
    fun init() {
        ClientCommandRegistrationCallback.EVENT.register(ClientCommandRegistrationCallback { dispatcher, registryAccess ->
            registerCommands(dispatcher, registryAccess)
        })
    }

    private fun registerCommands(
        dispatcher: CommandDispatcher<FabricClientCommandSource>,
        registryAccess: CommandBuildContext
    ) {

        dispatcher.register(
            ClientCommands.literal("fm")
                .executes { _ ->
                    Minecraft.getInstance().schedule { Minecraft.getInstance().showScreen(fishmod.features.FishModScreen()) }
                    FishConstants.SUCCESS
                }
                .then(
                    ClientCommands.literal("bossbars")
                        .executes { _ ->
                            val mc = Minecraft.getInstance()
                            val accessor = mc.hud.bossOverlay as BossBarHudAccessor
                            val bars = accessor.bossBars
                            if (bars == null || bars.isEmpty()) {
                                FishUtil.addChatMessage(Component.literal("§cNo boss bars active."))
                            } else {
                                bars.values.forEach { bar ->
                                    val stripped = bar.name.string.replace(fishmod.utils.FishConstants.STRIP_COLOR_REGEX, "").trim()
                                    FishUtil.addChatMessage(Component.literal("§eBar: §f\"" + stripped + "\" §7(" + String.format("%.1f%%", bar.progress * 100f) + ")"))
                                }
                            }
                            FishConstants.SUCCESS
                        }
                )
        )

        dispatcher.register(ClientCommands.literal("fm").then(BoardReport.command("bug")).then(BoardReport.command("suggest")).then(
            ClientCommands.literal("tests")
                .requires { fishmod.utils.DevOnly.isDev() }
                .executes { _ ->
                    val mc = Minecraft.getInstance()
                    mc.execute {
                        net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(mc.curScreen, java.net.URI("https://fishmod.dev/dashboard/claude-changelog"))
                    }
                    FishConstants.SUCCESS
                }
        ))

        devCommands?.accept(dispatcher)
    }

    @JvmStatic
    fun sendDebugMessage(text: Component) {
        if (sendDebug) {
            FishUtil.addChatMessage(text)
        }
    }
}
