package matheo1712.cobbletrainers.trainers

import matheo1712.cobbletrainers.CobblemonTrainers
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

/**
 * Remembers which players have already defeated which trainers, so a trainer can refuse a
 * rematch ([TrainerProgressRules.rematch]) and hand out its rewards only once
 * ([TrainerReward.firstWinOnly]).
 *
 * Trainers are keyed by their **datapack ID**, not by the UUID of the spawned entity: beating
 * `mon_pack:champion` beats that trainer, wherever and however many times it stands in the
 * world. Killing one and spawning it again therefore changes nothing.
 *
 * This is world state rather than datapack state, so it lives in a [net.minecraft.world.level.saveddata.SavedData] file
 * (`data/cobblemon_trainers_progress.dat` of the overworld) instead of the datapack-fed
 * [TrainerRegistry]: `/reload` must not wipe what players have already achieved.
 */
class TrainerProgress : SavedData() {

    /** Trainer ID -> UUIDs of the players who have beaten it. */
    private val defeatedBy = mutableMapOf<ResourceLocation, MutableSet<UUID>>()

    /**
     * Trainer ID -> player -> when that player last beat it, in epoch milliseconds. Kept apart
     * from [defeatedBy] and written for every won battle, whatever the trainer's cooldown says
     * today: a pack that adds `progress.cooldown` later applies it to the wins already on file.
     */
    private val lastWin = mutableMapOf<ResourceLocation, MutableMap<UUID, Long>>()

    /** Notes when [player] last beat [trainer], which is what [TrainerCooldown] counts from. */
    fun recordWinTime(trainer: ResourceLocation, player: UUID, at: Long) {
        lastWin.getOrPut(trainer) { mutableMapOf() }[player] = at
        setDirty()
    }

    /** When [player] last beat [trainer] in a battle, or null for never. */
    fun lastWinTime(trainer: ResourceLocation, player: UUID): Long? = lastWin[trainer]?.get(player)

    fun hasDefeated(trainer: ResourceLocation, player: UUID): Boolean =
        defeatedBy[trainer]?.contains(player) == true

    /**
     * Every trainer that player has beaten, including the ones no datapack declares any more.
     * This is what a counting requirement or advancement criterion is scored on.
     */
    fun defeatedTrainersOf(player: UUID): Set<ResourceLocation> =
        defeatedBy.entries.asSequence().filter { player in it.value }.map { it.key }.toSet()

    /**
     * Records a victory.
     * @return true when this was the player's first win over that trainer.
     */
    fun recordVictory(trainer: ResourceLocation, player: UUID): Boolean {
        val firstWin = defeatedBy.getOrPut(trainer) { mutableSetOf() }.add(player)
        if (firstWin) setDirty()
        return firstWin
    }

    /**
     * Takes a victory back, for `/defeattrainer … reset`. A trainer nobody has beaten any more
     * drops out of the map rather than keeping an empty set around.
     *
     * @return true when there was something to forget.
     */
    fun forgetVictory(trainer: ResourceLocation, player: UUID): Boolean {
        // The cooldown goes with the victory: a reset is a player who has not beaten them yet.
        lastWin[trainer]?.let { times ->
            if (times.remove(player) != null) setDirty()
            if (times.isEmpty()) lastWin.remove(trainer)
        }
        val players = defeatedBy[trainer] ?: return false
        if (!players.remove(player)) return false
        if (players.isEmpty()) defeatedBy.remove(trainer)
        setDirty()
        return true
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val entries = CompoundTag()
        defeatedBy.forEach { (trainer, players) ->
            if (players.isEmpty()) return@forEach
            val list = ListTag()
            players.forEach { list.add(StringTag.valueOf(it.toString())) }
            entries.put(trainer.toString(), list)
        }
        tag.put(DEFEATED_KEY, entries)

        val times = CompoundTag()
        lastWin.forEach { (trainer, players) ->
            if (players.isEmpty()) return@forEach
            val perPlayer = CompoundTag()
            players.forEach { (player, at) -> perPlayer.putLong(player.toString(), at) }
            times.put(trainer.toString(), perPlayer)
        }
        tag.put(LAST_WIN_KEY, times)
        return tag
    }

    companion object {
        /** Name of the file under the overworld's `data/` directory. */
        private const val FILE_NAME = "cobblemon_trainers_progress"

        private const val DEFEATED_KEY = "defeated"
        private const val LAST_WIN_KEY = "last_win"

        /**
         * The data fixer type is only consulted when the saved version is older than the
         * current one, so any non-null value is a no-op here - but null is not allowed, the
         * loader dereferences it as soon as the file exists.
         */
        private val FACTORY = SavedData.Factory(
            { TrainerProgress() },
            { tag, _ -> load(tag) },
            DataFixTypes.LEVEL
        )

        fun of(server: MinecraftServer): TrainerProgress =
            server.overworld().dataStorage.computeIfAbsent(FACTORY, FILE_NAME)

        internal fun load(tag: CompoundTag): TrainerProgress {
            val progress = TrainerProgress()
            val entries = tag.getCompound(DEFEATED_KEY)

            for (key in entries.allKeys) {
                // A trainer that no longer exists in any datapack keeps its entry: the pack may
                // simply be disabled for now, and dropping it would silently reset every player.
                val trainer = ResourceLocation.tryParse(key)
                if (trainer == null) {
                    CobblemonTrainers.LOGGER.warn("Ignoring invalid trainer ID in progress data: {}", key)
                    continue
                }

                val players = entries.getList(key, Tag.TAG_STRING.toInt())
                    .mapNotNull { parseUuid(it.asString) }
                if (players.isNotEmpty()) progress.defeatedBy[trainer] = players.toMutableSet()
            }

            val times = tag.getCompound(LAST_WIN_KEY)
            for (key in times.allKeys) {
                val trainer = ResourceLocation.tryParse(key) ?: continue
                val perPlayer = times.getCompound(key)
                val read = perPlayer.allKeys.mapNotNull { raw ->
                    parseUuid(raw)?.let { it to perPlayer.getLong(raw) }
                }.toMap(mutableMapOf())
                if (read.isNotEmpty()) progress.lastWin[trainer] = read
            }

            return progress
        }

        /** A UUID that no longer parses means a corrupted file: skip it rather than fail the load. */
        private fun parseUuid(raw: String): UUID? =
            try {
                UUID.fromString(raw)
            } catch (e: IllegalArgumentException) {
                CobblemonTrainers.LOGGER.warn("Ignoring invalid UUID in trainer progress: {}", raw)
                null
            }
    }
}
