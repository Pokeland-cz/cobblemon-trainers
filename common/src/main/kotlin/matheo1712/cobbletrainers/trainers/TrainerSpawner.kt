package matheo1712.cobbletrainers.trainers

import com.cobblemon.mod.common.api.npc.NPCClasses
import com.cobblemon.mod.common.api.storage.party.NPCPartyStore
import com.cobblemon.mod.common.entity.npc.NPCEntity
import com.cobblemon.mod.common.entity.npc.NPCPlayerTexture
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.parser.ShowdownTeamParser
import matheo1712.cobbletrainers.platform.Platform
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.TickTask
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import kotlin.random.Random

/**
 * Creates and spawns [com.cobblemon.mod.common.entity.npc.NPCEntity] instances from a [TrainerDefinition].
 */
object TrainerSpawner {

    /**
     * The NPC classes shipped by the mod. Datapacks configure trainers, never NPC classes:
     * what used to be worth changing there now lives on [TrainerDefinition].
     *
     * Battle format and AI difficulty are applied per entity, so they need no variant. Party
     * healing is the exception: Cobblemon only reads `autoHealParty` from the class
     * (`NPCBattleActor` and `PokemonBattle` both go through `npc.npc.autoHealParty`), so the
     * mod ships one class per value of that boolean. Keep the two files identical apart from
     * trainer's `battle.healParty`.
     */
    val NPC_CLASS_HEALING: ResourceLocation = CobblemonTrainers.id("trainer")
    val NPC_CLASS_NO_HEALING: ResourceLocation = CobblemonTrainers.id("trainer_no_heal")

    private val LOGGER = CobblemonTrainers.LOGGER

    /** When, after the skin is applied, it is sent again - see [resendSkins]. */
    private val SKIN_RESEND_TICKS = intArrayOf(5, 20, 60)

    private class PendingResend(val npc: NPCEntity, val texture: NPCPlayerTexture, val appliedAt: Int) {
        var next = 0
    }

    private val pendingResends = mutableListOf<PendingResend>()

    /** Hooks [resendSkins] on the server tick. Called once from the mod initializer. */
    fun register() {
        Platform.current.onServerTick { server -> resendSkins(server) }
    }

    /**
     * Sends a trainer's skin again a quarter of a second, a second and three seconds after it
     * was applied.
     *
     * A skin that reached the clients within a tick or two of the spawn - a cached one, every
     * trainer but the first wearing it - was sometimes never seen by the client at all: the
     * trainer stayed on `model-default` with no texture, drawn on Cobblemon's 64x128 fallback
     * sheet, until walking away and back re-sent the whole entity. A first spawn, whose download
     * lands a second or two later, never was. `server.tell` cannot give that delay - a
     * `TickTask` runs as soon as the server has time, whatever tick it names - hence a countdown
     * of our own. Forced, because an unchanged value is never marked dirty.
     */
    private fun resendSkins(server: MinecraftServer) {
        if (pendingResends.isEmpty()) return
        val iterator = pendingResends.iterator()
        while (iterator.hasNext()) {
            val pending = iterator.next()
            val npc = pending.npc
            if (!npc.isAlive || npc.isRemoved) {
                iterator.remove()
                continue
            }
            if (server.tickCount - pending.appliedAt < SKIN_RESEND_TICKS[pending.next]) continue

            npc.entityData.set(NPCEntity.NPC_PLAYER_TEXTURE, pending.texture, true)
            // The aspects too: they were lost with the texture, and they choose the geometry.
            // Forced, since an equal set would not be marked dirty.
            npc.entityData.set(NPCEntity.ASPECTS, npc.aspects, true)
            if (++pending.next >= SKIN_RESEND_TICKS.size) iterator.remove()
        }
    }

