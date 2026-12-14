package fishmod

import fishmod.features.party.PfKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PfKindTest {
    @Test fun kuudraTierRead() = assertEquals("Infernal", PfKind.kuudraTier(listOf("Tier: Infernal Tier", "Note: hi", "Members:", " Fishy (0)", " Empty")))
    @Test fun dungeonIsNotKuudra() = assertNull(PfKind.kuudraTier(listOf("Dungeon: Master Mode The Catacombs", "Floor: Floor VII", "Tier: whatever")))
    @Test fun noTierLine() = assertNull(PfKind.kuudraTier(listOf("Note: Tier: fake", "Members:")))
}
