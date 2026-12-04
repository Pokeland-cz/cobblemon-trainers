package matheo1712.cobbletrainers.trainers

import matheo1712.cobbletrainers.platform.Platform

import com.cobblemon.mod.common.battles.BattleRegistry
import com.cobblemon.mod.common.entity.npc.NPCEntity
import com.cobblemon.mod.common.util.isInBattle
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.battle.TrainerBattleIntro
import matheo1712.cobbletrainers.dialogue.TrainerDialogue
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Summoning a trainer from the battle phone, and everything that follows from it.
 *
 * The mod never spawns a trainer on its own: one stands where an operator placed it - a
 * command or a trainer spawner block - or it comes because a player asked for it here. Any
 * listed trainer may be asked for unless it sets `notCallable`; a [TrainerLocation] block only
 * narrows where the asking is accepted.
 *
 * What a call costs a player is being in the right place, nothing else. What it is worth is
 * bounded instead: **one called trainer per player at a time**, and no second copy of the same
 * trainer within [CROWD_RADIUS] of the first.
 *
 * Points worth not rediscovering:
 * - **Every check is redone here**, though the phone greys out the button it knows about. The
 *   request comes from a client, so its word that the trainer is callable, unlocked and listed
 *   is worth nothing.
 * - **The place is checked once, when the button is pressed.** A player who walks out of the
 *   desert while the trainer is arriving keeps them: the condition is on the call, not on the
 *   trainer standing there.
 * - **Nothing here is saved.** A call is a few minutes of a session, so the record lives in
 *   memory and a restart forgets it. What that leaves behind - a trainer standing in a chunk
 *   whose call nobody remembers - is swept up by [discardOrphans].
 * - **A call ends when its caller leaves**, which is what keeps a called trainer out of the
 *   world save: `PlayerList.removeAll` runs before the world is written, so quitting a solo
 *   world takes the trainer along instead of leaving it standing there forever. See [sendHome].
 * - **A trainer in a battle is never taken away** while the caller is still playing. Removing
 *   an actor mid-battle is what [matheo1712.cobbletrainers.battle.TrainerBattleEventHandler]
 *   has to clean up after, and there is no reason to cause it on purpose - but a battle whose
 *   player has gone is not a battle anyone is playing.
 */
object TrainerCalls {

    /**
     * A trainer standing in the world because a player asked for them.
     *
     * The entity is held directly rather than by UUID: a lookup by UUID cannot tell a trainer
     * that died from one whose chunk unloaded, and those two want opposite answers.
     */
    private class Call(
        val playerId: UUID,
        val trainerId: ResourceLocation,
        val entity: NPCEntity
    ) {
        /** Game time the trainer leaves at, set once their battle is over. Null while they wait. */
        var dismissAt: Long? = null
    }

    /** One call per player, which is what makes "call someone else" mean "send this one home". */
    private val calls = mutableMapOf<UUID, Call>()

    /** Game time a trainer starts answering that player again, after being killed by someone. */
    private val sulking = mutableMapOf<Pair<UUID, ResourceLocation>, Long>()

    /**
     * Called trainers read back from the save, waiting for the next tick to be looked at.
     *
     * The load event fires from inside the entity's own tracking setup - `addFreshEntity` and
     * a chunk coming back both go through it - so nothing is removed there. Waiting a tick
     * costs nothing visible and answers both halves at once: the entity is by then a normal
     * entity of the world, and a trainer being called has had its call written down.
     */
    private val pendingOrphans = mutableListOf<NPCEntity>()

    /**
     * Server tick of each player's last call request, accepted or not.
     *
     * Every request costs a scan of the area, a spot search and - once accepted - a whole team
     * built and a trainer sent home. Calling the same trainer twice is refused as `busy`, but
     * alternating two of them was not refused by anything, so a client could despawn and
     * rebuild trainers at packet rate. One request per [CALL_COOLDOWN_TICKS] is far above what
     * a hand on a button does.
     */
    private val lastRequest = mutableMapOf<UUID, Int>()

    private val LOGGER = CobblemonTrainers.LOGGER

