package io.kharcha.nativeapp.ui.icons

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LOGOS_ASSET_DIR = "logos"
private const val LOGO_CACHE_SIZE = 128
private const val MIN_PREFIX_SLUG_LENGTH = 4

/**
 * Common Indian bank and brand aliases mapped to candidate asset slugs
 * (tried in order; first slug present in `availableSlugs` wins).
 */
private val BRAND_LOGO_ALIASES: Map<String, List<String>> = mapOf(
    "state bank of india" to listOf("sbi"),
    "state bank" to listOf("sbi"),
    "sbi" to listOf("sbi"),
    "bob" to listOf("bank_of_baroda"),
    "pnb" to listOf("punjab_national_bank"),
    "cbi" to listOf("central_bank_of_india"),
    "hdfc" to listOf("hdfc_bank", "hdfc"),
    "icici" to listOf("icici_bank", "icici"),
    "axis" to listOf("axis_bank", "axis"),
    "kotak" to listOf("kotak_mahindra_bank", "kotak"),
    "idfc" to listOf("idfc_first_bank", "idfc"),
    "indusind" to listOf("indusind_bank"),
    "yes" to listOf("yes_bank"),
    "rbl" to listOf("rbl_bank"),
    "federal" to listOf("federal_bank"),
    "canara" to listOf("canara_bank"),
    "bandhan" to listOf("bandhan_bank"),
    "iob" to listOf("indian_overseas_bank"),
    "american express" to listOf("amex"),
    "amex" to listOf("amex"),
    "blusmart" to listOf("blu_smart"),
    "cult fit" to listOf("cultfit"),
    "sonyliv" to listOf("sony_liv"),
    "vodafone idea" to listOf("vodafone_idea", "vodafone"),
    "d mart" to listOf("dmart"),
    "big basket" to listOf("bigbasket"),
    "jio mart" to listOf("jiomart"),
    "indmoney" to listOf("ind_money"),
    "swiggy instamart" to listOf("swiggy"),
    "amazon prime" to listOf("amazon_prime", "amazon"),
    "amazon pay" to listOf("amazon_pay", "amazon"),
    "amazon fresh" to listOf("amazon"),
)

/**
 * Pure slug resolver for bundled brand/bank logos in `assets/logos/`.
 *
 * Matching order:
 * 1. Exact normalized slug and curated dictionary key (spaces -> `_`).
 * 2. Alias lookup for common Indian banks/brands.
 * 3. Longest contiguous whole-token match against [availableSlugs].
 * 4. Longest prefix match against [availableSlugs] with length >= [MIN_PREFIX_SLUG_LENGTH]
 *    so short slugs (e.g. `"we"`, `"sbi"`) never false-match inside unrelated words.
 */
fun resolveBrandLogoSlug(rawName: String, availableSlugs: Set<String>): String? {
    if (availableSlugs.isEmpty()) return null
    val normalized = MerchantDictionary.normalize(rawName)
    if (normalized.isEmpty()) return null

    // 1. Exact normalized slug.
    val exactSlug = normalized.replace(' ', '_')
    if (exactSlug in availableSlugs) return exactSlug

    // 1b. Alias on normalized input.
    firstAvailableAlias(normalized, availableSlugs)?.let { return it }

    // 1c. MerchantDictionary lookup key (and alias on that key).
    val dictKey = MerchantDictionary.lookup(rawName)?.key
    if (dictKey != null) {
        val dictSlug = dictKey.replace(' ', '_')
        if (dictSlug in availableSlugs) return dictSlug
        firstAvailableAlias(dictKey, availableSlugs)?.let { return it }
    }

    // 2. Longest contiguous whole-token match (avoids substring false positives).
    val tokens = normalized.split(' ').filter { it.isNotEmpty() }
    for (len in tokens.size downTo 1) {
        for (start in 0..(tokens.size - len)) {
            val slice = tokens.subList(start, start + len)
            val candidate = slice.joinToString("_")
            if (candidate in availableSlugs) return candidate
            val phrase = slice.joinToString(" ")
            firstAvailableAlias(phrase, availableSlugs)?.let { return it }
            val joined = slice.joinToString("")
            if (joined.length >= MIN_PREFIX_SLUG_LENGTH && joined in availableSlugs) return joined
        }
    }

    // 3. Longest prefix match (min length 4).
    val compactInput = tokens.joinToString("")
    var bestSlug: String? = null
    var bestLen = 0
    for (slug in availableSlugs) {
        if (slug.length < MIN_PREFIX_SLUG_LENGTH) continue
        val matchesUnderscored = exactSlug.startsWith(slug)
        val matchesCompact = compactInput.startsWith(slug.replace("_", ""))
        if (matchesUnderscored || matchesCompact) {
            if (slug.length > bestLen) {
                bestLen = slug.length
                bestSlug = slug
            }
        }
    }
    return bestSlug
}

