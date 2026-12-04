package matheo1712.cobbletrainers.datapack_handler

import matheo1712.cobbletrainers.platform.Platform

import matheo1712.cobbletrainers.CobblemonTrainers
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.packs.PackLocationInfo
import net.minecraft.server.packs.PackSelectionConfig
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.repository.FolderRepositorySource
import net.minecraft.server.packs.repository.Pack
import net.minecraft.server.packs.repository.PackSource
import net.minecraft.server.packs.repository.RepositorySource
import net.minecraft.world.level.storage.LevelStorageSource
import net.minecraft.world.level.validation.DirectoryValidator
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Consumer
import java.util.zip.ZipFile

/**
 * Loads datapacks jar dropped in mods/.
 */
class ModsFolderPackSource private constructor(private val packType: PackType) : RepositorySource {

    private val kind = if (packType == PackType.SERVER_DATA) "data" else "resource"

    private val selection = PackSelectionConfig(
        packType == PackType.CLIENT_RESOURCES,
        Pack.Position.TOP,
        false
    )

    override fun loadPacks(consumer: Consumer<Pack>) {
        val folder = MODS_FOLDER
        if (!Files.isDirectory(folder)) return

        try {
            FolderRepositorySource.discoverPacks(folder, VALIDATOR) { path, supplier ->
                createPack(path, supplier)?.let(consumer::accept)
            }
        } catch (e: Exception) {
            CobblemonTrainers.LOGGER.warn("Failed to scan {} for packs: {}", folder, e.message)
        }
    }

    private fun createPack(path: Path, supplier: Pack.ResourcesSupplier): Pack? {
        val name = path.fileName.toString()
        val info = locationInfo(path)

        if (!isOurs(path, supplier, info)) return null

        val pack = Pack.readMetaAndCreate(info, supplier, packType, selection)
        if (pack != null) {
            CobblemonTrainers.LOGGER.info("Reading mods/{} as a {} pack", name, kind)
        }
        return pack
    }

    /**
     * A candidate is ours when the loader ignored it (no loader metadata) and it actually holds
     * something for this pack type - so a data-only pack never shows up in the resource pack
     * screen, and vice versa.
     */
    private fun isOurs(path: Path, supplier: Pack.ResourcesSupplier, info: PackLocationInfo): Boolean =
        try {
            !isModArchive(path) && remembered(contentByArchive, path) {
                supplier.openPrimary(info).use { resources -> resources.getNamespaces(packType).isNotEmpty() }
            }
        } catch (e: Exception) {
            CobblemonTrainers.LOGGER.warn("Could not open {} as a pack: {}", info.id(), e.message)
            false
        }

    /** Whether each archive holds anything for this [packType], see [remembered]. */
    private val contentByArchive = ConcurrentHashMap<Path, Pair<FileStamp, Boolean>>()