    fun register() {
        Platform.current.onServerTick { server -> tick(server) }
        Platform.current.onLivingDeath { entity, _ -> onDeath(entity) }
        Platform.current.onEntityLoad { entity, _ -> queueOrphan(entity) }
        Platform.current.onDisconnect { player ->
            sendHome(player.uuid)
            lastRequest.remove(player.uuid)
        }
        Platform.current.onServerStopped {
            calls.clear()
            sulking.clear()
            pendingOrphans.clear()
            lastRequest.clear()
        }
    }

    /**
     * Answers a player pressing the call button, and tells them how it went either way.
     *
     * Every refusal is a message, never silence: a button that does nothing is indistinguishable
     * from a broken one.
     */
    fun call(player: ServerPlayer, trainerId: ResourceLocation) {
        // Before anything that touches the world: the point is to bound what a client can make
        // the server do, refused requests included. See lastRequest.
        val now = player.server.tickCount
        val last = lastRequest[player.uuid]
        if (last != null && now - last in 0 until CALL_COOLDOWN_TICKS) {
            deny(player, CobblemonTrainers.lang("chat.call.cooldown"))
            return
        }
        lastRequest[player.uuid] = now

        // None of these can press the button through the Battle Phone - a dead player or a
        // spectator has no use of the item, and a versus screen covers it - so the request comes
        // from a screen left open across the change, or from a client that ignores its own.
        // A trainer summoned now would be one its caller cannot face.
        if (!player.isAlive || player.isSpectator || player.isInBattle() || TrainerBattleIntro.isPending(player)) {
            deny(player, CobblemonTrainers.lang("chat.call.not_now"))
            return
        }

        // Callability is the trainer's `notCallable` switch, checked below once the trainer is
        // known to this player.
        // The requirements are evaluated once and read twice: a hidden locked trainer is one
        // this player has never been shown, and an open-but-locked one is refused below.
        val definition = TrainerRegistry.get(trainerId)?.takeIf { it.progress.listed }
        val missing = definition?.let { TrainerLock.unmet(player, trainerId, it) }.orEmpty()
        if (definition == null || (missing.isNotEmpty() && definition.requirements()?.hidden == true)) {
            deny(player, CobblemonTrainers.lang("chat.call.unknown"))
            return
        }

        val name = Component.translatable(definition.name)

        if (!definition.callable()) {
            deny(player, CobblemonTrainers.lang("chat.call.not_callable", name))
            return
        }

        if (missing.isNotEmpty()) {
            player.sendSystemMessage(TrainerLock.refusal(definition, missing))
            return
        }

        if (!definition.progress.allowsRematch &&
            TrainerProgress.of(player.server).hasDefeated(trainerId, player.uuid)
        ) {
            // The pack's own line is the trainer speaking, so it is named like `busy` and
            // `arrival`; the mod's default already names them inside the sentence.
            val line = definition.messages.alreadyDefeatedLine()
            if (line != null) {
                player.sendSystemMessage(CobblemonTrainers.lang("chat.trainer_message", name, line))
            } else {
                deny(player, CobblemonTrainers.lang("chat.already_defeated", name))
            }
            return
        }

        TrainerCooldown.refusal(player, trainerId, definition)?.let { refused ->
            deny(player, refused)
            return
        }

        // Refused rather than silently orphaning the previous one: dismiss() rightly refuses to
        // remove a trainer mid-battle, so overwriting the record here would leave an entity
        // nothing tracks any more - and it would never be sent home.
        calls[player.uuid]?.takeIf { inBattle(it.entity) }?.let {
            deny(player, CobblemonTrainers.lang("chat.call.in_battle"))
            return
        }

        val level = player.serverLevel()
        remainingSulk(player.uuid, trainerId, level)?.let { seconds ->
            deny(player, CobblemonTrainers.lang("chat.call.sulking", name, seconds))
            return
        }

        val wrongPlace = TrainerPlace.unmet(level, player.blockPosition(), definition.location)
        if (wrongPlace.isNotEmpty()) {
            player.sendSystemMessage(wrongPlaceMessage(name, wrongPlace))
            return
        }

        if (alreadyNearby(level, player, trainerId)) {
            val line = definition.location?.busy?.takeIf { it.isNotBlank() }
                ?.let { Component.translatable(it) }
                ?: CobblemonTrainers.lang("chat.call.busy")
            player.sendSystemMessage(CobblemonTrainers.lang("chat.trainer_message", name, line))
            return
        }

        val spot = findSpot(level, player)
        if (spot == null) {
            deny(player, CobblemonTrainers.lang("chat.call.no_room", name))
            return
        }

        // Only now: a refused call must leave the trainer already standing there alone.
        dismiss(player.uuid)

        val npc = spawnFor(player, level, spot, definition, trainerId)
        if (npc == null) {
            deny(player, CobblemonTrainers.lang("chat.call.failed", name))
            return
        }

        calls[player.uuid] = Call(player.uuid, trainerId, npc)
        // A short glow, seen through walls and foliage: whatever spot the search had to settle
        // for, the caller can tell at a glance where their trainer stands.
        npc.addEffect(MobEffectInstance(MobEffects.GLOWING, ARRIVAL_GLOW_TICKS, 0, false, false))

        val arrival = definition.location?.arrival?.takeIf { it.isNotBlank() }
            ?.let { Component.translatable(it, spot.x.toInt(), spot.y.toInt(), spot.z.toInt()) }
            ?: CobblemonTrainers.lang(
                "chat.call.arrival", spot.x.toInt(), spot.y.toInt(), spot.z.toInt()
            )
        player.sendSystemMessage(CobblemonTrainers.lang("chat.trainer_message", name, arrival))

        LOGGER.debug(
            "{} called trainer {} to {}, {}, {}",
            player.gameProfile.name, trainerId, spot.x.toInt(), spot.y.toInt(), spot.z.toInt()
        )
    }

