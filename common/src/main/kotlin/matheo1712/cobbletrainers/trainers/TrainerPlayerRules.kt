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
 * ```
 *
 * - [maxLevel] turns down a player with any party Pokémon above that level - see
 *   [matheo1712.cobbletrainers.battle.TrainerLevelCap].
 * - [message] replaces the default refusal header. It is a translation key or plain text, like
 *   every other trainer line, and receives the level cap as `%s`.
 * - [healPlayer] heals the challenger's party `before` the battle, `after` it, `both` or `none`.
 *
 * Gson fills the raw values; [validate] warns about the ones that cannot be used, and the
 * accessors below answer with what is left.
 */
data class TrainerPlayerRules(
    val maxLevel: Int? = null,
    val message: String? = null,
    val healPlayer: String? = null
) {

    /** The level cap, or null for none - a cap below 1 would turn down every party. */
    fun levelCap(): Int? = maxLevel?.takeIf { it >= 1 }

    /** The custom refusal header, or null for the default one. */
    fun refusalMessage(): String? = message?.takeIf { it.isNotBlank() }

    fun heal(): HealPlayer = HealPlayer.of(healPlayer) ?: HealPlayer.NONE

    fun validate(id: ResourceLocation) {
        if (maxLevel != null && maxLevel < 1) {
            CobblemonTrainers.LOGGER.warn(
                "Ignoring vantrainers.maxLevel of trainer {}: it must be a whole number of at least 1",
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
