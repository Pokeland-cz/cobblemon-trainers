package matheo1712.cobbletrainers.trainers

import com.google.gson.Gson
import net.minecraft.core.RegistryAccess
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceLocation
import java.util.UUID
import kotlin.test.*

class TrainerCooldownTest {
    private val trainer = ResourceLocation.parse("pack:steel")
    private val player = UUID.fromString("00000000-0000-4000-8000-000000000001")

    @Test fun `durations read the way a pack writes them`() {
        assertEquals(0L, TrainerCooldown.parse(""))
        assertEquals(90_000L, TrainerCooldown.parse("90s"))
        assertEquals(90_000L, TrainerCooldown.parse("90"))
        assertEquals(30 * 60_000L, TrainerCooldown.parse("30m"))
        assertEquals(24 * 3_600_000L, TrainerCooldown.parse("24H"))
        assertEquals(36 * 3_600_000L, TrainerCooldown.parse("1d 12h"))
        assertEquals(36 * 3_600_000L, TrainerCooldown.parse("1d12h"))
        assertNull(TrainerCooldown.parse("one day"))
        assertNull(TrainerCooldown.parse("12w"))
        assertNull(TrainerCooldown.parse("-5m"))
    }

    @Test fun `the field defaults to no cooldown and an unreadable one is none`() {
        val gson = Gson()
        assertEquals(0L, gson.fromJson("{}", TrainerDefinition::class.java).progress.cooldownMillis)
        assertEquals(3_600_000L, gson.fromJson("""{"progress":{"cooldown":"1h"}}""", TrainerDefinition::class.java).progress.cooldownMillis)
        assertEquals(0L, TrainerProgressRules(cooldown = "soon").cooldownMillis)
    }

    @Test fun `the wait counts down from the last win and never exceeds the cooldown`() {
        val hour = 3_600_000L
        assertEquals(0L, TrainerCooldown.remaining(null, hour, 1_000L))
        assertEquals(0L, TrainerCooldown.remaining(1_000L, 0L, 1_000L))
        assertEquals(hour, TrainerCooldown.remaining(1_000L, hour, 1_000L))
        assertEquals(hour / 2, TrainerCooldown.remaining(0L, hour, hour / 2))
        assertEquals(0L, TrainerCooldown.remaining(0L, hour, 2 * hour))
        // A clock set back after the win.
        assertEquals(hour, TrainerCooldown.remaining(10 * hour, hour, 0L))
    }

    @Test fun `win times survive a save and go with a reset victory`() {
        val progress = TrainerProgress()
        progress.recordVictory(trainer, player)
        progress.recordWinTime(trainer, player, 42L)
        val loaded = TrainerProgress.load(progress.save(CompoundTag(), RegistryAccess.EMPTY))
        assertEquals(42L, loaded.lastWinTime(trainer, player))
        assertTrue(loaded.forgetVictory(trainer, player))
        assertNull(loaded.lastWinTime(trainer, player))
    }
}