    companion object {
        @JvmField
        val SERVER_DATA: ModsFolderPackSource = ModsFolderPackSource(PackType.SERVER_DATA)

        @JvmField
        val CLIENT_RESOURCES: ModsFolderPackSource = ModsFolderPackSource(PackType.CLIENT_RESOURCES)

        /** Distinguishes these from a `file/<name>` pack of the `datapacks/` folder. */
        private const val ID_PREFIX = "mods/"

        /**
         * Reads one file out of the packs of `mods/`, outside of any pack repository.
         *
         * A trainer texture has to be read by the logical server - see [matheo1712.cobbletrainers.trainers.TrainerTextures] - and
         * no server-side resource manager ever looks at `assets/`. The scan is the same one
         * [loadPacks] performs, minus the loader metadata filter: an archive the loader did load
         * is already on the classpath, where the caller looks first, so reading it here would
         * only ever repeat that answer.
         *
         * @return the file content, or null when no pack of the folder holds it.
         */
        fun readResource(packType: PackType, location: ResourceLocation): ByteArray? {
            val folder = MODS_FOLDER
            if (!Files.isDirectory(folder)) return null

            var found: ByteArray? = null
            try {
                FolderRepositorySource.discoverPacks(folder, VALIDATOR) { path, supplier ->
                    // A mod's own jar is on the classpath, where the caller has already looked:
                    // opening every mod of the folder again for each texture would only ever
                    // repeat that answer.
                    if (found == null && !isModArchiveQuietly(path)) {
                        found = readResource(supplier, locationInfo(path), packType, location)
                    }
                }
            } catch (e: Exception) {
                CobblemonTrainers.LOGGER.warn("Failed to scan {} for {}: {}", folder, location, e.message)
            }
            return found
        }

        private fun readResource(
            supplier: Pack.ResourcesSupplier,
            info: PackLocationInfo,
            packType: PackType,
            location: ResourceLocation
        ): ByteArray? =
            try {
                supplier.openPrimary(info).use { resources ->
                    resources.getResource(packType, location)?.get()?.use { it.readBytes() }
                }
            } catch (e: Exception) {
                CobblemonTrainers.LOGGER.warn("Could not read {} from {}: {}", location, info.id(), e.message)
                null
            }

        /**
         * Size and modification time of an archive: what says it is still the file that was
         * looked at, without opening it.
         */
        private data class FileStamp(val size: Long, val modified: Long)

        /** Whether each archive of the folder carries loader metadata, see [remembered]. */
        private val modByArchive = ConcurrentHashMap<Path, Pair<FileStamp, Boolean>>()

        /**
         * Whether the loader reads this candidate itself, because it carries loader metadata.
         *
         * PackResources rejects uppercase path segments, including NeoForge's META-INF, so the
         * metadata is looked up at the root of the candidate rather than through the pack.
         */
        private fun isModArchive(path: Path): Boolean {
            val metadata = Platform.current.modMetadataPaths
            if (Files.isDirectory(path)) {
                return metadata.any { segments -> Files.exists(segments.fold(path) { base, part -> base.resolve(part) }) }
            }
            return remembered(modByArchive, path) {
                ZipFile(path.toFile()).use { zip -> metadata.any { zip.getEntry(it.joinToString("/")) != null } }
            }
        }

        /** [isModArchive] for a reader that would rather try the archive than fail on it. */
        private fun isModArchiveQuietly(path: Path): Boolean =
            try {
                isModArchive(path)
            } catch (e: Exception) {
                false
            }

        /**
         * An answer about an archive of `mods/`, worked out once per version of the file.
         *
         * Every `/reload`, both pack types, and every trainer texture read from the folder used
         * to open every jar in `mods/` - a modded server easily has two hundred - to answer a
         * question whose answer only changes when the file does. The size and modification time
         * stand for "the same file"; a pack being edited in place is a folder, and a folder is
         * never remembered, its checks being a few file lookups anyway.
         */
        private fun remembered(
            cache: ConcurrentHashMap<Path, Pair<FileStamp, Boolean>>,
            path: Path,
            compute: () -> Boolean
        ): Boolean {
            if (Files.isDirectory(path)) return compute()
            val stamp = FileStamp(Files.size(path), Files.getLastModifiedTime(path).toMillis())
            cache[path]?.takeIf { it.first == stamp }?.let { return it.second }
            return compute().also { cache[path] = stamp to it }
        }

        private fun locationInfo(path: Path): PackLocationInfo {
            val name = path.fileName.toString()
            return PackLocationInfo(
                ID_PREFIX + name,
                Component.literal(name),
                PackSource.BUILT_IN,
                Optional.empty()
            )
        }

        private val MODS_FOLDER: Path by lazy {
            Platform.current.modsDirectory
        }

        private val VALIDATOR: DirectoryValidator by lazy {
            LevelStorageSource.parseValidator(
                Platform.current.gameDirectory.resolve("allowed_symlinks.txt")
            )
        }
    }
}
