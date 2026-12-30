package matheo1712.cobbletrainers

import com.google.gson.JsonParser
import matheo1712.cobbletrainers.battle.TrainerLabelRules
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The Czech file is shipped in place of the English one (`default_language` in
 * `gradle.properties`), so a key missing from it would have no text to fall back to.
 */
class LanguageFilesTest {

    // Read from the sources: the built en_us.json may be another language. The tests do not run in
    // the module's folder, so it is looked up from wherever they do.
    private val langFolder: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .flatMap { sequenceOf(it, File(it, "common")) }
        .map { File(it, "src/main/resources/assets/cobblemon-trainers/lang") }
        .first { it.isDirectory }

    private fun texts(language: String): Map<String, String> =
        JsonParser.parseString(File(langFolder, "$language.json").readText())
            .asJsonObject.entrySet().associate { it.key to it.value.asString }

    /** The arguments a text uses, by position: `%s %s` and `%2$s %1$s` both take 1 and 2. */
    private fun arguments(text: String): Set<Int> {
        var next = 0
        return Regex("%(?:(\\d+)\\$)?s").findAll(text)
            .map { it.groupValues[1].toIntOrNull() ?: ++next }.toSet()
    }

    @Test
    fun `every language has the same keys and arguments`() {
        val english = texts("en_us")
        for (language in listOf("cs_cz", "fr_fr")) {
            val translated = texts(language)
            assertEquals(language, english.keys, translated.keys)
            for ((key, text) in english) {
                assertEquals("$language $key", arguments(text), arguments(translated.getValue(key)))
            }
        }
    }

    @Test
    fun `a label without a text reads as itself`() {
        assertEquals("custom_one, custom_two", TrainerLabelRules.describe(listOf("custom_one", "custom_two")).string)
        assertEquals("", TrainerLabelRules.describe(emptyList()).string)
    }
}
