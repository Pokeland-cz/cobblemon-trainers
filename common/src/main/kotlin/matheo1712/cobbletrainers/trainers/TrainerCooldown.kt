package matheo1712.cobbletrainers.trainers

import matheo1712.cobbletrainers.CobblemonTrainers
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import java.util.Locale

/**
 * The wait a player owes a trainer they have just beaten - `progress.cooldown`.
 *
 * Counted per player, in **real time**, from their last won battle: a trainer on a `24h`
 * cooldown is free again a day later whether the server ran in between or not, which is what a
 * player means by "once a day". Only a win starts it - a player who lost may try again at once.
 *
 * It closes both doors to the trainer: the dialogue box answers with it in place of the
 * greeting, and the Battle Phone refuses the call and says how long is left.
 */
object TrainerCooldown {

    private val PART = Regex("""(\d+)\s*([dhms]?)""")
    private val WHOLE = Regex("""^\s*(\d+\s*[dhms]?\s*)+$""")

    private const val SECOND = 1000L
    private const val MINUTE = 60 * SECOND
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR

    /**
     * A duration as a pack writes it, in milliseconds: `90s`, `30m`, `24h`, `1d 12h`, or a bare
     * number of seconds. Null for anything else - [TrainerProgressRules.validate] says so at load
     * - and 0 for blank.
     */
    fun parse(raw: String): Long? {
        val text = raw.trim().lowercase(Locale.ROOT)
        if (text.isEmpty()) return 0L
        if (!WHOLE.matches(text)) return null

        var total = 0L
        for (match in PART.findAll(text)) {
            val amount = match.groupValues[1].toLongOrNull() ?: return null
            val unit = when (match.groupValues[2]) {
                "d" -> DAY
                "h" -> HOUR
                "m" -> MINUTE
                else -> SECOND
            }
            total = Math.addExact(total, Math.multiplyExact(amount, unit))
        }
        return total
    }

    /**
     * Milliseconds [player] still has to wait before facing [trainerId] again, or 0 when they
     * may. Pure, so the arithmetic is tested without a server.
     */
    fun remaining(lastWin: Long?, cooldownMillis: Long, now: Long): Long {
        if (lastWin == null || cooldownMillis <= 0) return 0L
        // A clock set back after the win must not lock a player out for longer than the
        // cooldown itself: the wait is never more than what the pack asked for.
        return (lastWin + cooldownMillis - now).coerceIn(0L, cooldownMillis)
    }

    /** [remaining] for a player and a trainer, read from the world's progress. */
    fun remaining(player: ServerPlayer, trainerId: ResourceLocation, definition: TrainerDefinition): Long {
        val cooldown = definition.progress.cooldownMillis
        if (cooldown <= 0) return 0L
        val lastWin = TrainerProgress.of(player.server).lastWinTime(trainerId, player.uuid)
        return remaining(lastWin, cooldown, System.currentTimeMillis())
    }

    /** What a player is told when the trainer is still resting, or null when they are not. */
    fun refusal(player: ServerPlayer, trainerId: ResourceLocation, definition: TrainerDefinition): MutableComponent? {
        val left = remaining(player, trainerId, definition)
        if (left <= 0) return null
        return CobblemonTrainers.lang("chat.cooldown", Component.translatable(definition.name), format(left))
    }

    /**
     * A wait as a player reads it: its two largest units, rounded up so that "0 s" is never
     * shown for a wait that is not over - `2 d 3 h`, `5 h 12 min`, `45 s`.
     */
    fun format(millis: Long): Component {
        val seconds = (millis + SECOND - 1) / SECOND
        val parts = listOf(
            "day" to seconds / 86_400,
            "hour" to seconds / 3_600 % 24,
            "minute" to seconds / 60 % 60,
            "second" to seconds % 60
        )
        val first = parts.indexOfFirst { it.second > 0 }.takeIf { it >= 0 } ?: (parts.size - 1)
        val shown = parts.subList(first, minOf(first + 2, parts.size)).filter { it.second > 0 }
            .ifEmpty { listOf(parts.last()) }

        val text = Component.empty()
        shown.forEachIndexed { index, (unit, amount) ->
            if (index > 0) text.append(" ")
            text.append(CobblemonTrainers.lang("duration.$unit", amount))
        }
        return text
    }
}
