package matheo1712.cobbletrainers.trainers

import com.cobblemon.mod.common.api.types.ElementalTypes
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.battle.TrainerBattleInteraction
import matheo1712.cobbletrainers.parser.ShowdownTeamParser
import net.minecraft.resources.ResourceLocation
import java.util.Locale
import kotlin.random.Random

/**
 * Where a trainer draws a new team from before every battle - the `teamPool` block.
 *
 * The trainer's `team` stays: it is the core that is always fielded, an ace or a signature
 * Pokémon, and the pool fills the rest of the team up to [size]. See `docs/DATAPACK.md`.
 *
 * @param size How many Pokémon the trainer fields, `team` included.
 * @param sets Showdown sets written in the trainer file itself.
 * @param pools Pool files to draw from as well, as `<namespace>:<path>` - see [TrainerPools].
 *   A bare name is one of the mod's own, so `factory/ou` is `cobblemon-trainers:factory/ou`.
 * @param types Only the Pokémon of [pools] carrying at least one of these types are drawn.
 *   [sets] are not filtered: they were written for this trainer on purpose.
 */
data class TrainerTeamPool(
    val size: Int = MAX_SIZE,
    val sets: List<String> = emptyList(),
    val pools: List<String> = emptyList(),
    val types: List<String> = emptyList()
) {

    /** Whether there is anything to draw from. An empty block is a trainer with a fixed team. */
    val isEmpty: Boolean get() = sets.isEmpty() && pools.isEmpty()

    /** [size], held to what a party can be. */
    val clampedSize: Int get() = size.coerceIn(1, MAX_SIZE)

    /** [pools] as IDs, the unreadable ones left out - [validate] has named them. */
    fun poolIds(): List<ResourceLocation> = pools.mapNotNull { idOf(it) }

    /** [types] in the lower case Cobblemon names them with. */
    fun typeNames(): Set<String> = types.mapTo(LinkedHashSet()) { it.trim().lowercase(Locale.ROOT) }

    fun validate(id: ResourceLocation, definition: TrainerDefinition) {
        val log = CobblemonTrainers.LOGGER
        if (isEmpty) {
            log.warn("Trainer {}: teamPool has neither sets nor pools, so the trainer keeps a fixed team.", id)
            return
        }
        if (size !in 1..MAX_SIZE) {
            log.warn("Trainer {}: teamPool.size {} is out of range, {} is used.", id, size, clampedSize)
        }

        val slots = TrainerBattleInteraction.battleFormatOf(definition.battle.format).battleType.slotsPerActor
        if (clampedSize < slots) {
            log.warn(
                "Trainer {}: teamPool.size {} is smaller than the {} Pokémon battle.format '{}' sends out at once.",
                id, clampedSize, slots, definition.battle.format
            )
        }

        if (ShowdownTeamParser.countPokemon(definition.team) >= clampedSize) {
            log.warn(
                "Trainer {}: its team already holds teamPool.size ({}) Pokémon, so nothing is ever drawn from the pool.",
                id, clampedSize
            )
        }

        if (!definition.battle.healParty) {
            log.warn(
                "Trainer {}: battle.healParty false does nothing with a teamPool - a new team is drawn for every battle.",
                id
            )
        }

        for (declared in pools) {
            val poolId = idOf(declared)
            if (poolId == null) {
                log.warn("Trainer {}: teamPool.pools '{}' is not a valid id. Expected <namespace>:<path>.", id, declared)
            } else if (TrainerPools.get(poolId) == null) {
                log.warn(
                    "Trainer {}: teamPool.pools names {}, which no pack provides. Loaded pools: {}",
                    id, poolId, TrainerPools.ids().joinToString(", ").ifEmpty { "none" }
                )
            }
        }

        if (types.isNotEmpty() && pools.isEmpty()) {
            log.warn("Trainer {}: teamPool.types only filters pools, and this trainer names none.", id)
        }
        for (type in typeNames()) {
            if (ElementalTypes.get(type) == null) {
                log.warn(
                    "Trainer {}: teamPool.types lists unknown type '{}'. Expected one of: {}",
                    id, type, ElementalTypes.all().joinToString(", ") { it.name }
                )
            }
        }
    }

    companion object {
        const val MAX_SIZE = 6

        /** A bare name is one of the mod's own pools, as for `battle.intro`. */
        fun idOf(declared: String): ResourceLocation? {
            val trimmed = declared.trim().lowercase(Locale.ROOT)
            if (trimmed.isEmpty()) return null
            return ResourceLocation.tryParse(if (':' in trimmed) trimmed else "${CobblemonTrainers.MOD_ID}:$trimmed")
        }

        /**
         * Draws the Pokémon that join [fixedSpecies] for one battle, at most [size] in all.
         *
         * The species clause holds across the whole team: nothing drawn shares a species with
         * the fixed core or with another draw, which is what keeps a pool listing three
         * Garchomp sets from fielding three Garchomp. When the pool runs dry first, the team
         * is simply shorter - the caller says so.
         *
         * Pure on purpose, so the rule can be tested without Cobblemon's registries.
         */
        fun <T> draw(
            fixedSpecies: List<String>,
            candidates: List<T>,
            speciesOf: (T) -> String,
            size: Int,
            random: Random
        ): List<T> {
            val taken = fixedSpecies.toMutableSet()
            val wanted = size - fixedSpecies.size
            if (wanted <= 0) return emptyList()

            val drawn = mutableListOf<T>()
            for (candidate in candidates.shuffled(random)) {
                if (drawn.size == wanted) break
                if (taken.add(speciesOf(candidate))) drawn += candidate
            }
            return drawn
        }
    }
}