    /**
     * Spawns a trainer in the world at the given position.
     *
     * @param yRot Which way the trainer faces, in degrees.
     * @param extraAspects Aspects applied on top of the trainer ID one. Used by the trainer
     *   spawner block to mark the trainers it owns; aspects are saved to NBT, so such a mark
     *   survives a restart.
     * @return the spawned [com.cobblemon.mod.common.entity.npc.NPCEntity], or null on failure.
     */
    fun spawn(
        server: MinecraftServer,
        level: ServerLevel,
        position: Vec3,
        definition: TrainerDefinition,
        trainerId: ResourceLocation,
        yRot: Float = 0f,
        extraAspects: Collection<String> = emptyList()
    ): NPCEntity? {
        // 1. Resolve the NPC class shipped by the mod. No fallback to an arbitrary class:
        //    failing loudly beats spawning an NPC that behaves unpredictably.
        val npcClassId = if (definition.battle.healParty) NPC_CLASS_HEALING else NPC_CLASS_NO_HEALING
        val npcClass = NPCClasses.getByIdentifier(npcClassId) ?: run {
            LOGGER.error(
                "NPC class {} is missing - is the mod's data pack loaded? Available classes: {}",
                npcClassId,
                NPCClasses.classes.joinToString(", ") { it.id.toString() }
            )
            return null
        }

        // 2. Create and position the entity
        val npc = NPCEntity(level)
        npc.npc = npcClass
        npc.moveTo(position.x, position.y, position.z, yRot, npc.xRot)
        // moveTo only sets the entity rotation; without these the trainer stands facing the
        // right way but with its body and head turned to whatever the defaults were.
        npc.yBodyRot = yRot
        npc.yHeadRot = yRot

        // 3. Display name. The npc.npc setter assigns a random one from the class, so this
        //    has to come after. Translatable so a resource pack may localise it.
        npc.customName = Component.translatable(definition.name)

        // 4. Tag the entity with its trainer ID. Applied aspects are serialized to NBT, which
        //    is how the definition is found again after a restart.
        npc.appliedAspects.add(CobblemonTrainers.TRAINER_ASPECT_PREFIX + trainerId)
        npc.appliedAspects.addAll(extraAspects)
        // A custom resolver owns its geometry, texture and pose. Do not impose player-rig
        // aspects on it, and never change the NPC class shared by all trainers.
        val modelId = definition.skin.modelId()
        if (modelId == null) npc.appliedAspects.add("model-default")
        else npc.appliedAspects.addAll(definition.skin.modelAspects())
        // The name beside the bytes. The image still arrives through NPC_PLAYER_TEXTURE, so
        // nothing has to be installed client-side; this only lets a client that *does* hold the
        // same file in a resource pack draw that one instead.
        definition.skin.textureId()?.let {
            npc.appliedAspects.add(CobblemonTrainers.SKIN_ASPECT_PREFIX + it)
            // Same for the rig: the declared one wins on the client, and is right from the first frame.
            definition.skin.rig()?.let { rig ->
                npc.appliedAspects.add(CobblemonTrainers.RIG_ASPECT_PREFIX + rig)
                npc.appliedAspects -= "model-default"
                npc.appliedAspects += "model-$rig"
            }
        }

        // 5. Battle AI difficulty, overridden per entity so every trainer can differ while
        //    sharing one NPC class. Cobblemon clamps it to 0..5 anyway.
        npc.skill = definition.battle.difficulty.coerceIn(0, 5)

        // 6. initialize() resets `party` to whatever the NPC class provides, so the trainer
        //    team has to be assigned afterwards.
        npc.initialize(definition.battle.level)
        // Cobblemon synchronizes this override and persists it as ForcedResourceIdentifier.
        if (modelId != null) npc.forcedResourceIdentifier = modelId

        applyTeam(npc, definition, trainerId)
        TrainerOutfit.dress(npc, definition.cosmetics)
        npc.updateAspects()

        // 7. The skin arrives asynchronously, after the entity is spawned.
        if (modelId == null) applySkin(server, npc, definition.skin)

        if (!level.addFreshEntity(npc)) {
            LOGGER.error("Failed to spawn trainer {}", trainerId)
            return null
        }

        LOGGER.info(
            "Spawned trainer {} at {}, {}, {}",
            trainerId,
            position.x.toInt(),
            position.y.toInt(),
            position.z.toInt()
        )
        return npc
    }

