package fishmod.features.party

object PfKind {
    private val TIER = Regex("^Tier:\\s*(\\w+)")

    fun kuudraTier(plainLore: List<String>): String? {
        if (plainLore.any { it.trimStart().startsWith("Dungeon:") }) return null
        return plainLore.firstNotNullOfOrNull { TIER.find(it.trim())?.groupValues?.get(1) }
    }
}