    /**
     * Called when a battle ends, so a trainer who came when called leaves once they are done.
     *
     * A delay rather than a vanishing: the losing and winning lines are sent by the battle
     * handler at that exact moment, and a trainer who disappears while speaking reads as a bug.
     */
    fun dismissAfterBattle(npc: NPCEntity) {
        val call = calls.values.firstOrNull { it.entity === npc } ?: return
        call.dismissAt = npc.level().gameTime + DISMISS_DELAY_TICKS
    }

    /**
     * Whether this trainer is in a battle that is still open. Asked of the registry rather than
     * of `battleIds`: Cobblemon leaves a closed battle's id there for a few seconds, which used to
     * turn down a player calling someone else right after winning, as if they were still fighting.
     */
    private fun inBattle(npc: NPCEntity): Boolean =
        npc.battleIds.any { BattleRegistry.getBattle(it) != null }

    /** Sends a player's called trainer home, if they have one and it is not mid-battle. */
    private fun dismiss(playerId: UUID) {
        val call = calls[playerId] ?: return
        if (inBattle(call.entity)) return

        calls.remove(playerId)
        if (!call.entity.isRemoved) call.entity.discard()
    }

    /**
     * Ends the call of a player who is no longer there, battle or no battle.
     *
     * The rule sparing a trainer mid-battle is about not pulling an actor out from under a
     * player who is playing; a battle whose player has left is not that. The removal is what
     * [matheo1712.cobbletrainers.battle.TrainerBattleEventHandler] turns into a clean stop, on
     * the unload event it already watches.
     *
     * Doing it the moment the player disconnects, rather than leaving it to [tick], is what
     * keeps a called trainer out of the world save: `MinecraftServer.stopServer` removes its
     * players before it writes the worlds, so a solo player quitting - mid-battle included -
     * takes their trainer with them instead of leaving one standing there for good.
     */
    private fun sendHome(playerId: UUID) {
        val call = calls.remove(playerId) ?: return
        if (!call.entity.isRemoved) call.entity.discard()
    }

    /**
     * Spawns the trainer, marked with the caller so the entity itself says who it belongs to.
     *
     * The aspect is saved to NBT like every other one, which is what lets [discardOrphans]
     * recognise a called trainer whose call was forgotten by a restart.
     */
    private fun spawnFor(
        player: ServerPlayer,
        level: ServerLevel,
        spot: Vec3,
        definition: TrainerDefinition,
        trainerId: ResourceLocation
    ): NPCEntity? {
        // Facing the caller, so the first thing a player sees is a trainer looking at them.
        val yRot = facing(spot, player.position())
        val marker = CobblemonTrainers.CALL_ASPECT_PREFIX + player.uuid

        return TrainerSpawner.spawn(
            server = player.server,
            level = level,
            position = spot,
            definition = definition,
            trainerId = trainerId,
            yRot = yRot,
            extraAspects = listOf(marker)
        )
    }

