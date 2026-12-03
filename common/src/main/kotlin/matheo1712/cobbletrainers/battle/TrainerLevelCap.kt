package matheo1712.cobbletrainers.battle

import com.cobblemon.mod.common.api.events.battles.BattleStartedEvent
import com.cobblemon.mod.common.battles.actor.PlayerBattleActor
import com.cobblemon.mod.common.entity.npc.NPCBattleActor
import com.cobblemon.mod.common.pokemon.Pokemon
import com.cobblemon.mod.common.util.party
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.trainers.TrainerDefinition
import matheo1712.cobbletrainers.trainers.TrainerRegistry
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer

/**
 * The level cap of `vantrainers.maxLevel`: a trainer who only battles parties whose Pokémon are
 * all at or below that level. Pokeland fork only - see
 * [matheo1712.cobbletrainers.trainers.TrainerPlayerRules].
 *
 * Asked twice, like the rest of the refusals:
 * - in [TrainerBattleInteraction.refusal], where the dialogue box shows the trainer's answer and
 *   lists the Pokémon over the cap;
 * - on `BATTLE_STARTED_PRE`, which cancels a battle that reached Cobblemon by any other way, or
 *   whose party changed after the box was built.
 */
object TrainerLevelCap {

    /** The player's party Pokémon above this trainer's cap; empty when there is no cap. */
    fun overLimit(player: ServerPlayer, definition: TrainerDefinition): List<Pokemon> {
        val cap = definition.vantrainers.levelCap() ?: return emptyList()
        return player.party().filter { it.level > cap }
    }

    /**
     * The lines the trainer turns the player down with - a header, then one line per Pokémon
     * over the cap - or an empty list when the party is within it.
     */
    fun refusal(player: ServerPlayer, definition: TrainerDefinition): List<Component> {
        val cap = definition.vantrainers.levelCap() ?: return emptyList()
        val over = overLimit(player, definition)
        if (over.isEmpty()) return emptyList()

        val header: Component = definition.vantrainers.refusalMessage()
            ?.let { Component.translatable(it, cap) }
            ?: CobblemonTrainers.lang("chat.level_cap", Component.translatable(definition.name), cap)

        return listOf(header) + over.map {
            CobblemonTrainers.lang("chat.level_cap.pokemon", it.getDisplayName(), it.level)
        }
    }

    /** Cancels a trainer battle that would open with a party over the cap. */
    fun onBattleStartPre(event: BattleStartedEvent.Pre) {
        val npc = event.battle.actors.filterIsInstance<NPCBattleActor>().firstOrNull()?.npc ?: return
        val definition = TrainerRegistry.findByAspects(npc.aspects) ?: return
        val cap = definition.vantrainers.levelCap() ?: return

        val blocked = event.battle.actors
            .filterIsInstance<PlayerBattleActor>()
            .mapNotNull { it.entity }
            .any { overLimit(it, definition).isNotEmpty() }

        if (blocked) {
            event.reason = CobblemonTrainers.lang("chat.level_cap.battle", cap)
            event.cancel()
        }
    }
}
