package matheo1712.cobbletrainers.battle

import com.cobblemon.mod.common.Cobblemon
import com.cobblemon.mod.common.api.npc.configuration.NPCInteractConfiguration
import com.cobblemon.mod.common.battles.BattleBuilder
import com.cobblemon.mod.common.battles.BattleFormat
import com.cobblemon.mod.common.battles.BattleRegistry
import com.cobblemon.mod.common.entity.npc.NPCBattleActor
import com.cobblemon.mod.common.entity.npc.NPCEntity
import com.cobblemon.mod.common.util.isInBattle
import com.cobblemon.mod.common.util.party
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.dialogue.TrainerDialogue
import matheo1712.cobbletrainers.trainers.TrainerCalls
import matheo1712.cobbletrainers.trainers.TrainerCooldown
import matheo1712.cobbletrainers.trainers.TrainerDefinition
import matheo1712.cobbletrainers.trainers.TrainerRegistry
import matheo1712.cobbletrainers.trainers.TrainerLock
import matheo1712.cobbletrainers.trainers.TrainerProgress
import matheo1712.cobbletrainers.trainers.TrainerSpawner
import net.minecraft.ChatFormatting
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import java.util.Locale

/**
 * NPC interaction that opens a trainer's dialogue on right-click, and the rules deciding
 * whether the battle behind it happens at all.
 *
 * Cobblemon already provides `q.npc.start_battle(...)` in MoLang, but that function swallows
 * errors: if the player has no Pokémon, is already battling, or the trainer has no team,
 * nothing happens and nothing is shown. Going through Kotlin lets us forward Cobblemon's own
 * error messages to the player, already localised by Cobblemon's language files.
 *
 * A single instance is shared by every trainer, so the battle format is read from the trainer
 * definition at interaction time rather than baked into the configuration.
 *
 * The right-click no longer opens the battle itself: it opens the box
 * [matheo1712.cobbletrainers.dialogue.TrainerDialogue] builds, and [startBattle] is what the
 * player choosing to fight comes back to. Both halves stay here, because both are about the
 * same question - the box only ever shows what [refusal] already decided.
 */
class TrainerBattleInteraction : NPCInteractConfiguration {

    override val type: String = TYPE

    override fun interact(npc: NPCEntity, player: ServerPlayer): Boolean {
        // A versus screen is up for this player: the interaction can only come from a client
        // that ignores its own screen, and anything opened now would land underneath it.
        if (TrainerBattleIntro.isPending(player)) return true

        val trainerId = TrainerRegistry.idFromAspects(npc.aspects)
        val definition = trainerId?.let { TrainerRegistry.get(it) }

        // An NPC wearing this interaction without a definition behind it has nothing to say,
        // and no rules of ours to answer to: a pack that removed it mid-session, or a class
        // borrowed by another mod. Cobblemon's own errors are all that is left to show.
        //
        // A player already in a battle gets the same treatment for the opposite reason: the
        // battle interface is on their screen, so a dialogue box over it would say nothing that
        // Cobblemon's refusal does not say better.
        if (trainerId == null || definition == null || player.isInBattle()) {
            startBattle(npc, player, definition)
            return true
        }

        TrainerDialogue.greet(npc, player, trainerId, definition)
        return true
    }

    // Nothing to sync: the interaction has no parameters.
    override fun encode(buffer: RegistryFriendlyByteBuf) = Unit
    override fun decode(buffer: RegistryFriendlyByteBuf) = Unit
    override fun writeToNBT(compoundTag: CompoundTag) = Unit
    override fun readFromNBT(compoundTag: CompoundTag) = Unit

    override fun isDifferentTo(other: NPCInteractConfiguration): Boolean = other !is TrainerBattleInteraction