    /** Degrees the trainer turns to look from [from] towards [to]. */
    private fun facing(from: Vec3, to: Vec3): Float =
        (Math.toDegrees(Math.atan2(to.z - from.z, to.x - from.x)) - 90.0).toFloat()

    /**
     * Whether that trainer is already standing somewhere around, called or placed by a block.
     *
     * Only loaded entities are seen, so a copy sitting in an unloaded chunk far away does not
     * block a call - which is the point: the rule is about two of the same person being visible
     * at once, not about counting them world-wide.
     */
    private fun alreadyNearby(level: ServerLevel, player: ServerPlayer, trainerId: ResourceLocation): Boolean {
        val box = AABB.ofSize(player.position(), CROWD_RADIUS * 2, CROWD_RADIUS * 2, CROWD_RADIUS * 2)
        return level.getEntitiesOfClass(NPCEntity::class.java, box) { npc ->
            TrainerRegistry.idFromAspects(npc.aspects) == trainerId
        }.isNotEmpty()
    }

    /**
     * Somewhere the trainer can stand where the caller will see them, without looking for them.
     *
     * Four passes, in the order the result is preferred. The first three only accept a spot the
     * caller has a clear line of sight to - a trainer behind a wall, a tree or a hill is a
     * trainer the player has to go and find, which is what calling them is meant to spare.
     *
     * 1. Scattered attempts **in front of the caller**, in the cone they are looking through and
     *    a short walk away, so two calls in the same clearing do not put them on the same rock.
     * 2. The rest of the half in front, ring by ring and from the middle of the view outwards,
     *    nearest ring first.
     * 3. All around the caller - a player facing a cliff turns round and sees them.
     * 4. The old search, sight or no sight: closer rings, then further ones up to
     *    MAX_SEARCH_DISTANCE. Refusing the call is worse than a trainer the glow has to point
     *    out.
     */
    private fun findSpot(level: ServerLevel, player: ServerPlayer): Vec3? {
        val origin = player.blockPosition()
        val random = level.random
        // Minecraft's yaw 0 looks along +Z; spotAt measures its angle from +X.
        val view = Math.toRadians(player.yRot.toDouble() + 90.0)
        val seen = { spot: Vec3 -> inSight(level, player, spot) }

        repeat(SCATTER_ATTEMPTS) {
            val radius = NEAR_DISTANCE + random.nextInt(FAR_DISTANCE - NEAR_DISTANCE + 1)
            val angle = view + (random.nextDouble() * 2 - 1) * VIEW_HALF_ANGLE
            spotAt(level, origin, radius.toDouble(), angle)?.takeIf(seen)?.let { return it }
        }

        for (radius in NEAR_DISTANCE..FAR_DISTANCE step RING_STEP) {
            arcSpot(level, origin, radius, view, FRONT_HALF_ANGLE, seen)?.let { return it }
        }

        for (radius in CLOSEST_DISTANCE..SIGHT_SEARCH_DISTANCE step RING_STEP) {
            arcSpot(level, origin, radius, view, Math.PI, seen)?.let { return it }
        }

        for (radius in CLOSEST_DISTANCE..MAX_SEARCH_DISTANCE step RING_STEP) {
            ringSpot(level, origin, radius)?.let { return it }
        }
        return null
    }

    /**
     * Walks the angles of one ring within [halfAngle] of [view], the middle first and then
     * alternately left and right, so the spot found is the one nearest to where the caller looks.
     */
    private fun arcSpot(
        level: ServerLevel,
        origin: BlockPos,
        radius: Int,
        view: Double,
        halfAngle: Double,
        accept: (Vec3) -> Boolean
    ): Vec3? {
        // Rounded, not truncated: a quarter turn over a twelfth of a half turn is 6 only on paper.
        val steps = (halfAngle / ARC_STEP).roundToInt()
        for (step in 0..steps * 2) {
            // 0, +1, -1, +2, -2 ...
            val offset = if (step % 2 == 1) (step + 1) / 2 else -(step / 2)
            spotAt(level, origin, radius.toDouble(), view + offset * ARC_STEP)?.takeIf(accept)?.let { return it }
        }
        return null
    }

