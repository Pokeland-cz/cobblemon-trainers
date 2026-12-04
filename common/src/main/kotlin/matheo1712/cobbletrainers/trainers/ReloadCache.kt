package matheo1712.cobbletrainers.trainers

/**
 * A memo that forgets everything at each [TrainerRegistry.reload].
 *
 * For what is read out of a pack and costs something to read - a team through Cobblemon's
 * registries, a party requirement through its property parser, a reward through the item
 * parser - and is asked again and again with the same answer until the pack changes. The
 * generation is compared on each lookup rather than the registry clearing every cache itself,
 * so the registry does not have to know who keeps one.
 *
 * A null answer is remembered like any other: an unreadable entry is exactly what should be
 * warned about once per reload rather than on every lookup.
 *
 * Server thread only, like every caller and like [TrainerRegistry.reload] itself.
 */
class ReloadCache<K : Any, V> {

    private val entries = HashMap<K, V>()
    private var generation = -1

    fun getOrPut(key: K, compute: () -> V): V {
        if (generation != TrainerRegistry.generation) {
            entries.clear()
            generation = TrainerRegistry.generation
        }
        if (entries.containsKey(key)) {
            @Suppress("UNCHECKED_CAST")
            return entries[key] as V
        }
        return compute().also { entries[key] = it }
    }
}
