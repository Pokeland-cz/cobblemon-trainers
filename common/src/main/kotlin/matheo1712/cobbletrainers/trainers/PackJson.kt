package matheo1712.cobbletrainers.trainers

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.Reader

/**
 * Reads a pack's JSON into one of our data classes, without letting a `null` through where
 * Kotlin promised there would be none.
 *
 * Gson reads leniently whatever we ask - `fromJson(Reader)` forces it - and lenient Gson turns
 * the trailing comma of `["a", "b",]` into a third element, `null`. It also takes an explicit
 * `"team": null` at its word. Neither is stopped by Kotlin's non-null types, since Gson writes
 * fields reflectively, so the file used to load without a word and fail much later: a spawner
 * block's tick, a Battle Phone listing, a client drawing an intro.
 *
 * The answer is to clean the tree before binding it:
 * - a `null` inside an array is dropped, which is what the author of a trailing comma meant;
 * - a `null` member of an object is dropped too, so the field keeps its default - except the
 *   members of [MEANINGFUL_NULLS], where `null` is a choice rather than an absence.
 *
 * Lenient parsing itself is kept on purpose: comments and the like are read today, and a
 * stricter reader would break packs that work.
 */
object PackJson {

    /**
     * Members whose `null` says something their default does not. `battle.music: null` is a
     * silent trainer, where leaving the field out plays the default theme.
     */
    private val MEANINGFUL_NULLS = setOf("music")

    fun <T> read(gson: Gson, reader: Reader, type: Class<T>): T {
        val tree = scrub(JsonParser.parseReader(reader))
        return gson.fromJson(tree, type) ?: throw IllegalArgumentException("The file is empty")
    }

    private fun scrub(element: JsonElement): JsonElement = when (element) {
        is JsonArray -> JsonArray().also { cleaned ->
            element.forEach { if (!it.isJsonNull) cleaned.add(scrub(it)) }
        }
        is JsonObject -> JsonObject().also { cleaned ->
            element.entrySet().forEach { (key, value) ->
                when {
                    !value.isJsonNull -> cleaned.add(key, scrub(value))
                    key in MEANINGFUL_NULLS -> cleaned.add(key, value)
                }
            }
        }
        else -> element
    }
}