    /** Walks one ring of candidate angles, starting somewhere random so a ring is not a rut. */
    private fun ringSpot(level: ServerLevel, origin: BlockPos, radius: Int): Vec3? {
        val offset = level.random.nextInt(RING_ANGLES)
        for (step in 0 until RING_ANGLES) {
            val angle = 2 * Math.PI * ((offset + step) % RING_ANGLES) / RING_ANGLES
            spotAt(level, origin, radius.toDouble(), angle)?.let { return it }
        }
        return null
    }

    /**
     * Whether nothing solid stands between the caller's eyes and the trainer's head. Fluids do
     * not block: a trainer across a pond is in plain view.
     */
    private fun inSight(level: ServerLevel, player: ServerPlayer, spot: Vec3): Boolean {
        val head = Vec3(spot.x, spot.y + TRAINER_EYE_HEIGHT, spot.z)
        val hit = level.clip(ClipContext(player.eyePosition, head, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS
    }

    private fun spotAt(level: ServerLevel, origin: BlockPos, radius: Double, angle: Double): Vec3? {
        val x = origin.x + (cos(angle) * radius).roundToInt()
        val z = origin.z + (sin(angle) * radius).roundToInt()
        val standing = standingSpot(level, x, z, origin.y) ?: return null
        return Vec3(x + 0.5, standing.y.toDouble(), z + 0.5)
    }

    /**
     * The nearest spot in that column a trainer could stand on, measured from the caller's own
     * altitude outwards.
     *
     * Not the surface height: a player in a cave would get a trainer waiting on the roof above
     * them, several dozen blocks and a wall away. Searching around the caller's own Y answers
     * the cave and the open field with one rule.
     */
    private fun standingSpot(level: ServerLevel, x: Int, z: Int, aroundY: Int): BlockPos? {
        // Never generate or load a chunk to answer a button press. Asked in chunk coordinates:
        // both hasChunkAt overloads are deprecated, hasChunk is the one that is not.
        if (!level.hasChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))) return null

        for (offset in 0..VERTICAL_SEARCH) {
            val candidates = if (offset == 0) listOf(aroundY) else listOf(aroundY + offset, aroundY - offset)
            candidates.forEach { y ->
                if (y > level.minBuildHeight && y < level.maxBuildHeight - 1) {
                    val pos = BlockPos(x, y, z)
                    if (canStand(level, pos)) return pos
                }
            }
        }
        return null
    }

    /**
     * Solid dry ground underfoot, and room for a body above it.
     *
     * **Never in a fluid**, and that takes three tests rather than one. The feet and the head
     * are the obvious two. The third is the ground itself: a waterlogged slab, a stair under the
     * surface, a block of ice sitting in a lake are all sturdy enough to stand on and all put
     * the trainer in the water. Testing only the two blocks above would have left the trainer
     * standing on the sea, which is what this rules out.
     */
    private fun canStand(level: ServerLevel, pos: BlockPos): Boolean {
        val ground = pos.below()
        val groundState = level.getBlockState(ground)
        if (!groundState.isFaceSturdy(level, ground, Direction.UP)) return false
        if (!groundState.fluidState.isEmpty) return false
        if (!level.getFluidState(pos).isEmpty || !level.getFluidState(pos.above()).isEmpty) return false

        // A collision test rather than an air test: grass, flowers and snow are not obstacles,
        // and demanding air would push the trainer out of every meadow.
        val body = AABB(
            pos.x + 0.5 - BODY_HALF_WIDTH, pos.y.toDouble(), pos.z + 0.5 - BODY_HALF_WIDTH,
            pos.x + 0.5 + BODY_HALF_WIDTH, pos.y + BODY_HEIGHT, pos.z + 0.5 + BODY_HALF_WIDTH
        )
        return level.noCollision(body)
    }

