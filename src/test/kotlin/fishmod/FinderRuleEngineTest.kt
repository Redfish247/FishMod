package fishmod

import fishmod.features.party.finder.FinderFacts
import fishmod.features.party.finder.FinderRegistry
import fishmod.features.party.finder.Rule
import fishmod.features.party.finder.RuleEngine
import fishmod.features.party.finder.RuleEngine.State
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FinderRuleEngineTest {
    private val facts = FinderFacts(
        stats = mapOf("cata.level" to 51.0, "class.mage" to 47.0, "slayer.level.Voidgloom" to 7.0),
        pbSPlus = mapOf("M7" to 280, "M5" to 150),
        pbS = mapOf("M7" to 250, "M4" to 200),
        items = setOf("TERMINATOR", "INFERNAL_TERROR_CHESTPLATE"),
        griffin = 4,
        stars = mapOf("TERMINATOR" to 5),
    )

    private fun state(r: Rule, f: FinderFacts? = facts, mode: String = "M7") = RuleEngine.evaluate(r, f, mode).state

    @Test fun registryLoads() = assertTrue(FinderRegistry.data.acts.any { it.id == "kuudra" && it.roles == listOf("DPS", "Stun") })

    @Test fun pbSPlus() {
        assertEquals(State.OK, state(Rule("pb", floor = "M7", rank = "S+", maxSec = 280)))
        assertEquals(State.FAIL, state(Rule("pb", floor = "M7", rank = "S+", maxSec = 279)))
    }

    @Test fun sPlusCountsAsS() {
        assertEquals(State.OK, state(Rule("pb", floor = "M7", rank = "S", maxSec = 250)))
        assertEquals(State.OK, state(Rule("pb", floor = "M5", rank = "S", maxSec = 150)))
    }

    @Test fun pbrUsesWorst() {
        assertEquals(State.FAIL, state(Rule("pbr", floors = listOf("M5", "M7"), rank = "S+", maxSec = 200)))
        assertEquals(State.OK, state(Rule("pbr", floors = listOf("M5", "M7"), rank = "S+", maxSec = 280)))
        assertEquals(State.FAIL, state(Rule("pbr", floors = listOf("M4", "M7"), rank = "S+", maxSec = 999)))
    }

    @Test fun statAndClass() {
        assertEquals(State.OK, state(Rule("stat", stat = "cata.level", min = 50.0)))
        assertEquals(State.FAIL, state(Rule("cls", cls = "Mage", min = 48.0)))
        assertEquals(State.FAIL, state(Rule("stat", stat = "mp", min = 1.0)))
    }

    @Test fun slayerLevelUsesListingBoss() {
        assertEquals(State.OK, state(Rule("stat", stat = "slayer.level", min = 7.0), mode = "Voidgloom"))
        assertEquals(State.FAIL, state(Rule("stat", stat = "slayer.level", min = 1.0), mode = "Inferno"))
    }

    @Test fun itemsMatchPrefixedVariants() {
        assertEquals(State.OK, state(Rule("item", item = "TERROR_CHESTPLATE")))
        assertEquals(State.FAIL, state(Rule("item", item = "HYPERION")))
        assertEquals(State.UNKNOWN, state(Rule("item", item = "HYPERION"), FinderFacts(emptyMap(), emptyMap(), emptyMap(), null, -1)))
    }

    @Test fun itemStars() {
        assertEquals(State.OK, state(Rule("item", item = "TERMINATOR", stars = 5)))
        assertEquals(State.FAIL, state(Rule("item", item = "TERMINATOR", stars = 6)))
        assertEquals(State.FAIL, state(Rule("item", item = "TERROR_CHESTPLATE", stars = 1)))
    }

    @Test fun griffinThatOrHigher() {
        assertEquals(State.OK, state(Rule("griffin", rarity = "EPIC")))
        assertEquals(State.OK, state(Rule("griffin", rarity = "LEGENDARY")))
        assertEquals(State.FAIL, state(Rule("griffin", rarity = "MYTHIC")))
    }

    @Test fun noDataIsUnknownAndBlocks() {
        val checks = RuleEngine.evaluateAll(listOf(Rule("stat", stat = "cata.level", min = 1.0)), null, "M7")
        assertEquals(State.UNKNOWN, checks[0].state)
        assertTrue(!RuleEngine.passes(checks))
    }

    @Test fun kickOnlyOnFail() {
        val rules = listOf(Rule("stat", stat = "cata.level", min = 60.0), Rule("item", item = "HYPERION"))
        assertTrue(RuleEngine.failures(RuleEngine.evaluateAll(rules, null, "M7")).isEmpty())
        val noApi = FinderFacts(stats = mapOf("cata.level" to 51.0), pbSPlus = emptyMap(), pbS = emptyMap(), items = null, griffin = -1)
        assertEquals(1, RuleEngine.failures(RuleEngine.evaluateAll(rules, noApi, "M7")).size)
    }

    @Test fun absentApiPathIsUnknown() {
        val f = FinderFacts(stats = mapOf("mp" to Double.NaN), pbSPlus = emptyMap(), pbS = emptyMap(), items = emptySet(), griffin = -2)
        assertEquals(State.UNKNOWN, state(Rule("stat", stat = "mp", min = 1.0), f))
        assertEquals(State.UNKNOWN, state(Rule("griffin", rarity = "EPIC"), f))
    }

    @Test fun emptyPbrIsUnknown() = assertEquals(State.UNKNOWN, state(Rule("pbr", floors = emptyList(), rank = "S", maxSec = 300)))
}