    /**
     * Builds the team and assigns it to the entity.
     *
     * The team is deliberately set on `npc.party` (the entity store) rather than
     * `npc.npc.party`: the NPC class is a singleton shared by every NPC of that class, so
     * changing its team would replace it for all of them.
     *
     * The store is filled here instead of through `SimplePartyProvider`: its `provide()`
     * starts by calling `PokemonProperties.copy()`, which round-trips through
     * `saveToJSON`/`loadFromJSON` - and that pair, unlike `saveToNBT`, does not carry
     * `nickname`, so a Showdown nickname was silently lost on the way to the party. What
     * `provide()` does beyond that copy is the level default and the store itself, both
     * reproduced below.
     *
     * A trainer with a `teamPool` gets a team drawn here too, so that it is never without one;
     * [rerollTeam] draws the next before every battle.
     */
    private fun applyTeam(npc: NPCEntity, definition: TrainerDefinition, trainerId: ResourceLocation) {
        if (definition.team.isEmpty() && !definition.isRandom()) return

        val prepared = rollTeam(definition, trainerId)
        if (prepared.isEmpty()) {
            LOGGER.warn("Trainer {} has no valid Pokémon in its team", trainerId)
            return
        }

        npc.party = buildParty(npc, definition, trainerId, prepared)
    }

    /**
     * Gives a trainer with a `teamPool` a newly drawn team. Asked right before a battle opens,
     * once nobody else can be holding the old one (see `TrainerBattleInteraction.openBattle`).
     * Nothing for a trainer whose team is fixed.
     */
    fun rerollTeam(npc: NPCEntity, definition: TrainerDefinition, trainerId: ResourceLocation) {
        if (!definition.isRandom()) return
        val prepared = rollTeam(definition, trainerId)
        // Better the old team than none: Cobblemon would refuse an empty side outright.
        if (prepared.isEmpty()) return
        npc.party = buildParty(npc, definition, trainerId, prepared)
    }

    private fun buildParty(
        npc: NPCEntity,
        definition: TrainerDefinition,
        trainerId: ResourceLocation,
        prepared: List<ShowdownTeamParser.PreparedPokemon>
    ): NPCPartyStore {
        val party = NPCPartyStore(npc)
        for (properties in prepared.map { it.toProperties() }) {
            // A `Level:` line on the Pokémon wins over the trainer-wide level.
            if (properties.level == null) {
                properties.level = definition.battle.level
            }
            // create() is where a property the parser accepted meets Cobblemon's registries -
            // an unknown species or held item throws here. One bad entry costs its Pokémon, not
            // the trainer, and not the tick that asked for the spawn.
            try {
                party.add(ShowdownTeamParser.createPokemon(properties))
            } catch (e: Exception) {
                LOGGER.warn("Skipping a Pokémon of trainer {}: {} ({})", trainerId, e.message, properties.asString(" "))
            }
        }
        return party
    }

    /**
     * The Pokémon one battle is fought with: the fixed `team`, then as many drawn from the pool
     * as `teamPool.size` leaves room for, under the species clause of [TrainerTeamPool.draw].
     */
    private fun rollTeam(definition: TrainerDefinition, trainerId: ResourceLocation): List<ShowdownTeamParser.PreparedPokemon> {
        val fixed = preparedTeam(definition)
        val pool = definition.teamPool?.takeUnless { it.isEmpty } ?: return fixed

        val candidates = preparedPool(pool)
        val drawn = TrainerTeamPool.draw(fixed.map { it.species }, candidates, { it.species }, pool.clampedSize, Random.Default)
        val team = fixed.take(pool.clampedSize) + drawn
        if (team.size < pool.clampedSize) {
            shortPools.getOrPut(trainerId) {
                LOGGER.warn(
                    "Trainer {}: its teamPool holds too few distinct species to field {} Pokémon, so it fields {}.",
                    trainerId, pool.clampedSize, team.size
                )
            }
        }
        return team
    }

    /** Trainers already warned about a pool too small for their team, once per reload. */
    private val shortPools = ReloadCache<ResourceLocation, Unit>()

