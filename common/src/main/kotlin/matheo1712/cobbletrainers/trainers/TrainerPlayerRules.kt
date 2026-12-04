package matheo1712.cobbletrainers.trainers

import matheo1712.cobbletrainers.CobblemonTrainers
import net.minecraft.resources.ResourceLocation
import java.util.Locale

/**
 * What a trainer asks of the challenger's own party, and what it does for it: the trainer
 * definition's `vantrainers` block. Pokeland fork only.
 *
 * The block keeps the name of the VanTrainers add-on it replaces, so that trainers written for
 * that add-on load unchanged:
 *
 * ```json
 * "vantrainers": { "maxLevel": 60, "message": "...", "healPlayer": "after" }
 * "vantrainers": { "allowedLabels": ["gen1"], "bannedLabels": ["legendary"], "labelMessage": "..." }
 * ```
 *
 * - [maxLevel] turns down a player with any party Pokémon above that level - see
 *   [matheo1712.cobbletrainers.battle.TrainerLevelCap].
 * - [message] replaces the default refusal header. It is a translation key or plain text, like
 *   every other trainer line, and receives the level cap as `%s`.
 * - [allowedLabels] turns down a player with any party Pokémon that carries none of these
 *   Cobblemon labels - see [matheo1712.cobbletrainers.battle.TrainerLabelRules]. Not part
 *   of the original add-on, like the next two.
 * - [bannedLabels] turns down a player with any party Pokémon that carries one of these labels,
 *   whatever [allowedLabels] says.
 * - [labelMessage] replaces the default header of the label refusal, and receives the allowed
 *   labels then the banned ones (`%1$s`, `%2$s`; a lone `%s` is the allowed ones).
 * - [healPlayer] heals the challenger's party `before` the battle, `after` it, `both` or `none`.
 *
 * Gson fills the raw values; [validate] warns about the ones that cannot be used, and the
 * accessors below answer with what is left.
 */
data class TrainerPlayerRules(
    val maxLevel: Int? = null,
    val message: String? = null,
    val healPlayer: String? = null,
    val allowedLabels: List<String?>? = null,
    val bannedLabels: List<String?>? = null,
    val labelMessage: String? = null
) {

    /** The level cap, or null for none - a cap below 1 would turn down every party. */
    fun levelCap(): Int? = maxLevel?.takeIf { it >= 1 }

    /** The custom refusal header, or null for the default one. */
    fun refusalMessage(): String? = message?.takeIf { it.isNotBlank() }

    /**
     * The allowed labels, lowercased like Cobblemon's own, or null for no whitelist. An empty
     * list is no whitelist rather than one that turns down every party.
     */
    fun labelWhitelist(): Set<String>? = labelSet(allowedLabels)

    /** The banned labels, lowercased like Cobblemon's own, or null for no ban. */
    fun labelBlacklist(): Set<String>? = labelSet(bannedLabels)

    private fun labelSet(raw: List<String?>?): Set<String>? = raw
        ?.mapNotNull { it?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty) }
        ?.toCollection(LinkedHashSet())
        ?.takeIf { it.isNotEmpty() }

    /** The custom header of the label refusal, or null for the default one. */
    fun labelRefusalMessage(): String? = labelMessage?.takeIf { it.isNotBlank() }

    fun heal(): HealPlayer = HealPlayer.of(healPlayer) ?: HealPlayer.NONE

    fun validate(id: ResourceLocation) {
        if (maxLevel != null && maxLevel < 1) {
            CobblemonTrainers.LOGGER.warn(
                "Ignoring vantrainers.maxLevel of trainer {}: it must be a whole number of at least 1",
                id
            )
        }
        if (allowedLabels != null && labelWhitelist() == null) {
            CobblemonTrainers.LOGGER.warn(
                "Ignoring vantrainers.allowedLabels of trainer {}: it names no label",
                id
            )
        }
        if (bannedLabels != null && labelBlacklist() == null) {
            CobblemonTrainers.LOGGER.warn(
                "Ignoring vantrainers.bannedLabels of trainer {}: it names no label",
                id
            )
        }
        if (healPlayer != null && HealPlayer.of(healPlayer) == null) {
            CobblemonTrainers.LOGGER.warn(
                "Ignoring vantrainers.healPlayer of trainer {}: expected one of {}",
                id,
                HealPlayer.entries.joinToString(", ") { it.name.lowercase(Locale.ROOT) }
            )
        }
    }

    /** When the challenger's party is healed. */
    enum class HealPlayer(val before: Boolean, val after: Boolean) {
        NONE(false, false),
        BEFORE(true, false),
        AFTER(false, true),
        BOTH(true, true);

        companion object {
            fun of(name: String?): HealPlayer? {
                val wanted = name?.trim()?.uppercase(Locale.ROOT) ?: return null
                return entries.firstOrNull { it.name == wanted }
            }
        }
    }
}