    /**
     * Sends home the trainers whose call is over: the caller left, went too far, or the battle
     * they came for has finished.
     */
    private fun tick(server: MinecraftServer) {
        discardOrphans()
        if (calls.isEmpty() && sulking.isEmpty()) return

        val time = server.overworld().gameTime
        if (time % CHECK_INTERVAL_TICKS != 0L) return

        // A grudge is otherwise only forgotten when that same player calls that same trainer
        // again, so a long-running server would keep every one it ever held.
        sulking.values.removeIf { until -> until <= time }

        calls.entries.removeIf { (playerId, call) ->
            val entity = call.entity
            // Removed covers a chunk unload as well as a discard. Either way the record is
            // stale; a leftover entity is caught by discardOrphans when its chunk comes back.
            if (entity.isRemoved) return@removeIf true

            // Asked before the battle: a battle only outranks the rest while someone is still
            // playing it. Disconnecting has already gone through sendHome by now, so this is
            // the net under it rather than the rule itself.
            val player = server.playerList.getPlayer(playerId)
            if (player == null) {
                entity.discard()
                return@removeIf true
            }

            // A battle its caller is playing is never interrupted, whatever else they do - and
            // that includes a rematch started inside the dismissal delay of the last battle, or
            // the versus screen holding one back. Asked before the dismissal for that reason, and
            // on the registry rather than on `battleIds`, which keeps a closed battle's id for a
            // few seconds. The pending dismissal belonged to the battle before: it is dropped, and
            // the end of this one sets a new one.
            val fighting = entity.battleIds.any { BattleRegistry.getBattle(it) != null } ||
                TrainerBattleIntro.isPending(player)
            if (fighting) {
                call.dismissAt = null
                return@removeIf false
            }

            // The dialogue box draws its portrait from the entity, so a trainer removed while
            // their caller is still reading leaves an empty frame in front of them. The check
            // only ever postpones: closing the box, or leaving, drops it on the next pass.
            val dismissAt = call.dismissAt
            if (dismissAt != null && time >= dismissAt && !TrainerDialogue.isTalking(player, entity)) {
                entity.discard()
                return@removeIf true
            }

            // A battle that has just closed still lists its id for a moment: not the time to
            // measure the leash on a trainer whose dismissal is about to be set.
            if (entity.battleIds.isNotEmpty()) return@removeIf false

            val gone = player.level() !== entity.level() ||
                player.distanceToSqr(entity) > LEASH_DISTANCE * LEASH_DISTANCE
            if (gone) entity.discard()
            gone
        }
    }

    /**
     * A called trainer killed by anything at all costs their caller the call, and holds it
     * against them for [SULK_TICKS].
     *
     * That delay is the only thing standing between the mod and a trainer farmed with a sword
     * rather than fought - and it is short enough that losing one to a creeper is an annoyance,
     * not a punishment.
     */
    private fun onDeath(entity: Entity) {
        if (entity !is NPCEntity) return
        val trainerId = TrainerRegistry.idFromAspects(entity.aspects) ?: return
        val callerId = callerOf(entity) ?: return

        // Only the call this very entity answered: a stale copy of the trainer dying - one
        // discardOrphans has not reached yet - must not cost the live one its record.
        if (calls[callerId]?.entity === entity) calls.remove(callerId)
        sulking[callerId to trainerId] = entity.level().gameTime + SULK_TICKS
    }

    /** Notes a called trainer that has just joined the world, for [discardOrphans] to judge. */
    private fun queueOrphan(entity: Entity) {
        if (entity !is NPCEntity) return
        if (callerOf(entity) == null) return
        pendingOrphans += entity
    }

    /**
     * Removes the called trainers nobody is waiting for any more.
     *
     * A call lives in memory, an entity lives on disk: quit a world while a trainer stands in a
     * loaded chunk and the two disagree. The entity carries the caller in its aspects, so the
     * rule is simply that a marked trainer with no matching call is a leftover - which is also
     * what clears the ones left behind by a version that let them reach the save file.
     *
     * Judged a tick after the entity joined rather than from inside the load event: taking an
     * entity back out of the world while it is half-way through being tracked is delicate, and
     * a trainer spawned for a fresh call has by then had its call written down - which is what
     * used to need a flag saying "one is being spawned right now".
     */
    private fun discardOrphans() {
        if (pendingOrphans.isEmpty()) return

        pendingOrphans.forEach { entity ->
            if (entity.isRemoved) return@forEach
            val callerId = callerOf(entity) ?: return@forEach
            if (calls[callerId]?.entity === entity) return@forEach

            LOGGER.debug("Removing a called trainer no call remembers: {}", entity.uuid)
            entity.discard()
        }
        pendingOrphans.clear()
    }