    /**
     * A trainer's team, read and checked once per reload rather than once per spawn.
     *
     * Reading it is the dear part - every move, item and aspect against Cobblemon's registries,
     * an unqualified item against the whole item registry - and a spawner block, a call or the
     * battle phone asks for the same team again and again. Keyed on the `team` array itself
     * rather than the trainer ID, so two trainers sharing a team share the entry, and a warning
     * about a broken line is logged once per reload instead of once per spawn.
     *
     * What comes back is text: each caller builds fresh [com.cobblemon.mod.common.api.pokemon.PokemonProperties]
     * from it, since a spawn writes onto them. See [ShowdownTeamParser.PreparedPokemon].
     */
    fun preparedTeam(definition: TrainerDefinition): List<ShowdownTeamParser.PreparedPokemon> =
        teams.getOrPut(definition.team) { ShowdownTeamParser.prepare(definition.team) }

    private val teams = ReloadCache<List<String>, List<ShowdownTeamParser.PreparedPokemon>>()

    /**
     * Everything a `teamPool` may draw from, read once per reload like [preparedTeam]: its own
     * `sets`, then the sets of every pool file it names that carry one of its `types`.
     *
     * Each pool file is read through the parser once whatever the number of trainers drawing
     * from it - the shipped factory pools are hundreds of sets. The type filter needs the
     * Pokémon built, since a form decides the type (a Rotom-Wash is Water), so it is paid once
     * per pool and type list, not once per battle.
     */
    private fun preparedPool(pool: TrainerTeamPool): List<ShowdownTeamParser.PreparedPokemon> =
        drawPools.getOrPut(pool) {
            val types = pool.typeNames()
            val own = ShowdownTeamParser.prepare(pool.sets)
            val shared = pool.poolIds().flatMap { id ->
                val sets = poolFiles.getOrPut(id) {
                    TrainerPools.get(id)?.let { ShowdownTeamParser.prepare(it.sets) }.orEmpty()
                }
                if (types.isEmpty()) sets else sets.filter { hasType(it, types) }
            }
            own + shared
        }

    private val drawPools = ReloadCache<TrainerTeamPool, List<ShowdownTeamParser.PreparedPokemon>>()
    private val poolFiles = ReloadCache<ResourceLocation, List<ShowdownTeamParser.PreparedPokemon>>()

    /** Whether the Pokémon this set builds carries one of [types]. Unbuildable is a no. */
    private fun hasType(prepared: ShowdownTeamParser.PreparedPokemon, types: Set<String>): Boolean =
        try {
            val pokemon = ShowdownTeamParser.createPokemon(prepared.toProperties())
            pokemon.species.implemented && pokemon.types.any { it.name.lowercase() in types }
        } catch (e: Exception) {
            false
        }

    /**
     * Applies a skin to the NPC.
     *
     * Everything that can block - profile lookup, download, pack read - is [TrainerSkins]'
     * business; only the application to the entity comes back through the server thread. On
     * failure the NPC keeps the default skin of its class.
     */
    private fun applySkin(server: MinecraftServer, npc: NPCEntity, skin: TrainerSkin) {
        TrainerSkins.resolveAsync(server, skin) { texture ->
            if (texture == null) return@resolveAsync

            // `tell`, not `execute`. A cached skin answers on the server thread, inside spawn(),
            // where `execute` runs at once - so the texture was written before `addFreshEntity`
            // and reached the clients in the entity's pairing data. A trainer spawned that way
            // (every one after the first wearing a given skin) came out with a broken skin,
            // while the first, whose download lands a moment later, was fine. Queuing it puts
            // every spawn on the path that works: entity in the world first, texture after.
            server.tell(TickTask(server.tickCount, Runnable {
                if (!npc.isAlive || npc.isRemoved) return@Runnable
                // Mirrors NPCEntity.loadTexture() without its network I/O: the model-*
                // aspects decide which rig is used when rendering.
                npc.appliedAspects -= "model-default"
                npc.appliedAspects -= "model-slim"
                npc.appliedAspects += "model-${texture.model.name.lowercase()}"
                npc.entityData.set(NPCEntity.NPC_PLAYER_TEXTURE, texture)
                npc.updateAspects()
            }))
            // Again, a moment later - see [resendSkins].
            pendingResends += PendingResend(npc, texture, server.tickCount)
        }
    }
}
