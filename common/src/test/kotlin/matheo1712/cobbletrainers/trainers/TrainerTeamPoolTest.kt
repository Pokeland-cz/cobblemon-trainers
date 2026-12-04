package matheo1712.cobbletrainers.trainers

import com.google.gson.Gson
import net.minecraft.resources.ResourceLocation
import kotlin.random.Random
import kotlin.test.*

class TrainerTeamPoolTest {
    private fun draw(fixed: List<String>, pool: List<String>, size: Int, seed: Int = 1) =
        TrainerTeamPool.draw(fixed, pool, { it.substringBefore('#') }, size, Random(seed))

    @Test fun `a trainer without a pool keeps a fixed team`() {
        val gson = Gson()
        assertFalse(gson.fromJson("{}", TrainerDefinition::class.java).isRandom())
        assertFalse(gson.fromJson("""{"teamPool":{}}""", TrainerDefinition::class.java).isRandom())

        val random = gson.fromJson("""{"teamPool":{"pools":["factory/ou"],"types":["Water"]}}""", TrainerDefinition::class.java)
        assertTrue(random.isRandom())
        assertEquals(6, random.teamPool!!.size)
        assertEquals(6, random.displayedTeamSize())
        assertEquals(setOf("water"), random.teamPool!!.typeNames())
    }

    @Test fun `a bare pool name is one of the mod's own`() {
        assertEquals(ResourceLocation.parse("cobblemon-trainers:factory/ou"), TrainerTeamPool.idOf("factory/ou"))
        assertEquals(ResourceLocation.parse("pack:water"), TrainerTeamPool.idOf(" Pack:Water "))
        assertNull(TrainerTeamPool.idOf(""))
    }

    @Test fun `size is held to what a party can be`() {
        assertEquals(6, TrainerTeamPool(size = 9, sets = listOf("x")).clampedSize)
        assertEquals(1, TrainerTeamPool(size = 0, sets = listOf("x")).clampedSize)
    }

    @Test fun `the draw fills the team and never repeats a species`() {
        val pool = listOf("a#1", "a#2", "b#1", "c#1", "c#2", "d#1", "e#1", "f#1", "g#1")
        repeat(50) { seed ->
            val drawn = draw(listOf("a"), pool, 6, seed)
            assertEquals(5, drawn.size)
            val species = drawn.map { it.substringBefore('#') }
            assertEquals(species.distinct(), species)
            assertFalse("a" in species, "the fixed core's species is never drawn again")
        }
    }

    @Test fun `a pool too small gives a shorter team`() {
        assertEquals(listOf("b#1"), draw(listOf("a"), listOf("a#1", "b#1", "b#2").take(2), 6))
        assertEquals(2, draw(emptyList(), listOf("a#1", "a#2", "b#1"), 6).size)
    }

    @Test fun `a full fixed core draws nothing`() {
        assertTrue(draw(listOf("a", "b"), listOf("c#1"), 2).isEmpty())
    }

    @Test fun `different battles draw different teams`() {
        val pool = (1..30).map { "s$it#1" }
        val teams = (0 until 10).map { draw(emptyList(), pool, 6, it).toSet() }.toSet()
        assertTrue(teams.size > 1)
    }
}

class ShippedPoolsTest {
    private val tiers = listOf("uber", "ou", "uu", "ru", "nu", "pu", "lc", "bss")

    @Test fun `every shipped factory pool loads and holds one Pokémon per entry`() {
        for (tier in tiers) {
            val path = "/data/cobblemon-trainers/${TrainerPools.DATAPACK_DIRECTORY}/factory/$tier.json"
            val stream = javaClass.getResourceAsStream(path) ?: fail("missing $path")
            val pool = stream.bufferedReader().use { PackJson.read(Gson(), it, TrainerPool::class.java) }
            assertTrue(pool.sets.size >= 6, "$tier holds too few sets for a team")
            pool.sets.forEach { set ->
                assertEquals(1, matheo1712.cobbletrainers.parser.ShowdownTeamParser.countPokemon(listOf(set)), set)
                assertFalse("Level:" in set, "shipped sets leave the level to battle.level")
            }
        }
    }
}
