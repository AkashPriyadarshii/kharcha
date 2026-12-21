package io.kharcha.nativeapp.ui.icons

import java.util.Locale

/**
 * One curated merchant: a stable normalized [key], the [category] it belongs to
 * (always one of `Money.CATEGORIES`) and an optional [shortName] used for the
 * monogram initials.
 *
 * Keys are plain strings, never logos: the dictionary only decides a tint and a
 * two-letter monogram, so no brand artwork is needed or bundled.
 */
data class MerchantEntry(
    val key: String,
    val category: String,
    val shortName: String? = null,
)

/**
 * Curated merchant dictionary for the monogram avatar system.
 *
 * ## Normalization
 * `normalize` lowercases with [Locale.ROOT], deletes apostrophes, turns every
 * run of non-ASCII-alphanumerics into one space and collapses whitespace.
 * Trailing legal/payment noise tokens (`pvt`, `ltd`, `limited`, `private`,
 * `payments`, `payment`) are then dropped while at least one token survives.
 * `india` is deliberately kept: it is part of two-word brands ("Air India"),
 * and whole-word contains matching already ignores it as noise everywhere else
 * ("Amazon India" still matches `amazon`). Examples:
 *
 * - `"  Swiggy  "` -> `"swiggy"`
 * - `"Domino's Pizza"` -> `"dominos pizza"`
 * - `"Paytm Payments Ltd"` -> `"paytm"`
 * - `"HDFC Bank India"` -> `"hdfc bank india"`
 *
 * ## Matching rule
 * 1. Exact key match on the normalized input.
 * 2. Otherwise the longest whole-word match: a key matches only when all of its
 *    tokens appear as a contiguous run of complete tokens in the input, so a
 *    key can never match inside another word ("ola" never matches "Olay").
 *    Candidates are ranked by token count (descending), then key length
 *    (descending), then key (ascending), which makes the result deterministic.
 * 3. No match -> `null`; callers keep their own fallback (the avatar keeps the
 *    hash-based tone and the plain initials).
 */
object MerchantDictionary {
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val SUFFIX_TOKENS = setOf(
        "pvt", "ltd", "limited", "private", "payments", "payment",
    )

