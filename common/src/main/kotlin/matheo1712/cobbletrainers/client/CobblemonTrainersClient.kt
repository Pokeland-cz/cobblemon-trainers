package matheo1712.cobbletrainers.client

import matheo1712.cobbletrainers.client.platform.ClientPlatform
import matheo1712.cobbletrainers.platform.Platform

import matheo1712.cobbletrainers.client.gui.BattleIntroScreen
import matheo1712.cobbletrainers.client.gui.BattlePhoneScreen
import matheo1712.cobbletrainers.client.cache.TrainerSkinCache
import matheo1712.cobbletrainers.client.cache.TrainerSkinOverrides
import matheo1712.cobbletrainers.client.cache.TrainerTeamCache
import matheo1712.cobbletrainers.client.gui.TrainerSpawnerScreen
import matheo1712.cobbletrainers.client.render.TrainerOutfitRenderer
import matheo1712.cobbletrainers.network.BattleIntroPayload
import matheo1712.cobbletrainers.network.BattleMusicPayload
import matheo1712.cobbletrainers.network.OpenBattlePhonePayload
import matheo1712.cobbletrainers.network.OpenTrainerSpawnerPayload
import matheo1712.cobbletrainers.network.TrainerSkinPayload
import matheo1712.cobbletrainers.network.TrainerTeamPayload
import matheo1712.cobbletrainers.CobblemonTrainers
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.client.Minecraft
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.Entity
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.resources.ResourceManager

/**
 * Client entrypoint.
 *
 * The mod is a server-side affair almost everywhere - trainers come from datapacks and fight
 * on the server. What cannot be: the two screens. The trainer spawner has one, and so does the
 * battle phone; a screen only exists on a client. This registers the packets that open them,
 * the two that feed the phone its skins and its teams, and the one thing here that is not a
 * screen: the party slot the player has selected, which Cobblemon keeps client-side.
 *
 * Drawing is the other thing only a client can do: a trainer's clothes are hung on Cobblemon's
 * model by [matheo1712.cobbletrainers.client.render.TrainerOutfitRenderer], out of a mixin
 * rather than from here - all this owes it is a chance to drop what it baked when the resource
 * packs change.
 */
object CobblemonTrainersClient {

    /** The server's registry generation the cached skins and teams were sent under. */
    private var phoneGeneration: Int? = null

    fun onInitializeClient() {
        ClientPokemonSelection.register()
        ClientBattleMusic.register()

        ClientPlatform.current.receive(OpenTrainerSpawnerPayload.TYPE) { payload, client ->
            client.setScreen(TrainerSpawnerScreen(payload))
        }

        ClientPlatform.current.receive(OpenBattlePhonePayload.TYPE) { payload, client ->
            // A server `/reload` since the last listing: the skins and teams kept from it may
            // belong to trainers that have changed, so they are asked for again.
            if (phoneGeneration != null && phoneGeneration != payload.generation) {
                TrainerSkinCache.clear()
                TrainerTeamCache.clear()
            }
            phoneGeneration = payload.generation
            client.setScreen(BattlePhoneScreen(payload))
        }

        ClientPlatform.current.receive(TrainerSkinPayload.TYPE) { payload, _ ->
            TrainerSkinCache.accept(payload)
        }

        ClientPlatform.current.receive(TrainerTeamPayload.TYPE) { payload, _ ->
            TrainerTeamCache.accept(payload)
        }

        // A screen too, but one nobody opened: the trainer's versus screen, raised by the
        // server a few seconds before the battle it announces.
        ClientPlatform.current.receive(BattleIntroPayload.TYPE) { payload, client ->
            client.setScreen(BattleIntroScreen(payload))
        }

        // Not a screen either: the battle theme, which the client plays itself so that it can
        // loop and so that the world's own music stays out of the way.
        ClientPlatform.current.receive(BattleMusicPayload.TYPE) { payload, _ ->
            val track = payload.track
            if (track == null) ClientBattleMusic.silence()
            else ClientBattleMusic.play(track, payload.volume, payload.pitch)
        }

        // Skins are cached for the world they were sent from: another server may hold other
        // trainers under the same IDs, and the textures are ours to free.
        ClientPlatform.current.onDisconnect {
            TrainerSkinCache.clear()
            TrainerTeamCache.clear()
            ClientBattleMusic.clear()
            phoneGeneration = null
        }

        ClientPlatform.current.onEntityUnload(::releaseNpcSkin)

        Platform.current.registerReloadListener(PackType.CLIENT_RESOURCES, CobblemonTrainers.id("outfits"), OutfitReloadListener::onResourceManagerReload)
        Platform.current.registerReloadListener(PackType.CLIENT_RESOURCES, CobblemonTrainers.id("skins"), SkinReloadListener::onResourceManagerReload)
    }

    /**
     * Frees the skin texture Cobblemon made for a trainer that has left this client's world.
     *
     * Cobblemon's `NPCClientDelegate` turns `NPC_PLAYER_TEXTURE` into a `DynamicTexture`
     * registered under `cobblemon:<uuid>`, and nothing in Cobblemon ever releases it: every
     * trainer UUID a client sees - a call, a spawner respawn or rebuild - kept its native image
     * and its GL texture for the rest of the game, across servers. A trainer that comes back
     * into view is a fresh client entity whose synced data registers the texture again. Only
     * our own trainers are touched: other NPCs are another mod's to manage. The battle phone's
     * preview entity never joins a level and frees its own, see BattlePhoneScreen.
     */
    private fun releaseNpcSkin(entity: Entity) {
        if (entity !is NPCEntity) return
        if (entity.aspects.none { it.startsWith(CobblemonTrainers.TRAINER_ASPECT_PREFIX) }) return
        ResourceLocation.tryBuild("cobblemon", entity.uuid.toString())?.let {
            Minecraft.getInstance().textureManager.release(it)
        }
    }

    /**
     * Drops the vanilla armour models the outfit renderer baked. They come out of the resource
     * packs like any other model, so the ones baked from the old packs are stale the moment the
     * new ones are in.
     */
    private object OutfitReloadListener {

        fun onResourceManagerReload(manager: ResourceManager) {
            TrainerOutfitRenderer.clear()
        }
    }

    /**
     * Forgets which trainer skins this client's own resource packs can override.
     *
     * A reload is the one moment that answer changes, and the skins already built on the old
     * one are stale with it: dropping them has the phone ask the server again, which is the
     * only way a freshly added pack can win a trainer it did not hold a moment ago. See
     * [TrainerSkinOverrides].
     */
    private object SkinReloadListener {

        fun onResourceManagerReload(manager: ResourceManager) {
            TrainerSkinOverrides.clear()
            TrainerSkinCache.clear()
        }
    }
}
