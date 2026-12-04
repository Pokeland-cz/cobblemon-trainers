package matheo1712.cobbletrainers.trainers

import com.google.gson.Gson
import java.io.StringReader
import kotlin.test.*

class PackJsonTest {
    private fun read(json: String) = PackJson.read(Gson(), StringReader(json), TrainerDefinition::class.java)

    @Test fun `trailing commas never leave a null in a list`() {
        val trainer = read("""{"team": ["Pikachu", "Eevee",], "rewards": [{"item": "minecraft:diamond"},]}""")
        assertEquals(listOf("Pikachu", "Eevee"), trainer.team)
        assertEquals(1, trainer.rewards.size)
    }

    @Test fun `an explicit null falls back to the default`() {
        val trainer = read("""{"name": null, "team": null}""")
        assertEquals(TrainerDefinition().name, trainer.name)
        assertEquals(emptyList(), trainer.team)
    }

    @Test fun `a null music is still a silent trainer`() {
        assertNull(read("""{"battle": {"music": null}}""").battle.music)
        assertEquals(TrainerDefinition().battle.music, read("{}").battle.music)
    }

    @Test fun `an empty file is an error rather than a null definition`() {
        assertFailsWith<IllegalArgumentException> { read("") }
    }
}