    /** Every curated entry, grouped by sector. Order is documentation only. */
    val entries: List<MerchantEntry> = listOf(
        // Food delivery and restaurants.
        MerchantEntry("swiggy", "Food"),
        MerchantEntry("zomato", "Food"),
        MerchantEntry("eatsure", "Food"),
        MerchantEntry("dominos", "Food"),
        MerchantEntry("pizza hut", "Food"),
        MerchantEntry("mcdonalds", "Food"),
        MerchantEntry("kfc", "Food"),
        MerchantEntry("burger king", "Food"),
        MerchantEntry("subway", "Food"),
        MerchantEntry("haldirams", "Food"),
        MerchantEntry("faasos", "Food"),
        MerchantEntry("behrouz biryani", "Food"),
        MerchantEntry("barbeque nation", "Food"),
        MerchantEntry("third wave coffee", "Food", "Third Wave"),
        MerchantEntry("blue tokai", "Food", "Blue Tokai"),
        MerchantEntry("starbucks", "Food"),
        MerchantEntry("cafe coffee day", "Food", "CCD"),
        MerchantEntry("chaayos", "Food"),

        // Groceries, quick commerce and supermarkets.
        MerchantEntry("blinkit", "Groceries"),
        MerchantEntry("zepto", "Groceries"),
        MerchantEntry("instamart", "Groceries"),
        MerchantEntry("bigbasket", "Groceries"),
        MerchantEntry("big basket", "Groceries", "BigBasket"),
        MerchantEntry("dmart", "Groceries"),
        MerchantEntry("d mart", "Groceries", "DMart"),
        MerchantEntry("jiomart", "Groceries"),
        MerchantEntry("jio mart", "Groceries", "JioMart"),
        MerchantEntry("natures basket", "Groceries", "Nature's Basket"),
        MerchantEntry("reliance smart", "Groceries", "Reliance"),
        MerchantEntry("reliance fresh", "Groceries", "Reliance"),
        MerchantEntry("licious", "Groceries"),
        MerchantEntry("country delight", "Groceries"),
        MerchantEntry("amazon fresh", "Groceries", "Amazon"),

        // Cabs, transit, fuel and parking.
        MerchantEntry("uber", "Transport"),
        MerchantEntry("ola", "Transport"),
        MerchantEntry("rapido", "Transport"),
        MerchantEntry("namma yatri", "Transport", "Namma Yatri"),
        MerchantEntry("blusmart", "Transport"),
        MerchantEntry("metro", "Transport"),
        MerchantEntry("indian oil", "Transport", "Indian Oil"),
        MerchantEntry("hpcl", "Transport"),
        MerchantEntry("bpcl", "Transport"),
        MerchantEntry("shell", "Transport"),
        MerchantEntry("fastag", "Transport", "FASTag"),
        MerchantEntry("park plus", "Transport", "Park+"),
        MerchantEntry("ather", "Transport"),

        // Flights, trains, stays and trip booking.
        MerchantEntry("indigo", "Travel"),
        MerchantEntry("air india", "Travel", "Air India"),
        MerchantEntry("vistara", "Travel"),
        MerchantEntry("akasa air", "Travel", "Akasa"),
        MerchantEntry("spicejet", "Travel"),
        MerchantEntry("makemytrip", "Travel"),
        MerchantEntry("goibibo", "Travel"),
        MerchantEntry("cleartrip", "Travel"),
        MerchantEntry("irctc", "Travel"),
        MerchantEntry("yatra", "Travel"),
        MerchantEntry("oyo", "Travel"),
        MerchantEntry("airbnb", "Travel"),
        MerchantEntry("redbus", "Travel"),
        MerchantEntry("ixigo", "Travel"),
        MerchantEntry("booking com", "Travel", "Booking.com"),

        // Streaming, software and memberships.
        MerchantEntry("netflix", "Subscriptions"),
        MerchantEntry("spotify", "Subscriptions"),
        MerchantEntry("amazon prime", "Subscriptions", "Prime"),
        MerchantEntry("prime video", "Subscriptions", "Prime Video"),
        MerchantEntry("hotstar", "Subscriptions"),
        MerchantEntry("disney hotstar", "Subscriptions", "Hotstar"),
        MerchantEntry("jio cinema", "Subscriptions", "JioCinema"),
        MerchantEntry("sonyliv", "Subscriptions"),
        MerchantEntry("zee5", "Subscriptions"),
        MerchantEntry("youtube premium", "Subscriptions", "YouTube"),
        MerchantEntry("apple", "Subscriptions"),
        MerchantEntry("icloud", "Subscriptions"),
        MerchantEntry("google one", "Subscriptions", "Google One"),
        MerchantEntry("chatgpt", "Subscriptions"),
        MerchantEntry("openai", "Subscriptions"),
        MerchantEntry("claude", "Subscriptions"),
        MerchantEntry("cult fit", "Subscriptions", "Cult"),

        // Telecom, broadband, power, gas and DTH.
        MerchantEntry("airtel", "Bills"),
        MerchantEntry("jio", "Bills"),
        MerchantEntry("vi", "Bills"),
        MerchantEntry("vodafone idea", "Bills", "Vodafone"),
        MerchantEntry("bsnl", "Bills"),
        MerchantEntry("act fibernet", "Bills", "ACT"),
        MerchantEntry("bescom", "Bills"),
        MerchantEntry("tata power", "Bills"),
        MerchantEntry("adani electricity", "Bills", "Adani"),
        MerchantEntry("bses", "Bills"),
        MerchantEntry("indane", "Bills"),
        MerchantEntry("hp gas", "Bills"),
        MerchantEntry("bharat gas", "Bills"),
        MerchantEntry("tata play", "Bills"),
        MerchantEntry("dish tv", "Bills"),
        MerchantEntry("d2h", "Bills"),
        MerchantEntry("mahanagar gas", "Bills", "Mahanagar Gas"),

        // Pharmacies, diagnostics and hospitals.
        MerchantEntry("apollo pharmacy", "Health", "Apollo"),
        MerchantEntry("apollo hospital", "Health", "Apollo"),
        MerchantEntry("pharmeasy", "Health"),
        MerchantEntry("1mg", "Health"),
        MerchantEntry("netmeds", "Health"),
        MerchantEntry("practo", "Health"),
        MerchantEntry("medplus", "Health"),
        MerchantEntry("thyrocare", "Health"),
        MerchantEntry("lal pathlabs", "Health", "Lal Path"),
        MerchantEntry("max hospital", "Health", "Max"),
        MerchantEntry("fortis", "Health"),

        // Marketplaces, fashion, electronics and retail.
        MerchantEntry("amazon", "Shopping"),
        MerchantEntry("amazon pay", "Shopping"),
        MerchantEntry("flipkart", "Shopping"),
        MerchantEntry("myntra", "Shopping"),
        MerchantEntry("ajio", "Shopping"),
        MerchantEntry("nykaa", "Shopping"),
        MerchantEntry("meesho", "Shopping"),
        MerchantEntry("tata cliq", "Shopping"),
        MerchantEntry("croma", "Shopping"),
        MerchantEntry("reliance digital", "Shopping", "Reliance"),
        MerchantEntry("decathlon", "Shopping"),
        MerchantEntry("ikea", "Shopping"),
        MerchantEntry("zara", "Shopping"),
        MerchantEntry("h m", "Shopping"),
        MerchantEntry("uniqlo", "Shopping"),
        MerchantEntry("snapdeal", "Shopping"),
        MerchantEntry("firstcry", "Shopping"),
        MerchantEntry("lenskart", "Shopping"),
        MerchantEntry("pepperfry", "Shopping"),
        MerchantEntry("shoppers stop", "Shopping"),
        MerchantEntry("lifestyle", "Shopping"),
        MerchantEntry("westside", "Shopping"),
        MerchantEntry("titan", "Shopping"),
        MerchantEntry("tanishq", "Shopping"),

        // Banks, cards, brokers and payment apps: no dedicated category exists
        // in Money.CATEGORIES, so they resolve to Other.
        MerchantEntry("hdfc bank", "Other", "HDFC"),
        MerchantEntry("icici bank", "Other", "ICICI"),
        MerchantEntry("sbi", "Other"),
        MerchantEntry("state bank", "Other", "SBI"),
        MerchantEntry("axis bank", "Other", "Axis"),
        MerchantEntry("kotak mahindra bank", "Other", "Kotak"),
        MerchantEntry("yes bank", "Other", "Yes"),
        MerchantEntry("idfc first bank", "Other", "IDFC"),
        MerchantEntry("punjab national bank", "Other", "PNB"),
        MerchantEntry("bank of baroda", "Other", "BoB"),
        MerchantEntry("indusind bank", "Other", "IndusInd"),
        MerchantEntry("federal bank", "Other", "Federal"),
        MerchantEntry("rbl bank", "Other", "RBL"),
        MerchantEntry("american express", "Other", "Amex"),
        MerchantEntry("zerodha", "Other"),
        MerchantEntry("groww", "Other"),
        MerchantEntry("paytm", "Other"),
        MerchantEntry("phonepe", "Other"),
        MerchantEntry("google pay", "Other", "GPay"),
    )

