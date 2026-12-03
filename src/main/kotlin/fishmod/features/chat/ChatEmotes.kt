package fishmod.features.chat

import fishmod.utils.FishUtil
import fishmod.utils.config.values.FishSettings
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent

object ChatEmotes {

    private val HYPIXEL: Map<String, String> = linkedMapOf(
        "<3" to "❤",
        ":star:" to "✮",
        ":yes:" to "✔",
        ":no:" to "✖",
        ":java:" to "☕",
        ":arrow:" to "➜",
        ":shrug:" to "¯\\_(ツ)_/¯",
        ":tableflip:" to "(╯°□°）╯︵ ┻━┻",
        "o/" to "( ﾟ◡ﾟ)/",
        ":123:" to "123",
        ":totem:" to "☉_☉",
        ":typing:" to "✎...",
        ":maths:" to "√(π+x)=L",
        ":snail:" to "@'-'",
        ":thinking:" to "(0.o?)",
        ":gimme:" to "༼つ◕_◕༽つ",
        ":wizard:" to "('-')⊃━☆ﾟ.*･｡ﾟ",
        ":pvp:" to "⚔",
        ":peace:" to "✌",
        ":oof:" to "OOF",
        ":puffer:" to "<('O')>",
        "^_^" to "^_^",
        ":yey:" to "ヽ (◕◡◕) ﾉ",
        ":cat:" to "= ＾● ⋏ ●＾ =",
        ":dab:" to "<o/",
        ":dj:" to "ヽ(⌐■_■)ノ♬",
        ":snow:" to "☃",
        "^-^" to "^-^",
        "h/" to "ヽ(^◇^*)/",
        ":sloth:" to "(・⊝・)",
        ":cute:" to "(✿◠‿◠)",
        ":dog:" to "(ᵔᴥᵔ)"
    )

    private val EXTRA: Map<String, String> = linkedMapOf(
        ":wave:" to "( ﾟ◡ﾟ)/",
        ":heart:" to "❤",
        ":sun:" to "☀",
        ":moon:" to "☾",
        ":cloud:" to "☁",
        ":umbrella:" to "☂",
        ":lenny:" to "( ͡° ͜ʖ ͡°)",
        ":unflip:" to "┬─┬ ノ( ゜-゜ノ)",
        ":bear:" to "ʕ•ᴥ•ʔ",
        ":disapprove:" to "ಠ_ಠ",
        ":happy:" to "(◕‿◕)",
        ":sad:" to "(╥﹏╥)",
        ":angry:" to "(╬ಠ益ಠ)",
        ":hug:" to "(っ◕‿◕)っ",
        ":cry:" to "(ಥ_ಥ)",
        ":sleep:" to "(－_－) zzZ",
        ":love:" to "(♥‿♥)",
        ":wink:" to "(^_~)",
        ":cool:" to "(⌐■_■)",
        ":run:" to "ε=ε=┌( >_<)┘",
        ":fish:" to "><>",
        ":sparkle:" to "✧",
        ":music:" to "♫",
        ":skull:" to "☠",
        ":crown:" to "♔",
        ":flower:" to "✿",
        ":warn:" to "⚠",
        ":infinity:" to "∞",
        ":diamond:" to "♦",
        ":spade:" to "♠",
        ":clover:" to "♣",
        ":bow:" to "➶",
        ":check:" to "☑",
        ":gg:" to "GG",
        ":owo:" to "OwO",
        ":uwu:" to "UwU"
    )

    private val ALL: Map<String, String> = EXTRA + HYPIXEL

    @JvmStatic
    fun init() {
        ClientSendMessageEvents.MODIFY_CHAT.register { msg -> replace(msg) }
        ClientCommandRegistrationCallback.EVENT.register { d, _ ->
            d.register(ClientCommands.literal("fmemotes").executes { guide(); 1 })
        }
    }

    private var seenMvpPlusPlus = false

    private fun hasMvpPlusPlus(): Boolean {
        if (seenMvpPlusPlus) return true
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return false
        val info = mc.connection?.getPlayerInfo(player.uuid)
        val found = info?.tabListDisplayName?.string?.contains("MVP++") == true ||
            player.displayName?.string?.contains("MVP++") == true
        if (found) seenMvpPlusPlus = true
        return found
    }

    @JvmStatic
    fun replace(msg: String): String {
        if (!FishSettings.chatEmotes) return msg
        if (msg.startsWith("/")) return msg
        if (ALL.keys.none { msg.contains(it) }) return msg
        val table = if (hasMvpPlusPlus()) EXTRA else ALL
        return msg.split(" ").joinToString(" ") { table[it] ?: it }
    }

    private fun guide() {
        FishUtil.addChatMessage(Component.literal("§6§lFishMod Emotes §7(type the code as its own word, hover to see, click to paste)"))
        line("§eHypixel (MVP++ free)", HYPIXEL)
        line("§bFishMod extras", EXTRA)
    }

    private fun line(title: String, map: Map<String, String>) {
        val c = Component.literal("$title§7: ")
        map.forEach { (k, v) ->
            c.append(Component.literal("§f$k ").withStyle { s ->
                s.withHoverEvent(HoverEvent.ShowText(Component.literal(v)))
                    .withClickEvent(ClickEvent.SuggestCommand(k))
            })
        }
        FishUtil.addChatMessage(c)
    }
}
