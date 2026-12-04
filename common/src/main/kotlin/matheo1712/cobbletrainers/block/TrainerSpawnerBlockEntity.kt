package matheo1712.cobbletrainers.block

import com.cobblemon.mod.common.battles.BattleRegistry
import com.cobblemon.mod.common.entity.npc.NPCEntity
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.battle.TrainerBattleIntro
import matheo1712.cobbletrainers.dialogue.TrainerDialogue
import matheo1712.cobbletrainers.trainers.TrainerRegistry
import matheo1712.cobbletrainers.trainers.TrainerSpawner
import net.minecraft.core.BlockPos
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.*

/**
 * What a [TrainerSpawnerBlock] remembers, and the loop that keeps its trainer alive.
 *
 * The trainer is identified by its datapack ID rather than by the entity: the entity is only
 * ever a consequence, respawned whenever it is missing. [spawnedTrainer] holds the UUID of the
 * current one so it can be removed when the block loads and recreates it from today's datapack.
 *
 * The settings ride along into a structure for free - `StructureTemplate` saves and restores
 * block entity NBT - which is what makes a configured spawner reusable as part of a building.
 * What must *not* ride along is the running state, and that is why [spawnedTrainer] is only
 * trusted when the entity it names carries this very block's [spawnerAspect]: a spawner placed
 * from a structure inherits the UUID of the trainer of the block it was copied from, and would
 * otherwise adopt it - dragging someone else's trainer across the world instead of spawning
 * its own.
 */
