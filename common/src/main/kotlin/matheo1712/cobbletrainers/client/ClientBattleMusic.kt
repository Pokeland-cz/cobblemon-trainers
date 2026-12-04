package matheo1712.cobbletrainers.client

import com.cobblemon.mod.common.client.CobblemonClient
import matheo1712.cobbletrainers.CobblemonTrainers
import matheo1712.cobbletrainers.client.gui.BattleIntroScreen
import matheo1712.cobbletrainers.client.platform.ClientPlatform
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundSource

/**
 * The trainer battle theme, played and held by the client.
 *
 * The track is played here rather than sent as a [net.minecraft.network.protocol.game.ClientboundSoundPacket]
 * for one reason: **looping is a client-side decision**. `SoundInstance.isLooping` belongs to
 * the instance, and a server packet builds one that plays once - so a battle outlasting its
 * track used to finish in silence. Built here, the instance loops, and vanilla restarts the
 * ogg with no gap at all: a streamed sound asked to loop is served by a
 * `LoopingAudioStream`, which re-opens the file at end of stream.
 *
 * The theme also outlives the moment it started on: a trainer showing a versus screen starts it
 * there rather than at the battle, and [play] lets a track already playing under the same name
 * run on - see [matheo1712.cobbletrainers.battle.TrainerBattleIntro].
 *
 * Also read by `mixin.client.MusicManagerMixin`, which holds the world's own music back for as
 * long as a theme is loaded here. See [matheo1712.cobbletrainers.network.BattleMusicNetworking]
 * for why the client has to be told at all.
 */
object ClientBattleMusic {

    /**
     * The theme currently playing, or null. This is what answers the mixin, rather than asking
     * the sound engine: a streamed sound reaches its channel a moment after [play] returns, and
     * the question being asked is "is a battle on", not "has the audio thread caught up".
     */
    private var playing: SimpleSoundInstance? = null
    private var preview = false

    /** What [playing] was built from, kept to build it again: see [watch]. */
    private var volume = 1f
    private var pitch = 1f

    /** Consecutive ticks the held theme has been missing from the sound engine. */
    private var silentTicks = 0

    /**
     * How long the held theme may be missing before it is started again. Long enough that a
     * stream still opening never counts, short enough that a reload costs a second of silence.
     */
    private const val SILENCE_TOLERANCE_TICKS = 20

    /** Consecutive ticks a battle theme has been held with no battle and no versus screen. */
    private var orphanTicks = 0

    /**
     * How long a battle theme may outlive any sign of its battle. Far longer than the moment
     * between a versus screen closing and the battle interface opening, which is the one
     * legitimate gap.
     */
    private const val ORPHAN_TOLERANCE_TICKS = 200

    fun register() {
        ClientPlatform.current.onClientTick { client -> watch(client) }
    }

    /**
     * Restarts a theme the sound engine dropped behind our back.
     *
     * A sound engine reload - an audio device change, F3+T - stops every sound without telling
     * anyone, so [playing] stays set: the mixin keeps the world quiet and [play] of the same
     * track would let the dead instance "run on", leaving the battle silent for good. The
     * reference still answers [isPlaying]; this only checks that the engine agrees with it, and
     * builds a fresh instance when it has not for a while. A muted Music slider looks the same
     * from here (the engine refuses to start a silent sound), so a muted slider is skipped rather
     * than retried every second; the theme comes back once the slider does.
     */
    private fun watch(client: Minecraft) {
        if (orphaned(client)) return
        val theme = playing
        if (theme == null || client.soundManager.isActive(theme) || muted(client)) {
            silentTicks = 0
            return
        }
        if (++silentTicks < SILENCE_TOLERANCE_TICKS) return

        silentTicks = 0
        start(client, theme.location)
    }

