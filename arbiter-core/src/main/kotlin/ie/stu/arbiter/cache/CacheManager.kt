package ie.stu.arbiter.cache

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Manages reading and writing verification cache files.
 *
 * Cache files are stored alongside the contracts.yaml file with the name
 * `arbiter-cache.yaml`.
 */
class CacheManager {

    private val yaml = Yaml(
        configuration = YamlConfiguration(
            encodeDefaults = true,
            strictMode = false
        )
    )

    /**
     * Load the cache for a contracts file.
     *
     * @param contractsPath Path to the contracts.yaml file
     * @return The cached data, or an empty cache if no cache exists
     */
    fun loadCache(contractsPath: String): VerificationCacheData {
        val cachePath = getCachePath(contractsPath)

        if (!cachePath.exists()) {
            return VerificationCacheData()
        }

        return try {
            val content = cachePath.readText()
            yaml.decodeFromString(VerificationCacheData.serializer(), content)
        } catch (e: Exception) {
            // If cache is corrupted, start fresh
            System.err.println("Warning: Could not read cache file, starting fresh: ${e.message}")
            VerificationCacheData()
        }
    }

    /**
     * Save the cache for a contracts file.
     *
     * @param contractsPath Path to the contracts.yaml file
     * @param cache The cache data to save
     */
    fun saveCache(contractsPath: String, cache: VerificationCacheData) {
        val cachePath = getCachePath(contractsPath)

        try {
            val content = yaml.encodeToString(VerificationCacheData.serializer(), cache)
            cachePath.writeText(content)
        } catch (e: Exception) {
            System.err.println("Warning: Could not write cache file: ${e.message}")
        }
    }

    /**
     * Get the cache file path for a contracts file.
     */
    fun getCachePath(contractsPath: String): Path {
        val contractsFile = Path.of(contractsPath)
        val parentDir = contractsFile.parent ?: Path.of(".")
        return parentDir.resolve("arbiter-cache.yaml")
    }
}