    /** A key pre-split into tokens for whole-word contains matching. */
    private class Compiled(val entry: MerchantEntry, val tokens: List<String>)

    private val byKey: Map<String, MerchantEntry> = entries.associateBy { it.key }

    private val ordered: List<Compiled> = entries
        .map { Compiled(it, it.key.split(' ')) }
        .sortedWith(
            compareByDescending<Compiled> { it.tokens.size }
                .thenByDescending { it.entry.key.length }
                .thenBy { it.entry.key },
        )

    /**
     * Stable comparison form: lowercase ASCII tokens, apostrophes removed,
     * punctuation flattened to spaces, trailing noise tokens dropped as
     * described in the class documentation.
     */
    fun normalize(raw: String): String {
        val cleaned = raw.lowercase(Locale.ROOT)
            .replace("'", "")
            .replace("\u2019", "")
            .replace(NON_ALNUM, " ")
            .trim()
        if (cleaned.isEmpty()) return ""
        val tokens = cleaned.split(' ').filter { it.isNotEmpty() }.toMutableList()
        while (tokens.size > 1) {
            if (tokens.last() !in SUFFIX_TOKENS) break
            tokens.removeAt(tokens.size - 1)
        }
        return tokens.joinToString(" ")
    }

    /** Exact match first, then the longest whole-word match; `null` when unknown. */
    fun lookup(raw: String): MerchantEntry? {
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return null
        byKey[normalized]?.let { return it }
        val inputTokens = normalized.split(' ')
        for (candidate in ordered) {
            val key = candidate.tokens
            if (key.size > inputTokens.size) continue
            for (start in 0..(inputTokens.size - key.size)) {
                if (inputTokens.subList(start, start + key.size) == key) return candidate.entry
            }
        }
        return null
    }

    /** Convenience for callers that only need the tint category. */
    fun categoryFor(raw: String): String? = lookup(raw)?.category
}
