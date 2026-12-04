package matheo1712.cobbletrainers.trainers

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import matheo1712.cobbletrainers.CobblemonTrainers
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.packs.resources.ResourceManager

/**
 * A file of Showdown sets that trainers draw their team from - see [TrainerTeamPool].
 *
 * @param sets One Pokémon per entry, written exactly like a trainer's `team`.
 */
data class TrainerPool(val sets: List<String> = emptyList())

/**
 * In-memory registry of the team pools, filled from datapacks like the trainers and intros:
 * `data/<namespace>/cobblemontrainers/pools/<path>.json`, ID `<namespace>:<path>`.
 *
 * The mod ships the Battle Factory sets of Cobblemon's own Showdown bundle as
 * `cobblemon-trainers:factory/<tier>`, written by `scripts/convert-factory-sets.py`. They are
 * pool files and nothing more, so a pack may override or copy them like any other.
 *
 * A pool is only text here. Reading its sets through Cobblemon's registries is
 * [TrainerSpawner]'s business, once per reload and only for the pools a trainer draws from.
 */
object TrainerPools {

    /** Directory scanned inside datapacks, under [CobblemonTrainers.DATAPACK_ROOT]. */
    const val DATAPACK_DIRECTORY = "${CobblemonTrainers.DATAPACK_ROOT}/pools"

    private const val JSON_EXTENSION = ".json"

    private val GSON: Gson = GsonBuilder().create()

    private val pools = mutableMapOf<ResourceLocation, TrainerPool>()

    fun reload(manager: ResourceManager) {
        pools.clear()

        manager.listResources(DATAPACK_DIRECTORY) { path -> path.path.endsWith(JSON_EXTENSION) }
            .forEach { (location, resource) ->
                val id = ResourceLocation.fromNamespaceAndPath(
                    location.namespace,
                    location.path.removePrefix("$DATAPACK_DIRECTORY/").removeSuffix(JSON_EXTENSION)
                )
                try {
                    resource.open().use { stream ->
                        stream.bufferedReader().use { reader ->
                            pools[id] = PackJson.read(GSON, reader, TrainerPool::class.java)
                        }
                    }
                } catch (e: Exception) {
                    CobblemonTrainers.LOGGER.error("Failed to load team pool {}", location, e)
                }
            }

        CobblemonTrainers.LOGGER.info("Loaded {} team pool(s): {}", pools.size, pools.keys.joinToString(", "))
    }

    fun get(id: ResourceLocation): TrainerPool? = pools[id]

    fun ids(): Set<ResourceLocation> = pools.keys
}
