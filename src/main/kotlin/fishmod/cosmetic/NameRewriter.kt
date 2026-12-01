package fishmod.cosmetic

import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import java.util.Optional

object NameRewriter {

    /** Applies your own nick and other players' resolved nicks to a component (same swap the GUI text hook does). */
    @JvmStatic
    fun swapNick(text: Component?): Component? {
        if (text == null) return null
        if (!NickState.isActive() && RemoteNicks.isEmpty()) return text
        return try {
            var out: Component? = text
            if (NickState.isActive()) {
                val real = NickState.realName()
                if (real.isNotEmpty() && out!!.string.contains(real)) out = replaceName(out, real, NickState.asComponent())
            }
            RemoteNicks.applyResolvedOnly(out)
        } catch (t: Throwable) {
            fishmod.utils.debug.FishDiag.fail("NameRewriter.swapNick", "nick swap failed", t)
            text
        }
    }

    @JvmStatic
    fun replaceName(original: Component?, realName: String?, replacement: Component): Component? {
        if (original == null || realName == null || realName.isEmpty()) return original
        if (!original.string.contains(realName)) return original

        val segs = ArrayList<Segment>()
        original.visit({ style, text ->
            if (text.isNotEmpty()) segs.add(Segment(text, style))
            Optional.empty<Any>()
        }, Style.EMPTY)

        val sb = StringBuilder()
        for (s in segs) sb.append(s.text)
        val full = sb.toString()
        if (!full.contains(realName)) return original

        val cosmetic = replacement.string
        val nameOffInCosmetic = cosmetic.indexOf(realName)

        val out: MutableComponent = Component.empty()
        var charPos = 0
        while (true) {
            val idx = full.indexOf(realName, charPos)
            if (idx < 0) break
            if (nameOffInCosmetic >= 0) {
                val blockStart = idx - nameOffInCosmetic
                if (blockStart >= charPos
                    && blockStart + cosmetic.length <= full.length
                    && full.regionMatches(blockStart, cosmetic, 0, cosmetic.length)
                ) {
                    appendRange(out, segs, charPos, blockStart)
                    out.append(withRealNameHover(replacement, realName, styleAt(segs, idx)))
                    charPos = blockStart + cosmetic.length
                    continue
                }
            }
            appendRange(out, segs, charPos, idx)
            out.append(withRealNameHover(replacement, realName, styleAt(segs, idx)))
            charPos = idx + realName.length
        }
        appendRange(out, segs, charPos, full.length)
        return out
    }

    private fun styleAt(segs: List<Segment>, at: Int): Style {
        var pos = 0
        for (s in segs) {
            pos += s.text.length
            if (at < pos) return s.style
        }
        return Style.EMPTY
    }

    private fun withRealNameHover(replacement: Component, realName: String, base: Style): MutableComponent {
        val hover = HoverEvent.ShowText(Component.literal("§7Real name: §f$realName"))
        val root = Component.empty().setStyle(base.withHoverEvent(hover))
        root.append(replacement.copy())
        return root
    }

    @JvmStatic
    fun dropVisiblePrefix(original: Component, count: Int): Component {
        val out: MutableComponent = Component.empty()
        var left = count
        original.visit({ style, text ->
            val sb = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '§' && i + 1 < text.length) {
                    sb.append(c).append(text[i + 1]); i += 2; continue
                }
                if (left > 0) left-- else sb.append(c)
                i++
            }
            if (sb.isNotEmpty()) out.append(Component.literal(sb.toString()).setStyle(style))
            Optional.empty<Any>()
        }, Style.EMPTY)
        return out
    }

    private fun appendRange(out: MutableComponent, segs: List<Segment>, from: Int, to: Int) {
        if (from >= to) return
        var pos = 0
        for (s in segs) {
            val segEnd = pos + s.text.length
            if (segEnd <= from) {
                pos = segEnd
                continue
            }
            if (pos >= to) break
            val sliceFrom = maxOf(0, from - pos)
            val sliceTo = minOf(s.text.length, to - pos)
            if (sliceTo > sliceFrom) {
                out.append(Component.literal(s.text.substring(sliceFrom, sliceTo)).setStyle(s.style))
            }
            pos = segEnd
        }
    }

    private data class Segment(val text: String, val style: Style)
}
