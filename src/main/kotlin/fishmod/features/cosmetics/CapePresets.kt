package fishmod.features.cosmetics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

object CapePresets {

    private const val W = CustomCape.W
    private const val H = CustomCape.H

    private class Preset(val frames: Int, val scale: Int = 1, val px: (x: Int, y: Int, t: Float) -> Int)

    private fun hash(a: Int, b: Int, c: Int): Int {
        var v = a * 73856093 xor b * 19349663 xor c * 83492791
        v = v xor (v ushr 13)
        v *= 0x5bd1e995
        return v xor (v ushr 15)
    }

    private fun matrix(x: Int, y: Int, t: Float): Int {
        val c = x / 4
        val r = y / 6
        val f = (t * 16).toInt()
        val rows = 24
        val speed = 1 + (hash(c, 0, 1) and 1)
        val head = (hash(c, 0, 2).and(0xFFFF) + f * speed * rows / 16) % rows
        val d = ((head - r) % rows + rows) % rows
        val gx = x % 4
        val gy = y % 6
        val bg = 0xFF020A03.toInt()
        if (gx == 3 || gy == 5) return bg
        val on = hash(c, r, if (d < 8) f / 2 else 0) ushr (gy * 3 + gx) and 1 == 1
        if (!on) return bg
        return when {
            d == 0 -> 0xFFD8FFD8.toInt()
            d < 8 -> mix(0xFF0B4A14.toInt(), 0xFF2CFF5A.toInt(), 1f - d / 8f)
            else -> 0xFF07240C.toInt()
        }
    }

    private val ALL = linkedMapOf(
        "Matrix (animated)" to Preset(16, 3, ::matrix),
        "Ocean" to Preset(1) { _, y, _ -> mix(0xFF0B3D91.toInt(), 0xFF3FD0E0.toInt(), y / 17f) },
        "Sunset" to Preset(1) { _, y, _ -> mix(0xFFFF8A3D.toInt(), 0xFF5B2A86.toInt(), y / 17f) },
        "Checker" to Preset(1) { x, y, _ -> if ((x / 2 + y / 2) % 2 == 0) 0xFF111111.toInt() else 0xFFEEEEEE.toInt() },
        "Rainbow (animated)" to Preset(16) { _, y, t -> hsv(((y / 17f + t) % 1f + 1f) % 1f, 0.85f, 1f) },
        "Fire (animated)" to Preset(8) { x, y, t ->
            val a = t * 2f * PI.toFloat()
            val heat = y / 17f + 0.15f * sin(x * 1.3f + a) + 0.1f * sin(x * 0.5f - 2f * a)
            if (heat < 0.5f) mix(0xFF2A0500.toInt(), 0xFFD8300A.toInt(), heat * 2f)
            else mix(0xFFD8300A.toInt(), 0xFFFFE04A.toInt(), (heat - 0.5f) * 2f)
        },
        "Pulse (animated)" to Preset(12) { _, y, t ->
            mix(0xFF2A0F4A.toInt(), 0xFFB45CFF.toInt(), 0.5f + 0.5f * sin(t * 2f * PI.toFloat() + y * 0.35f))
        },
        "Scanline (animated)" to Preset(16) { _, y, t ->
            val d = abs(y / 17f - t)
            mix(0xFF0A1A0A.toInt(), 0xFF5CFF7A.toInt(), (1f - minOf(d, 1f - d) * 8f).coerceIn(0f, 1f))
        },
    )

    const val PREFIX = "Preset: "

    fun names(): List<String> = ALL.keys.map { PREFIX + it }

    fun width(name: String): Int = W * (ALL[name.removePrefix(PREFIX)]?.scale ?: 1)

    fun sheet(name: String): IntArray? {
        val p = ALL[name.removePrefix(PREFIX)] ?: return null
        val w = W * p.scale
        val n = w * H * p.scale
        return IntArray(n * p.frames) { i ->
            val f = i / n
            val j = i % n
            p.px(j % w, j / w, f.toFloat() / p.frames)
        }
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(s: Int) = ((a ushr s and 0xFF) * (1 - k) + (b ushr s and 0xFF) * k).toInt() shl s
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    private fun hsv(h: Float, s: Float, v: Float): Int {
        val i = (h * 6).toInt() % 6
        val f = h * 6 - (h * 6).toInt()
        val p = v * (1 - s); val q = v * (1 - f * s); val u = v * (1 - (1 - f) * s)
        val (r, g, b) = when (i) { 0 -> Triple(v, u, p); 1 -> Triple(q, v, p); 2 -> Triple(p, v, u); 3 -> Triple(p, q, v); 4 -> Triple(u, p, v); else -> Triple(v, p, q) }
        return (0xFF shl 24) or ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (b * 255).toInt()
    }
}
