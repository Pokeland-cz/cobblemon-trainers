package matheo1712.cobbletrainers.command

import com.cobblemon.mod.common.battles.BattleRegistry
import com.cobblemon.mod.common.entity.npc.NPCEntity
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.trainers.TrainerRegistry
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.commands.arguments.ResourceLocationArgument
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.entity.EntityTypeTest

/**
 * `/cobblemontrainers despawn`, which takes trainers back out of the world.
 *
 * Usage:
 * - `/cobblemontrainers despawn <trainer_id> [radius]` - that trainer's loaded copies
 * - `/cobblemontrainers despawn all [radius]` - every loaded trainer of the mod
 *
 * The radius is measured from the caller; without it, the whole level the caller is in.
 *
 * It exists for the trainers `spawn` leaves behind, which nothing else ever removes. Two kinds
 * are left standing and counted in the answer instead:
 * - a trainer held by a spawner block, which would only come back a second later - the block
 *   is what has to go;
 * - a trainer in a battle that is still open, which a removal would end for a player who is
 *   playing it.
 *
 * Only loaded entities are reached, like any vanilla selector: a trainer asleep in an unloaded
 * chunk is not seen.
 *
 * The ID is matched on the entity's own `trainer_id:` aspect and does not have to be loaded
 * any more: a trainer whose pack has been removed is exactly the kind worth cleaning up.
 */
object DespawnTrainerCommand {

    private const val NAME = "despawn"
    private const val LITERAL_ALL = "all"
    private const val ARG_ID = "trainer_id"
    private const val ARG_RADIUS = "radius"
    private const val MAX_RADIUS = 30_000_000

    fun node(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(NAME)
            .then(withRadius(Commands.literal(LITERAL_ALL)) { _ -> null })
            .then(
                withRadius(
                    Commands.argument(ARG_ID, ResourceLocationArgument.id())
                        .suggests { _, builder -> SharedSuggestionProvider.suggestResource(TrainerRegistry.allIds(), builder) }
                ) { ctx ->
                    val input = ResourceLocationArgument.getId(ctx, ARG_ID)
                    TrainerRegistry.resolveId(input) ?: input
                }
            )

    /** Hangs the optional radius under [node], both ends running with the same trainer filter. */
    private fun <T : ArgumentBuilder<CommandSourceStack, T>> withRadius(
        node: T,
        trainer: (CommandContext<CommandSourceStack>) -> ResourceLocation?
    ): T = node
        .executes { ctx -> execute(ctx, trainer(ctx), null) }
        .then(
            Commands.argument(ARG_RADIUS, IntegerArgumentType.integer(1, MAX_RADIUS))
                .executes { ctx -> execute(ctx, trainer(ctx), IntegerArgumentType.getInteger(ctx, ARG_RADIUS)) }
        )

    private fun execute(context: CommandContext<CommandSourceStack>, trainer: ResourceLocation?, radius: Int?): Int {
        val source = context.source
        val origin = source.position
        val reach = radius?.toDouble()?.let { it * it }

        val found = source.level.getEntities(EntityTypeTest.forClass(NPCEntity::class.java)) { npc ->
            val id = TrainerRegistry.idFromAspects(npc.aspects) ?: return@getEntities false
            (trainer == null || id == trainer) && (reach == null || npc.position().distanceToSqr(origin) <= reach)
        }

        var removed = 0
        var held = 0
        var fighting = 0
        // Collected first and removed after: discarding runs unload handlers of ours, and the
        // list is the level's own view of its entities.
        found.toList().forEach { npc ->
            when {
                npc.aspects.any { it.startsWith(CobblemonTrainers.SPAWNER_ASPECT_PREFIX) } -> held++
                npc.battleIds.any { BattleRegistry.getBattle(it) != null } -> fighting++
                else -> {
                    npc.discard()
                    removed++
                }
            }
        }

        source.sendSuccess({ CobblemonTrainers.lang("command.despawn.removed", count(removed)) }, true)
        if (held > 0) {
            source.sendSuccess({ CobblemonTrainers.lang("command.despawn.held", count(held)).withStyle(ChatFormatting.GRAY) }, false)
        }
        if (fighting > 0) {
            source.sendSuccess({ CobblemonTrainers.lang("command.despawn.fighting", count(fighting)).withStyle(ChatFormatting.GRAY) }, false)
        }

        return removed
    }

    private fun count(value: Int): Component = Component.literal(value.toString()).withStyle(ChatFormatting.GOLD)
}
