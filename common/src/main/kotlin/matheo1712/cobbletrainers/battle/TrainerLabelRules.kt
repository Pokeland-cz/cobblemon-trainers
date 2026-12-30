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
import net.minecraft.network.chat.ComponentUtils
import net.minecraft.server.level.ServerPlayer
import java.util.Locale

/**
 * The label rules of `vantrainers.allowedLabels` and `vantrainers.bannedLabels`: a trainer who
 * only battles parties whose Pokémon all carry at least one allowed Cobblemon label and none of
 * the banned ones (`gen1`, `legendary`, ... - see `CobblemonPokemonLabels`). Pokeland fork only -
 * see [matheo1712.cobbletrainers.trainers.TrainerPlayerRules].
 *
 * `allowedLabels: ["gen1"]` with `bannedLabels: ["legendary", "mythical"]` is Kanto without its
 * legends: the ban is asked after the whitelist, and wins.
 *
 * The labels are read from the Pokémon's form, which falls back to its species when the form
 * declares none - the same set `Pokemon.hasLabels` reads. A regional form with its own labels is
 * therefore judged on those: an Alolan Raichu is not `gen1`.
 *
 * Asked in the same two places as [TrainerLevelCap], for the same reasons.
 */
object TrainerLabelRules {

    /**
     * A party Pokémon the rules turn down, with the banned labels it carries - empty when it is
     * turned down for carrying none of the allowed ones.
     */
    data class Violation(val pokemon: Pokemon, val banned: List<String>)

    /** The player's party Pokémon the rules turn down; empty when the trainer has no label rule. */
    fun violations(player: ServerPlayer, definition: TrainerDefinition): List<Violation> {
        val allowed = definition.vantrainers.labelWhitelist()
        val banned = definition.vantrainers.labelBlacklist()
        if (allowed == null && banned == null) return emptyList()

        return player.party().mapNotNull { pokemon ->
            val labels = pokemon.form.labels.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
            val hit = banned?.filter { it in labels }.orEmpty()
            when {
                hit.isNotEmpty() -> Violation(pokemon, hit)
                allowed != null && allowed.none { it in labels } -> Violation(pokemon, emptyList())
                else -> null
            }
        }
    }

    /** The player's party Pokémon the rules turn down. */
    fun disallowed(player: ServerPlayer, definition: TrainerDefinition): List<Pokemon> =
        violations(player, definition).map { it.pokemon }

    /**
     * The lines the trainer turns the player down with - the rules, then one line per Pokémon
     * they turn down - or an empty list when the whole party is allowed.
     */
    fun refusal(player: ServerPlayer, definition: TrainerDefinition): List<Component> {
        val outside = violations(player, definition)
        if (outside.isEmpty()) return emptyList()

        val rules = definition.vantrainers
        val allowed = describe(rules.labelWhitelist().orEmpty())
        val banned = describe(rules.labelBlacklist().orEmpty())
        val name = Component.translatable(definition.name)

        val header: List<Component> = rules.labelRefusalMessage()
            ?.let { listOf(Component.translatable(it, allowed, banned)) }
            ?: listOfNotNull(
                rules.labelWhitelist()?.let { CobblemonTrainers.lang("chat.allowed_labels", name, allowed) },
                rules.labelBlacklist()?.let { CobblemonTrainers.lang("chat.banned_labels", name, banned) }
            )

        return header + outside.map {
            if (it.banned.isEmpty()) {
                CobblemonTrainers.lang("chat.allowed_labels.pokemon", it.pokemon.getDisplayName())
            } else {
                CobblemonTrainers.lang(
                    "chat.banned_labels.pokemon", it.pokemon.getDisplayName(), describe(it.banned)
                )
            }
        }
    }

    /**
     * The labels as a player reads them, joined. The language file may name one under
     * `cobblemon-trainers.label.<label>`; a label it does not know, or a client without the
     * key, shows the label itself.
     */
    internal fun describe(labels: Collection<String>): Component =
        ComponentUtils.formatList(labels, Component.literal(", ")) {
            Component.translatableWithFallback("${CobblemonTrainers.MOD_ID}.label.$it", it)
        }

    /** Cancels a trainer battle that would open with a Pokémon the label rules turn down. */
    fun onBattleStartPre(event: BattleStartedEvent.Pre) {
        if (event.isCanceled) return
        val npc = event.battle.actors.filterIsInstance<NPCBattleActor>().firstOrNull()?.npc ?: return
        val definition = TrainerRegistry.findByAspects(npc.aspects) ?: return

        val violation = event.battle.actors
            .filterIsInstance<PlayerBattleActor>()
            .mapNotNull { it.entity }
            .firstNotNullOfOrNull { violations(it, definition).firstOrNull() }
            ?: return

        event.reason = if (violation.banned.isNotEmpty()) {
            CobblemonTrainers.lang("chat.banned_labels.battle", describe(violation.banned))
        } else {
            CobblemonTrainers.lang(
                "chat.allowed_labels.battle", describe(definition.vantrainers.labelWhitelist().orEmpty())
            )
        }
        event.cancel()
    }
}