private fun firstAvailableAlias(key: String, availableSlugs: Set<String>): String? {
    val candidates = BRAND_LOGO_ALIASES[key] ?: return null
    return candidates.firstOrNull { it in availableSlugs }
}

/**
 * Thread-safe, offline-only cache for bundled WebP logos in `assets/logos/`.
 * Uses `android.util.LruCache` with zero external image-loading dependencies.
 */
object BrandLogoCache {
    private val cache = LruCache<String, ImageBitmap>(LOGO_CACHE_SIZE)
    private val lock = Any()

    @Volatile
    private var slugIndex: Set<String>? = null
    private val failedSlugs = mutableSetOf<String>()

    /** Lists available `[a-z0-9_]+` logo slugs once and caches them in memory. */
    fun availableSlugs(context: Context): Set<String> {
        slugIndex?.let { return it }
        synchronized(lock) {
            slugIndex?.let { return it }
            val loaded = try {
                context.applicationContext.assets
                    .list(LOGOS_ASSET_DIR)
                    .orEmpty()
                    .filter { it.endsWith(".webp", ignoreCase = true) }
                    .map { it.substringBeforeLast('.') }
                    .toSet()
            } catch (_: IOException) {
                emptySet()
            }
            slugIndex = loaded
            return loaded
        }
    }

    /** Resolves and returns a cached [ImageBitmap] for [rawName], or `null` on miss/error. */
    fun loadForName(context: Context, rawName: String): ImageBitmap? {
        if (rawName.isBlank()) return null
        val slug = resolveBrandLogoSlug(rawName, availableSlugs(context)) ?: return null
        return loadSlug(context, slug)
    }

    /** Fast non-blocking cache lookup (never touches disk/assets on UI thread). */
    fun peekCached(rawName: String): ImageBitmap? {
        val index = slugIndex ?: return null
        val slug = resolveBrandLogoSlug(rawName, index) ?: return null
        synchronized(lock) { return cache.get(slug) }
    }

    /** Returns a cached [ImageBitmap] for [slug], decoding from assets on first access. */
    fun loadSlug(context: Context, slug: String): ImageBitmap? {
        synchronized(lock) {
            cache.get(slug)?.let { return it }
            if (slug in failedSlugs) return null
        }
        val decoded = try {
            context.applicationContext.assets.open("$LOGOS_ASSET_DIR/$slug.webp").use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        } catch (_: IOException) {
            null
        }
        synchronized(lock) {
            if (decoded != null) {
                cache.put(slug, decoded)
            } else {
                failedSlugs.add(slug)
            }
        }
        return decoded
    }
}

/** Returns true when a bundled logo slug exists for [merchant], without decoding the PNG. */
fun hasBrandLogo(context: Context, merchant: String?): Boolean {
    if (merchant.isNullOrBlank()) return false
    return resolveBrandLogoSlug(merchant, BrandLogoCache.availableSlugs(context)) != null
}

/**
 * Remembers the bundled brand/bank logo [ImageBitmap] matching [name], or `null` if unavailable.
 * Cache hits return synchronously; cold asset scans and PNG decodes run on [Dispatchers.IO]
 * so scrolling never stalls the UI thread.
 */
@Composable
fun rememberBrandLogoBitmap(name: String): ImageBitmap? {
    val context = LocalContext.current
    return androidx.compose.runtime.key(name, context) {
        val initial = if (name.isBlank()) null else BrandLogoCache.peekCached(name)
        val bitmap by produceState(initialValue = initial, key1 = name, key2 = context) {
            if (name.isBlank() || value != null) return@produceState
            value = withContext(Dispatchers.IO) {
                BrandLogoCache.loadForName(context, name)
            }
        }
        bitmap
    }
}