class TrainerSpawnerBlockEntity(pos: BlockPos, state: BlockState) :
    BlockEntity(TrainerBlocks.TRAINER_SPAWNER_ENTITY, pos, state) {

    var trainerId: ResourceLocation? = null
        private set

    /** How far the trainer may drift from the block before it is brought back, in blocks. */
    var leashRadius: Int = DEFAULT_LEASH_RADIUS
        private set

    /** How long the block waits before putting a killed trainer back, in seconds. */
    var respawnDelaySeconds: Int = DEFAULT_RESPAWN_DELAY_SECONDS
        private set

    /**
     * Yaw the trainer is spawned with, read from the block's own facing rather than stored
     * here. That is what lets a structure turn it: `StructureTemplate` rotates block states
     * through [TrainerSpawnerBlock.rotate] and would have left a number in this NBT untouched.
     */
    private val facing: Float
        get() = blockState.getValue(TrainerSpawnerBlock.FACING).toYRot()

    private var spawnedTrainer: UUID? = null

    /**
     * [TrainerRegistry.fingerprint] of the definition [spawnedTrainer] was built from. Saved, so
     * that a chunk coming back can tell a trainer that is still current - kept as it is, damage
     * and all - from one a datapack change has made stale.
     */
    private var spawnedFingerprint: String? = null

    /** The [TrainerRegistry.generation] last compared against, so a `/reload` is noticed once. */
    private var seenGeneration = -1

    /** A saved block or a structure copy always rebuilds from today's datapack definition. */
    private var refreshAfterLoad = false
    private var structureCopyCleanupUntil = 0L

    /**
     * Game time at which the next spawn is due, or 0 when nothing is pending.
     *
     * The wait after a death is saved (see [savedRespawnAt]); without it a chunk that unloaded
     * and came back - or a restart - put a trainer with a day-long delay back three seconds
     * later.
     */
    private var respawnAt: Long = 0L

    /**
     * The respawn deadline read from NBT, applied on the first tick once the level is known. It
     * is only trusted for the position it was saved at, so a structure copy of a block whose
     * trainer had just died spawns its own at once instead of inheriting the wait, and it is
     * capped at today's delay, which also bounds a game time carried over from another world.
     */
    private var savedRespawnAt: Long? = null

    /**
     * Spreads spawners over the [CHECK_INTERVAL_TICKS] window instead of having every block in
     * every loaded chunk do its entity lookups on the same tick.
     */
    private val tickPhase: Long = Math.floorMod(worldPosition.hashCode(), CHECK_INTERVAL_TICKS.toInt()).toLong()

    private val spawnerAspect: String = CobblemonTrainers.SPAWNER_ASPECT_PREFIX + worldPosition.asLong()

    /**
     * Whether this block has seen its trainer alive since the level loaded. It tells a trainer
     * that died - wait the full delay - from one that is merely not there yet, which is what a
     * block looks like right after its chunk loads or straight out of a structure.
     */
    private var seenAlive = false

    /** Keeps a trainer that no datapack provides from filling the log, once per block. */
    private var warnedUnknownTrainer = false

    /** Applies what the configuration screen sent back. */
    fun configure(trainerId: ResourceLocation?, leashRadius: Int, respawnDelaySeconds: Int) {
        val trainerChanged = trainerId != this.trainerId

        this.trainerId = trainerId
        this.leashRadius = leashRadius.coerceIn(MIN_LEASH_RADIUS, MAX_LEASH_RADIUS)
        this.respawnDelaySeconds = respawnDelaySeconds.coerceIn(0, MAX_RESPAWN_DELAY_SECONDS)

        // A block that now points somewhere else should not keep the trainer it used to hold:
        // clearing it makes the next tick spawn the new one, with no delay.
        if (trainerChanged) {
            warnedUnknownTrainer = false
            despawnTrainer()
            respawnAt = 0L
            savedRespawnAt = null
        }
        setChanged()
    }

    /**
     * Removes the trainer this block is responsible for, if it is loaded.
     *
     * The sweep on top of the UUID lookup catches a trainer whose block entity lost track of
     * it - a world copied without its entities, a chunk that unloaded at the wrong moment.
     */
    fun despawnTrainer() {
        val level = this.level as? ServerLevel ?: return
        spawnedTrainer?.let { uuid ->
            (level.getEntity(uuid) as? NPCEntity)?.takeIf { spawnerAspect() in it.aspects }?.discard()
        }
        sweepOrphans(level)
        spawnedTrainer = null
        spawnedFingerprint = null
    }

    /** Recreate the NPC from the current definition, without touching the block settings. */
    fun respawnNow(): Boolean {
        val level = this.level as? ServerLevel ?: return false
        val id = trainerId ?: return false
        despawnTrainer()
        refreshAfterLoad = false
        respawnAt = 0L
        savedRespawnAt = null
        seenAlive = false
        // despawnTrainer has just swept; nothing can have appeared since.
        spawn(level, id, sweep = false)
        return spawnedTrainer != null
    }

    fun serverTick(level: ServerLevel) {
        // Once a second is plenty: nothing here reacts to a single tick, and the entity lookup
        // and distance check would otherwise run on every spawner in every loaded chunk.
        val time = level.gameTime + tickPhase
        if (time % CHECK_INTERVAL_TICKS != 0L) return

        val id = trainerId ?: return
        val tracked = spawnedTrainer?.let { level.getEntity(it) as? NPCEntity }

        if (refreshAfterLoad) {
            // The trainer had died before the chunk was saved: finish its wait rather than
            // replacing it after the short grace below.
            val saved = savedRespawnAt
            savedRespawnAt = null
            if (saved != null && tracked == null) {
                refreshAfterLoad = false
                seenAlive = true
                respawnAt = saved.coerceIn(level.gameTime, level.gameTime + respawnDelaySeconds * 20L)
                return
            }
            if (respawnAt == 0L) {
                respawnAt = level.gameTime + RELOAD_GRACE_TICKS
                structureCopyCleanupUntil = level.gameTime + STRUCTURE_COPY_CLEANUP_TICKS
            }
            if (level.gameTime < respawnAt) return

            // The trainer this block built is back, and its definition has not changed since:
            // kept rather than rebuilt. Rebuilding on every chunk load healed a trainer whose
            // team is meant to keep its damage, closed the box or versus screen of a player who
            // had just walked up, and gave the trainer a new UUID each time.
            if (tracked != null && tracked.isAlive && spawnerAspect() in tracked.aspects && isCurrent(id)) {
                refreshAfterLoad = false
                respawnAt = 0L
                seenAlive = true
                seenGeneration = TrainerRegistry.generation
                sweepOrphans(level, tracked.uuid)
                return
            }

            // A structure may carry an old entity as well as the block, and a stale trainer is
            // rebuilt from the current JSON - but never from under someone using it. Only our own
            // trainer counts: a structure copy names the source block's, whose battles are not
            // this block's to wait on.
            if (tracked != null && spawnerAspect() in tracked.aspects && isEngaged(tracked)) return
            refreshAfterLoad = false
            respawnNow()
            return
        }

        if (tracked != null && tracked.isAlive && spawnerAspect() in tracked.aspects) {
            // Found again - a pending respawn was a false alarm, most likely a chunk that had
            // not finished loading its entities.
            seenAlive = true
            respawnAt = 0L
            // The copy-cleanup window covers a structure; the slow sweep after it covers an old
            // trainer whose chunk came back late, which would otherwise stand beside its
            // replacement for good.
            if (level.gameTime <= structureCopyCleanupUntil || time % ORPHAN_SWEEP_TICKS == 0L) {
                sweepOrphans(level, tracked.uuid)
            }
            if (refreshIfStale(tracked, id)) return
            keepNear(tracked)
            return
        }

        // A trainer that is loaded but marked for another position belongs to the block this
        // one was copied from. Disown it and spawn our own, without waiting. The aspect has to
        // be what decides, not `isAlive`: our own trainer stays resolvable for the length of
        // its death animation, and disowning it there would skip the respawn delay.
        if (tracked != null && spawnerAspect() !in tracked.aspects) {
            spawnedTrainer = null
            respawnAt = 0L
            setChanged()
        }

        if (respawnAt == 0L && spawnedTrainer != null) {
            respawnAt = level.gameTime + if (seenAlive) respawnDelaySeconds * 20L else RELOAD_GRACE_TICKS
            // Saved with the chunk, so the wait survives it unloading.
            if (seenAlive) setChanged()
            return
        }
        if (level.gameTime < respawnAt) return

        spawn(level, id)
    }

    /**
     * Rebuilds a trainer whose definition a `/reload` changed, once nobody is using it. A
     * reload that did not touch this trainer, or removed it from every pack, changes nothing:
     * the second is more often a broken file than a decision, and taking every spawner's
     * trainer down for it would be the wrong way to fail.
     *
     * @return true when the trainer was rebuilt, and this tick has nothing left to do.
     */
    private fun refreshIfStale(tracked: NPCEntity, id: ResourceLocation): Boolean {
        val generation = TrainerRegistry.generation
        if (seenGeneration == generation) return false
        if (isCurrent(id)) {
            seenGeneration = generation
            return false
        }
        // Left for the next check rather than marked as seen: the battle, box or versus
        // screen will end, and the rebuild should follow it.
        if (isEngaged(tracked)) return false

        respawnNow()
        return true
    }

    /** Whether [spawnedFingerprint] is still the definition a pack provides - or none does. */
    private fun isCurrent(id: ResourceLocation): Boolean {
        val current = TrainerRegistry.fingerprint(id) ?: return true
        return current == spawnedFingerprint
    }

    /**
     * Whether removing this trainer right now would take something from a player: a battle
     * still open, a versus screen holding one back, or a dialogue box drawing its portrait.
     */
    private fun isEngaged(npc: NPCEntity): Boolean =
        npc.battleIds.any { BattleRegistry.getBattle(it) != null } ||
            TrainerBattleIntro.isHeld(npc) ||
            TrainerDialogue.anyoneTalking(npc)

    private fun spawn(level: ServerLevel, id: ResourceLocation, sweep: Boolean = true) {
        val definition = TrainerRegistry.get(id)
        if (definition == null) {
            if (!warnedUnknownTrainer) {
                CobblemonTrainers.LOGGER.warn(
                    "Trainer spawner at {} points at unknown trainer {} - is its datapack loaded?",
                    worldPosition,
                    id
                )
                warnedUnknownTrainer = true
            }
            respawnAt = level.gameTime + RETRY_INTERVAL_TICKS
            return
        }
        warnedUnknownTrainer = false

        if (sweep) sweepOrphans(level)

        val npc = TrainerSpawner.spawn(
            server = level.server,
            level = level,
            position = spawnPosition(),
            definition = definition,
            trainerId = id,
            yRot = facing,
            extraAspects = setOf(spawnerAspect())
        )
        if (npc == null) {
            respawnAt = level.gameTime + RETRY_INTERVAL_TICKS
            return
        }

        spawnedTrainer = npc.uuid
        spawnedFingerprint = TrainerRegistry.fingerprint(id)
        seenGeneration = TrainerRegistry.generation
        respawnAt = 0L
        seenAlive = true
        setChanged()
    }

    /**
     * Brings a trainer that has drifted too far back onto its block.
     *
     * A teleport rather than a fresh spawn: the trainer keeps its identity and its UUID, so
     * nothing else has to be rebuilt. Its health is restored on the way, since a respawned one
     * would have arrived at full - but only the entity's own health. The Pokémon team is left
     * exactly as it was: whether damage carries over is the trainer's `autoHealParty` to decide,
     * and healing here would quietly override it.
     *
     * A trainer in a battle is left alone: yanking it away mid-fight is worse than letting it
     * stand where it is until the battle ends.
     */
    private fun keepNear(npc: NPCEntity) {
        if (npc.battleIds.isNotEmpty()) return

        val home = spawnPosition()
        if (npc.position().distanceToSqr(home) <= leashRadius.toDouble() * leashRadius) return

        // Dropping the path matters as much as the teleport: the NPC would otherwise resume
        // walking to wherever it was heading, and be dragged back again a second later.
        npc.navigation.stop()
        npc.teleportTo(home.x, home.y, home.z)
        npc.yRot = facing
        npc.yHeadRot = facing
        npc.yBodyRot = facing

        npc.health = npc.maxHealth
    }

    /**
     * Discards superseded trainers around this block. Also runs while one is tracked, because
     * an entity chunk can arrive later than its replacement.
     *
     * The aspect is written at spawn time and saved to NBT, so this also catches a trainer the
     * block lost track of: one that wandered into a chunk which unloaded while the spawner kept
     * ticking, and came back after its replacement was already standing there.
     */
    private fun sweepOrphans(level: ServerLevel, keep: UUID? = null) {
        val aspect = spawnerAspect()
        val reach = leashRadius.toDouble() * 2 + 2
        val home = spawnPosition()
        val trainerAspect = CobblemonTrainers.TRAINER_ASPECT_PREFIX + trainerId
        level.getEntitiesOfClass(NPCEntity::class.java, AABB.ofSize(spawnPosition(), reach, reach, reach)) {
            it.uuid != keep && (
                aspect in it.aspects ||
                    // A structure saved with entities may place an old NPC beside a copy
                    // of the block. Its aspect still names the source block's position.
                    (level.gameTime <= structureCopyCleanupUntil && trainerAspect in it.aspects &&
                        it.aspects.any { marker -> marker.startsWith(CobblemonTrainers.SPAWNER_ASPECT_PREFIX) } &&
                        it.position().distanceToSqr(home) < STRUCTURE_COPY_DISTANCE_SQR)
                )
        }.forEach { it.discard() }
    }

    /** Bottom centre of the block: the trainer stands on whatever the block itself sits on. */
    private fun spawnPosition(): Vec3 =
        Vec3(worldPosition.x + 0.5, worldPosition.y.toDouble(), worldPosition.z + 0.5)

    private fun spawnerAspect(): String = spawnerAspect

    override fun loadAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.loadAdditional(tag, registries)

        trainerId = tag.getString(TRAINER_KEY).takeIf { it.isNotEmpty() }?.let { raw ->
            ResourceLocation.tryParse(raw) ?: run {
                CobblemonTrainers.LOGGER.warn("Invalid trainer ID {} on the spawner at {}", raw, worldPosition)
                null
            }
        }
        // A missing key means a block saved before the setting existed, not a zero.
        leashRadius = if (tag.contains(LEASH_KEY)) {
            tag.getInt(LEASH_KEY).coerceIn(MIN_LEASH_RADIUS, MAX_LEASH_RADIUS)
        } else {
            DEFAULT_LEASH_RADIUS
        }
        respawnDelaySeconds = if (tag.contains(DELAY_KEY)) {
            tag.getInt(DELAY_KEY).coerceIn(0, MAX_RESPAWN_DELAY_SECONDS)
        } else {
            DEFAULT_RESPAWN_DELAY_SECONDS
        }
        spawnedTrainer = if (tag.hasUUID(SPAWNED_KEY)) tag.getUUID(SPAWNED_KEY) else null
        // Missing on a block saved before fingerprints existed: its trainer is rebuilt once.
        spawnedFingerprint = tag.getString(FINGERPRINT_KEY).takeIf { it.isNotEmpty() }
        seenAlive = false
        respawnAt = 0L
        savedRespawnAt = tag.getLong(RESPAWN_AT_KEY)
            .takeIf { it > 0L && tag.getLong(RESPAWN_POS_KEY) == worldPosition.asLong() }
        refreshAfterLoad = trainerId != null
    }

    /**
     * Everything above the line is the configuration, and it is what a structure carries: save
     * a building with a configured spawner in it and every copy comes out configured the same.
     * Below it is the running state, saved so a restart does not duplicate the trainer - and
     * deliberately harmless to copy, since a UUID that names another block's trainer is thrown
     * away on the first tick.
     */
    override fun saveAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.saveAdditional(tag, registries)

        tag.putString(TRAINER_KEY, trainerId?.toString() ?: "")
        tag.putInt(LEASH_KEY, leashRadius)
        tag.putInt(DELAY_KEY, respawnDelaySeconds)

        spawnedTrainer?.let { tag.putUUID(SPAWNED_KEY, it) }
        spawnedFingerprint?.let { tag.putString(FINGERPRINT_KEY, it) }
        // Only a dead trainer's wait: the grace of a freshly loaded block is not worth keeping.
        val pending = if (respawnAt > 0L && seenAlive) respawnAt else savedRespawnAt
        if (pending != null && pending > 0L) {
            tag.putLong(RESPAWN_AT_KEY, pending)
            tag.putLong(RESPAWN_POS_KEY, worldPosition.asLong())
        }
    }

    companion object {
        const val DEFAULT_LEASH_RADIUS = 12
        const val MIN_LEASH_RADIUS = 1
        const val MAX_LEASH_RADIUS = 64

        const val DEFAULT_RESPAWN_DELAY_SECONDS = 30
        const val MAX_RESPAWN_DELAY_SECONDS = 86400

        private const val CHECK_INTERVAL_TICKS = 20L

        /** Backs off after a failed spawn, so a broken trainer is not retried every second. */
        private const val RETRY_INTERVAL_TICKS = 200L

        /**
         * How long a freshly loaded block waits for the old entity before replacing it. A
         * neighbouring chunk can finish loading after the block, including in a structure.
         */
        private const val RELOAD_GRACE_TICKS = 60L
        private const val STRUCTURE_COPY_DISTANCE_SQR = 0.5
        private const val STRUCTURE_COPY_CLEANUP_TICKS = 200L

        private const val TRAINER_KEY = "Trainer"
        private const val LEASH_KEY = "LeashRadius"
        private const val DELAY_KEY = "RespawnDelay"
        private const val SPAWNED_KEY = "SpawnedTrainer"
        private const val FINGERPRINT_KEY = "SpawnedDefinition"
        private const val RESPAWN_AT_KEY = "RespawnAt"
        private const val RESPAWN_POS_KEY = "RespawnPos"

        /** How often a settled block looks around for a stray copy of its trainer. */
        private const val ORPHAN_SWEEP_TICKS = 30 * 20L
    }
}
