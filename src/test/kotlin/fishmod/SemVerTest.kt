package fishmod

import fishmod.utils.update.SemVer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SemVerTest {
    private fun v(s: String, mc: String? = null) = SemVer.parse(s, mc)!!

    @Test fun twoDigitPatchWithMcSuffix() = assertEquals(v("1.7.8"), v("1.7.08-26.2", "26.2"))
    @Test fun numericOrderNotText() = assertTrue(v("1.7.10") > v("1.7.9"))
    @Test fun preReleaseBeforeRelease() = assertTrue(v("1.8.0-beta") < v("1.8.0"))
    @Test fun numericPreBeforeTextPre() = assertTrue(v("1.8.0-1") < v("1.8.0-beta"))
    @Test fun prefixAndBuildIgnored() = assertEquals(v("1.8.1"), v("v1.8.1+abc"))
    @Test fun dungeonsSuffixIgnored() = assertEquals(v("1.8.1"), v("1.8.1-dungeons"))

    @Test fun garbageIsNull() {
        assertNull(SemVer.parse(null))
        assertNull(SemVer.parse("abc"))
        assertNull(SemVer.parse("1.x"))
    }
}
