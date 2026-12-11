package fishmod.features.general

import fishmod.utils.debug.FishDiag
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import fishmod.utils.FishConstants
import fishmod.utils.FishUtil
import fishmod.utils.config.FishPaths
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

object CommandAliases {

    data class Entry(private val aliasValue: String, private val commandValue: String) {
        fun alias(): String = aliasValue
        fun command(): String = commandValue
    }

    private val FILE: Path = Paths.get(FishPaths.CONFIG_PATH + "command_aliases.txt")
    private val entries: MutableList<Entry> = ArrayList()
    private var loaded = false

    private var liveDispatcher: CommandDispatcher<FabricClientCommandSource>? = null

    @JvmStatic
    fun all(): List<Entry> {
        ensureLoaded()
        return java.util.Collections.unmodifiableList(entries)
    }

    @JvmStatic
    fun registerAll(dispatcher: CommandDispatcher<FabricClientCommandSource>) {
        ensureLoaded()
        liveDispatcher = dispatcher
        for (e in entries) registerNode(dispatcher, e)
    }

    @JvmStatic
    fun replaceAll(newEntries: List<Entry>) {
        ensureLoaded()
        entries.clear()
        entries.addAll(newEntries)
        save()
        val dispatcher = liveDispatcher
        if (dispatcher != null) {
            for (e in entries) registerNode(dispatcher, e)
        }
    }

    private fun registerNode(dispatcher: CommandDispatcher<FabricClientCommandSource>, e: Entry) {
        var alias = e.alias().trim()
        if (alias.startsWith("/")) alias = alias.substring(1)
        val target = e.command().trim()
        if (alias.isBlank() || target.isBlank()) return

        try {
        dispatcher.register(
            ClientCommands.literal(alias)
                .executes { _ -> FishUtil.executeCommand(target); FishConstants.SUCCESS }
                .then(
                    ClientCommands.argument("args", StringArgumentType.greedyString())
                        .executes { ctx ->
                            FishUtil.executeCommand(target + " " + StringArgumentType.getString(ctx, "args"))
                            FishConstants.SUCCESS
                        }
                )
        )
        } catch (ex: Exception) {
            FishDiag.fail("CommandAliases.3", "failed to register alias '$alias' -> '$target'", ex)
        }
    }

    private fun ensureLoaded() {
        if (!loaded) { load(); loaded = true }
    }

    private fun load() {
        entries.clear()
        if (!Files.exists(FILE)) return
        try {
            for (line in Files.readAllLines(FILE)) {
                val parts = line.split("\t", limit = 2)
                if (line.isNotBlank()) FishDiag.check(parts.size == 2, "CommandAliases.4") { "malformed alias line (no tab): '$line'" }
                if (parts.size == 2 && parts[0].isNotBlank()) entries.add(Entry(parts[0].trim(), parts[1].trim()))
            }
        } catch (e: IOException) {
            FishDiag.fail("CommandAliases.1", "failed to read $FILE", e)
        }
    }

    private fun save() {
        try {
            Files.createDirectories(FILE.parent)
            val sb = StringBuilder()
            for (e in entries) sb.append(e.alias()).append('\t').append(e.command()).append('\n')
            fishmod.utils.SafeFiles.writeAtomic(FILE, sb.toString())
        } catch (e: IOException) {
            FishDiag.fail("CommandAliases.2", "failed to write $FILE (${entries.size} entries)", e)
        }
    }
}