    /**
     * Whether this trainer came at someone else's call. A called trainer battles only the player
     * who called them - see [matheo1712.cobbletrainers.battle.TrainerBattleInteraction.takenRefusal].
     * A trainer nobody called (placed by a command or a spawner block) answers no.
     */
    fun isCalledByOther(npc: NPCEntity, player: ServerPlayer): Boolean =
        callerOf(npc)?.let { it != player.uuid } ?: false

    /** The player a trainer was called by, read from the aspect applied at spawn time. */
    private fun callerOf(npc: NPCEntity): UUID? =
        npc.aspects.firstOrNull { it.startsWith(CobblemonTrainers.CALL_ASPECT_PREFIX) }
            ?.removePrefix(CobblemonTrainers.CALL_ASPECT_PREFIX)
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    /** Seconds left before that trainer answers this player again, or null when they already do. */
    private fun remainingSulk(playerId: UUID, trainerId: ResourceLocation, level: ServerLevel): Int? {
        val until = sulking[playerId to trainerId] ?: return null
        val left = until - level.gameTime
        if (left <= 0) {
            sulking.remove(playerId to trainerId)
            return null
        }
        return ((left + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND).toInt()
    }

    /**
     * The trainer is elsewhere, and here is where. Built like a locked trainer's refusal, and
     * for the same reason: the lines are the conditions themselves, so the message never says
     * anything other than what was tested.
     */
    private fun wrongPlaceMessage(name: Component, missing: List<Component>): Component {
        val message: MutableComponent = CobblemonTrainers.lang("chat.call.wrong_place", name)
            .withStyle(ChatFormatting.GRAY)
        missing.forEach { line ->
            message.append(Component.literal("\n"))
            message.append(CobblemonTrainers.lang("requirement.line", line).withStyle(ChatFormatting.DARK_GRAY))
        }
        return message
    }

    private fun deny(player: ServerPlayer, message: MutableComponent) {
        player.sendSystemMessage(message.withStyle(ChatFormatting.GRAY))
    }

    private const val TICKS_PER_SECOND = 20L

    /**
     * How far in front of the caller a trainer arrives: a few steps away rather than under their
     * nose, and close enough to be seen at once.
     */
    private const val NEAR_DISTANCE = 6
    private const val FAR_DISTANCE = 12

    /** Half the cone the first pass looks in, and the half-plane the second one walks. */
    private const val VIEW_HALF_ANGLE = Math.PI / 4
    private const val FRONT_HALF_ANGLE = Math.PI / 2
    private const val ARC_STEP = Math.PI / 12

    /** How far the in-sight search reaches before it gives sight up. */
    private const val SIGHT_SEARCH_DISTANCE = 20

    /** Where the line of sight aims on the trainer: about their eyes. */
    private const val TRAINER_EYE_HEIGHT = 1.6

    /** Ten seconds of glowing once they arrive. */
    private const val ARRIVAL_GLOW_TICKS = (10 * TICKS_PER_SECOND).toInt()

    /**
     * How close the search ever comes. Not zero: a trainer materialising inside the player is
     * worse than one standing three blocks away.
     */
    private const val CLOSEST_DISTANCE = 3

    /** How far the last pass widens, sight or no sight. */
    private const val MAX_SEARCH_DISTANCE = 64
    private const val RING_STEP = 2
    private const val RING_ANGLES = 12
    private const val SCATTER_ATTEMPTS = 24

    /** How far above and below the caller a column is searched, which is what answers a cave. */
    private const val VERTICAL_SEARCH = 8

    private const val BODY_HALF_WIDTH = 0.4
    private const val BODY_HEIGHT = 1.9

    /** No second copy of one trainer within this many blocks of a call. */
    private const val CROWD_RADIUS = 100.0

    /** Past this, the caller has left and the trainer stops waiting. */
    private const val LEASH_DISTANCE = 128.0

    /** Long enough to speak their closing line before leaving. */
    private const val DISMISS_DELAY_TICKS = 5 * TICKS_PER_SECOND

    /** Five minutes, after being killed rather than fought. */
    private const val SULK_TICKS = 5 * 60 * TICKS_PER_SECOND

    private const val CHECK_INTERVAL_TICKS = 20L

    /** Minimum gap between two call requests of one player. See lastRequest. */
    private const val CALL_COOLDOWN_TICKS = 2 * TICKS_PER_SECOND.toInt()
}
