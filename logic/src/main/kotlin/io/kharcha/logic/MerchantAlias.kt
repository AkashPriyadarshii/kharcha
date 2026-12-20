package io.kharcha.logic

/**
 * Learned raw merchant -> clean display name alias map.
 * JSON-serializable: normalized raw merchant key -> clean display name.
 * Complements MerchantCategory (merchant -> category); this map only
 * renames the merchant, it does not categorize.
 */
typealias MerchantAliasMap = Map<String, String>

object MerchantAlias {
    const val MAX_MERCHANT_ALIASES = 500

    private val APOSTROPHES = Regex("['’‘`´]")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    /**
     * Mirrors MerchantCategory.normalizeMerchantKey (trim, lowercase,
     * collapse whitespace), then punctuation-normalizes: apostrophe-like
     * characters are dropped ("McDonald's" -> "mcdonalds") and every other
     * run of non-[a-z0-9] characters becomes a single space
     * ("SWIGGY/LTD!!" -> "swiggy ltd"). Empty / punctuation-only -> "".
     */
    fun normalizeMerchantKey(raw: String): String =
        MerchantCategory.normalizeMerchantKey(raw)
            .replace(APOSTROPHES, "")
            .replace(NON_ALNUM, " ")
            .let { JsCompat.collapseWhitespace(JsCompat.trimJs(it)) }

    /**
     * Returns a safe alias map from untrusted persisted data. Non-object,
     * null, and array inputs yield an empty map. An entry is kept only when
     * its key is a string whose normalized form is non-empty and equal to
     * the key itself (dropping non-normalized keys and crafted "__proto__"
     * keys), its value is a string with non-empty trimmed form, and the
     * value is not a self-alias (normalized value differs from the key).
     * Keys such as "constructor" are plain map entries in Kotlin.
     */
    fun sanitizeAliasMap(value: Any?): MerchantAliasMap {
        if (value !is Map<*, *>) return emptyMap()
        val entries = LinkedHashMap<String, String>()
        for ((key, rawValue) in value) {
            if (key !is String || key.isEmpty()) continue
            val normalized = normalizeMerchantKey(key)
            if (normalized.isEmpty() || normalized != key) continue
            if (rawValue !is String || JsCompat.trimJs(rawValue).isEmpty()) continue
            if (normalizeMerchantKey(rawValue) == key) continue
            entries[key] = rawValue
        }
        return entries
    }

    /**
     * Returns a new map with rawMerchant aliased to cleanName, or the same
     * map when nothing is learnable (blank raw/clean, self-alias where the
     * normalized key equals the normalized clean name, or unchanged value).
     * Input is never mutated.
     *
     * Cap rule (deterministic): at most MAX_MERCHANT_ALIASES (500) entries.
     * Adding a NEW key when full evicts the lexicographically smallest
     * normalized key(s) first (UTF-16 code-unit order, independent of
     * insertion order), so the result is stable across JSON round-trips.
     * Updating an existing key evicts nothing.
     */
    fun learnAlias(map: MerchantAliasMap, rawMerchant: String, cleanName: String): MerchantAliasMap {
        val key = normalizeMerchantKey(rawMerchant)
        val clean = JsCompat.collapseWhitespace(JsCompat.trimJs(cleanName))
        if (key.isEmpty() || clean.isEmpty()) return map
        if (key == normalizeMerchantKey(clean)) return map
        if (map.containsKey(key) && map[key] == clean) return map

        val next = LinkedHashMap(map)
        if (!map.containsKey(key)) {
            while (next.size >= MAX_MERCHANT_ALIASES) {
                // String.compareTo is UTF-16 code-unit order, same as JS
                // default Array.sort, and independent of insertion order.
                val smallest = next.keys.sorted().firstOrNull() ?: break
                next.remove(smallest)
            }
        }
        next[key] = clean
        return next
    }

    /** Normalized lookup; null when absent or blank. */
    fun resolveAlias(map: Map<*, *>, rawMerchant: String): String? {
        val key = normalizeMerchantKey(rawMerchant)
        if (key.isEmpty()) return null
        if (!map.containsKey(key)) return null
        val value = map[key]
        return if (value is String && JsCompat.trimJs(value).isNotEmpty()) value else null
    }

    /**
     * Drops entries whose clean name is not in validCleanNames (exact,
     * case-sensitive match after trimming). The input is sanitized first
     * (see sanitizeAliasMap), so garbage persisted values never throw.
     * Without a valid set, returns a sanitized copy. Input is never mutated.
     */
    fun pruneAliases(map: Any?, validCleanNames: List<String>? = null): MerchantAliasMap {
        val sanitized = sanitizeAliasMap(map)
        if (validCleanNames == null) return sanitized
        val valid = HashSet<String>()
        for (name in validCleanNames) valid.add(JsCompat.trimJs(name))
        val entries = LinkedHashMap<String, String>()
        for ((key, value) in sanitized) {
            if (valid.contains(JsCompat.trimJs(value))) entries[key] = value
        }
        return entries
    }
}