    companion object {
        /** Value of the `type` field in the NPC class JSON. */
        const val TYPE = "cobblemon-trainers:battle"

        // Special formats LVL: 50
        private val LVL_50_SINGLES = BattleFormat.GEN_9_SINGLES.copy(adjustLevel = 50)
        private val LVL_50_DOUBLES = BattleFormat.GEN_9_DOUBLES.copy(adjustLevel = 50)
        private val LVL_50_TRIPLES = BattleFormat.GEN_9_TRIPLES.copy(adjustLevel = 50)

        /**
         * Accepted values of a trainer's `battle.format`. Cobblemon's own spellings are kept,
         * plus the plain solo/duo/trio wording.
         */
        private val FORMATS: Map<String, BattleFormat> = mapOf(
            "solo" to BattleFormat.GEN_9_SINGLES,
            "single" to BattleFormat.GEN_9_SINGLES,
            "singles" to BattleFormat.GEN_9_SINGLES,
            "single_battle" to BattleFormat.GEN_9_SINGLES,
            "duo" to BattleFormat.GEN_9_DOUBLES,
            "double" to BattleFormat.GEN_9_DOUBLES,
            "doubles" to BattleFormat.GEN_9_DOUBLES,
            "double_battle" to BattleFormat.GEN_9_DOUBLES,
            "trio" to BattleFormat.GEN_9_TRIPLES,
            "triple" to BattleFormat.GEN_9_TRIPLES,
            "triples" to BattleFormat.GEN_9_TRIPLES,
            "triple_battle" to BattleFormat.GEN_9_TRIPLES,

            // Level 50 formats
            "single_50" to LVL_50_SINGLES,
            "singles_50" to LVL_50_SINGLES,
            "double_50" to LVL_50_DOUBLES,
            "doubles_50" to LVL_50_DOUBLES,
            "triple_50" to LVL_50_TRIPLES,
            "triples_50" to LVL_50_TRIPLES

        )

        /**
         * Call this on mod initialization: the type must be known before datapacks are read,
         * otherwise deserializing the NPC class fails.
         */
        fun register() {
            NPCInteractConfiguration.register(
                type = TYPE,
                displayName = CobblemonTrainers.lang("npc.interaction.battle"),
                clazz = TrainerBattleInteraction::class.java
            )
        }

        /**
         * What this trainer would turn the player down with, line by line, or an empty list
         * when they will fight.
         *
         * Asked before anything starts rather than anywhere nearer the battle, so that a
         * refusal costs nothing: no healed party, no music, no battle to close again. The
         * dialogue box shows these lines in place of the greeting - see
         * [matheo1712.cobbletrainers.dialogue.TrainerDialogue.greet].
         */
        fun refusal(
            player: ServerPlayer,
            trainerId: ResourceLocation,
            definition: TrainerDefinition
        ): List<Component> {
            if (!definition.progress.allowsRematch &&
                TrainerProgress.of(player.server).hasDefeated(trainerId, player.uuid)
            ) {
                return listOf(
                    definition.messages.alreadyDefeatedLine()
                        ?: CobblemonTrainers.lang("chat.already_defeated", Component.translatable(definition.name))
                )
            }

            TrainerCooldown.refusal(player, trainerId, definition)?.let { return listOf(it) }

            val missing = TrainerLock.unmet(player, trainerId, definition)
            if (missing.isNotEmpty()) return TrainerLock.refusalLines(definition, missing)

            // A trainer who heals the challenger before the battle does not care what state
            // their party is in now: the heal in startBattle comes before anything is counted.
            if (!definition.vantrainers.heal().before) {
                partyRefusal(player, battleFormatOf(definition.battle.format))?.let { return listOf(it) }
            }

            return TrainerLevelCap.refusal(player, definition) +
                TrainerLabelRules.refusal(player, definition)
        }

        /**
         * What the player's party alone is turned down with, or null when it can open the
         * battle.
         *
         * Cobblemon 1.8 asks the same question inside `pvn`, which now refuses a side whose
         * Pokémon still standing number fewer than the format's slots - so this is no longer the
         * only thing between a wiped party and a locked battle. It is still worth asking here,
         * and earlier: asked before anything starts, a refusal costs nothing - no healed party,
         * no music, no battle to close again - and the dialogue box shows it in place of the
         * greeting rather than dropping a chat error on a player who has just said yes.
         *
         * Two rules, and the same count answers both. Counting rather than inspecting the
         * opening slots is deliberate: sorting is what Cobblemon changed in 1.8, counting is
         * what it decides on, and a count cannot drift when the order moves again.
         *
         * The wiped party is the first, and it has no exception - not even a level-adjusting
         * format, which heals the copies it battles with and would hand a wiped player a full
         * team for free. That divergence from Cobblemon is the point, and it has been written
         * and removed once already.
         *
         * Too few standing for a doubles or triples line-up is the second, and there our rule
         * and Cobblemon's agree exactly. The empty party, and any party shorter than the slots
         * it has to fill, is left to Cobblemon: it refuses those too and names the count.
         */
        private fun partyRefusal(player: ServerPlayer, format: BattleFormat): MutableComponent? {
            val party = player.party()
            if (!party.any()) {
                return CobblemonTrainers.lang("chat.no_pokemon")
            }

            val standing = party.count { !it.isFainted() }

            if (party.any() && standing == 0) {
                return CobblemonTrainers.lang("chat.no_healthy_pokemon")
            }

            val slots = format.battleType.slotsPerActor
            // A level-adjusting format heals what it battles with before Cobblemon counts it, so
            // nothing is fainted by the time either of us asks.
            if (slots < 2 || format.adjustLevel > 0) return null

            if (standing >= slots || party.count() < slots) return null

            return CobblemonTrainers.lang("chat.fainted_in_lead", slots)
        }

        /**
         * Starts the battle, once the player has said yes in the dialogue box.
         *
         * The refusals of [refusal] are not re-run here - the box was built from them a moment
         * ago - with the one exception of [partyRefusal], which also guards the two paths that
         * reach this without a box at all. Everything else that can still go wrong, an empty
         * party or a trainer with no team, is Cobblemon's own answer to give.
         *
         * A trainer who declares one shows their versus screen first, and the battle opens on
         * its way out - which is why [openBattle] is a step of its own. Nothing is asked again
         * on the other side of that wait: the player spends it in a screen, so nothing of
         * theirs can change, and what can - the trainer leaving, the player with it - is what
         * [TrainerBattleIntro] watches for.
         */
        fun startBattle(npc: NPCEntity, player: ServerPlayer, definition: TrainerDefinition?) {
            // The dialogue box outlives its trainer - Cobblemon closes it on nothing - so the
            // trainer a player says yes to may have been killed, replaced by their spawner block,
            // or left far behind since. `pvn` asks none of that, and would open a battle against an
            // entity that is no longer in the world.
            if (npc.isRemoved || !npc.isAlive || npc.level() !== player.level() ||
                player.distanceToSqr(npc) > Cobblemon.config.defaultFleeDistance.toDouble().let { it * it }
            ) {
                player.sendSystemMessage(
                    CobblemonTrainers.lang("chat.intro.trainer_gone").withStyle(ChatFormatting.GRAY)
                )
                return
            }

            // Already waiting on a versus screen: that battle is the one about to open. Asked
            // before the heal below, which would otherwise be handed out for a battle that
            // never starts.
            if (TrainerBattleIntro.isPending(player)) return

            // A player already in a battle is left to Cobblemon's own refusal, as before: the
            // trainer they would be told is busy may well be busy with them.
            if (!player.isInBattle()) {
                takenRefusal(npc, player, definition)?.let { refused ->
                    player.sendSystemMessage(refused.withStyle(ChatFormatting.GRAY))
                    return
                }
            }

            // `vantrainers.healPlayer: before`. Not for a party over the level cap or that the
            // label rules turn down: that battle is about to be refused, and a refusal must not leave a
            // free heal behind.
            if (definition != null && definition.vantrainers.heal().before && !player.isInBattle() &&
                TrainerLevelCap.overLimit(player, definition).isEmpty() &&
                TrainerLabelRules.disallowed(player, definition).isEmpty() &&
                trainerCanFight(npc, definition)
            ) {
                player.party().heal()
            }

            val format = battleFormatOf(definition?.battle?.format)

            partyRefusal(player, format)?.let { refused ->
                player.sendSystemMessage(refused.withStyle(ChatFormatting.GRAY))
                return
            }

            val trainerId = TrainerRegistry.idFromAspects(npc.aspects)
            if (definition != null && trainerId != null &&
                TrainerBattleIntro.begin(npc, player, trainerId, definition)
            ) {
                return
            }

            openBattle(npc, player, definition)
        }

        /**
         * Whether the trainer's own side can open a battle at all. Only a trainer who keeps their
         * damage (`battle.healParty: false`) can be short: the others are healed by Cobblemon on the
         * way in. Asked before `healPlayer: before`, so that a wiped trainer - whom `pvn` is about to
         * refuse - is not a free and repeatable heal.
         */
        private fun trainerCanFight(npc: NPCEntity, definition: TrainerDefinition): Boolean {
            // A drawn team arrives fresh, whatever the last one went through.
            if (definition.battle.healParty || definition.isRandom()) return true
            val slots = battleFormatOf(definition.battle.format).battleType.slotsPerActor
            return (npc.party?.count { !it.isFainted() } ?: 0) >= slots
        }

        /**
         * Whether this trainer is already taken by someone other than [player]: in a battle that
         * is still open, or held back by another player's versus screen.
         *
         * Neither this mod nor Cobblemon's `pvn` used to ask, so a second player could open a
         * battle against a trainer who was already fighting - a called trainer standing next to
         * its caller most of all. Both battles then fought with the trainer's one party
         * (`npc.party`, see TrainerSpawner: `getPartyForChallenge` hands every challenger that
         * same store), and the first battle broke under the second.
         *
         * `battleIds` alone is not the answer: Cobblemon leaves a closed battle's id there for a
         * few seconds after `end()`, and the registry drops it at once - so an id the registry no
         * longer holds is no battle.
         */
        fun isBusy(npc: NPCEntity, player: ServerPlayer): Boolean =
            npc.battleIds.any { BattleRegistry.getBattle(it) != null } ||
                TrainerBattleIntro.isHeldForAnother(npc, player)

        /**
         * Why this trainer will not take [player] on because of someone else, or null when
         * nobody else stands in the way:
         * - a trainer called with the Battle Phone battles only the player who called them;
         * - a trainer who is [isBusy] battles nobody new until that battle is over.
         *
         * Asked before [refusal] in the dialogue box, again in [startBattle], and once more when
         * a versus screen ends.
         */
        fun takenRefusal(npc: NPCEntity, player: ServerPlayer, definition: TrainerDefinition?): MutableComponent? {
            val name = definition?.let { Component.translatable(it.name) } ?: npc.name
            return when {
                TrainerCalls.isCalledByOther(npc, player) -> CobblemonTrainers.lang("chat.called_by_other", name)
                isBusy(npc, player) -> CobblemonTrainers.lang("chat.trainer_busy", name)
                else -> null
            }
        }

        /**
         * The battle itself, with nothing left to decide. Also what an intro ends on.
         *
         * @return false when Cobblemon refused it, its errors already sent to the player.
         */
        fun openBattle(npc: NPCEntity, player: ServerPlayer, definition: TrainerDefinition?): Boolean {
            val format = battleFormatOf(definition?.battle?.format)
            var opened = true

            // A trainer with a `teamPool` fights every battle with a new team. Drawn here, the
            // last step before `pvn`, because every way in - the dialogue box, a versus screen
            // on its way out - has asked `isBusy` by now: no other battle holds this party.
            if (definition != null && definition.isRandom()) {
                TrainerRegistry.idFromAspects(npc.aspects)?.let { trainerId ->
                    TrainerSpawner.rerollTeam(npc, definition, trainerId)
                }
            }

            BattleBuilder.pvn(
                player = player,
                npcEntity = npc,
                battleFormat = format,
                // Whoever the player has selected opens the battle: Cobblemon sorts the fainted
                // out of the way but has no idea which Pokémon the player meant. See TrainerLead.
                leadingPokemon = TrainerLead.leadFor(player, format),
                // A level-adjusting format must battle on copies. See `LVL_50_SINGLES` above.
                cloneParties = format.adjustLevel > 0
            ).ifErrored { errors ->
                errors.sendTo(player)
                opened = false
            }
            return opened
        }

        /**
         * Whether the battle [player] is in belongs to one of our trainers with a theme of their
         * own - which then owns the music, so nothing of ours should silence it.
         */
        fun hasTrainerMusic(player: ServerPlayer): Boolean {
            val battle = BattleRegistry.getBattleByParticipatingPlayer(player) ?: return false
            return battle.actors.filterIsInstance<NPCBattleActor>().any { actor ->
                !TrainerRegistry.findByAspects(actor.npc.aspects)?.battle?.music.isNullOrBlank()
            }
        }

        /**
         * Falls back to singles on a value that is not understood. Silent here: this is asked
         * several times per interaction, and [isKnownFormat] has already said so once, at load.
         */
        fun battleFormatOf(name: String?): BattleFormat {
            if (name.isNullOrBlank()) return BattleFormat.GEN_9_SINGLES
            return FORMATS[name.trim().lowercase(Locale.ROOT)] ?: BattleFormat.GEN_9_SINGLES
        }

        /** Whether [battleFormatOf] understands [name], for the load-time warning. */
        fun isKnownFormat(name: String?): Boolean =
            name.isNullOrBlank() || name.trim().lowercase(Locale.ROOT) in FORMATS

        /** What [battleFormatOf] understands, for that same warning. */
        fun formatNames(): Set<String> = FORMATS.keys
    }
}