    /**
     * Lets go of a battle theme whose battle is gone without the server saying so.
     *
     * The stop comes from an end handler on the server, behind every other mod's: one of them
     * throwing before ours, or a stop packet lost to a dimension change, left the theme looping
     * and the world's music held back until the next disconnect. The client knows on its own
     * whether a battle is on, so after a while without one - and without a versus screen, which
     * starts the theme ahead of its battle - the theme is dropped. A phone preview has neither
     * and is left alone.
     *
     * @return true when the theme was just dropped, and there is nothing left to watch.
     */
    private fun orphaned(client: Minecraft): Boolean {
        if (playing == null || preview || CobblemonClient.battle != null || client.screen is BattleIntroScreen) {
            orphanTicks = 0
            return false
        }
        if (++orphanTicks < ORPHAN_TOLERANCE_TICKS) return false

        CobblemonTrainers.LOGGER.debug("Battle theme {} outlived its battle, stopping it", playing?.location)
        orphanTicks = 0
        silence()
        return true
    }

    /** The engine never starts a sound it would play at zero: nothing to restart then. */
    private fun muted(client: Minecraft): Boolean =
        client.options.getSoundSourceVolume(SoundSource.MASTER) <= 0f ||
            client.options.getSoundSourceVolume(SoundSource.MUSIC) <= 0f

    fun isPreviewPlaying(): Boolean = preview && playing != null

    /** A phone preview must never replace a battle theme. */
    fun playPreview(track: ResourceLocation, volume: Float, pitch: Float): Boolean {
        if (playing != null && !preview) return false
        play(track, volume, pitch)
        preview = true
        return true
    }

    @JvmStatic
    fun stopPreview() {
        if (preview) silence()
    }

    /** Java-friendly: the mixin is the only caller. */
    @JvmStatic
    fun isPlaying(): Boolean = playing != null

    /**
     * Whether the theme held is a battle's, not a phone preview's. What Cobblemon's own battle
     * music has to yield to: a preview is not a battle, and silencing a battle's theme for it
     * left that battle playing to world music. Java-friendly, for BattleMusicHandlerMixin.
     */
    @JvmStatic
    fun isBattleThemePlaying(): Boolean = playing != null && !preview

    /**
     * Starts the theme, alone. Everything already playing in the music category is stopped
     * first - the world's own track through the music manager, so that it also lets go of its
     * reference to it, then whatever else was left.
     *
     * The instance is `relative` with no attenuation, like every music vanilla plays: it sits
     * on the listener, so nothing here depends on where the player is standing.
     */
    fun play(track: ResourceLocation, volume: Float, pitch: Float) {
        // A battle takes ownership even when it requests the preview's current track.
        preview = false
        // The one track twice: a trainer with a versus screen starts their theme on it, and the
        // battle it announces asks for the same one a few seconds later. Starting it again there
        // would drop the track back to its opening bars just as the fight begins, so whatever is
        // already playing under that name is left to run - as long as it really is playing: a
        // reference the sound engine dropped on a reload is not a track worth keeping.
        val client = Minecraft.getInstance()
        val current = playing
        if (current?.location == track && client.soundManager.isActive(current)) return

        silence()
        client.musicManager.stopPlaying()
        client.soundManager.stop(null, SoundSource.MUSIC)

        this.volume = volume
        this.pitch = pitch
        start(client, track)
    }

    /** Builds the looping instance and hands it to the engine; [preview] is left as it is. */
    private fun start(client: Minecraft, track: ResourceLocation) {
        silentTicks = 0
        orphanTicks = 0
        val theme = SimpleSoundInstance(
            track,
            SoundSource.MUSIC,
            volume,
            pitch,
            SoundInstance.createUnseededRandom(),
            true,
            0,
            SoundInstance.Attenuation.NONE,
            0.0,
            0.0,
            0.0,
            true
        )
        playing = theme
        client.soundManager.play(theme)
    }

    /**
     * Stops the theme. `stopPlaying` is called on the way out for its side effect on the world's
     * music: it pushes the countdown to the next track back by a hundred ticks, so the overworld
     * does not strike up the instant a battle ends.
     */
    fun silence() {
        preview = false
        val theme = playing ?: return

        playing = null
        val client = Minecraft.getInstance()
        client.soundManager.stop(theme)
        client.musicManager.stopPlaying()
    }

    /**
     * Forgotten on disconnect: a client that leaves mid-battle would otherwise keep the world's
     * music silenced on the next one, no server being left to release it. The reference alone is
     * dropped - the sounds themselves are stopped by the client's own teardown.
     */
    fun clear() {
        preview = false
        playing = null
        silentTicks = 0
        orphanTicks = 0
    }
}
