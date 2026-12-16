package com.autoexpensetracker.parser

import com.autoexpensetracker.data.Category
import com.autoexpensetracker.util.PersonDetector

/**
 * Lightweight keyword-based auto-categorization. Runs against the extracted
 * merchant name first (more reliable), falling back to the raw message text.
 * Deliberately simple (no ML/network call) to stay consistent with the
 * project's "lightweight, on-device, explainable" design goals — see
 * REQUIREMENTS.md ยง2.2.
 *
 * This is a starting keyword set, not exhaustive. Users can always override
 * the auto-assigned category by hand in the UI (see MainActivity's
 * TransactionDetailSheet), and manual overrides always take priority — this
 * function is only ever called at insert time for a fresh, uncategorized row.
 */
object Categorizer {

    // ORDER MATTERS: the first category whose keyword appears wins. The generic shopping words
    // ("store", "shop", "mall", "retail") are the weakest signal, so SHOPPING comes last among
    // the keyword categories: "Sharma Medical Store" is Health and "General Store" is Groceries,
    // not Shopping. ENTERTAINMENT is checked before BILLS so "YouTube Premium" and "JioCinema"
    // are not taken for a phone bill.
    private val rules: List<Pair<Category, List<String>>> = listOf(
        Category.FOOD to listOf(
            "swiggy", "zomato", "uber eats", "restaurant", "cafe", "food", "pizza", "burger",
            "dominos", "mcdonald", "kfc", "starbucks", "eatery", "dine", "foodpanda", "eatsure", "faasos",
            "behrouz", "chaayos", "haldiram", "barista", "subway", "wow momo", "momo", "biryani", "dhaba",
            "tiffin", "canteen", "mess", "juice", "ice cream", "icecream", "snack", "bakery", "sweets", "mithai",
            "chai", "tea", "coffee", "paan", "kitchen", "dosa", "thali", "samosa", "kulfi", "lassi",
            "bhojan", "bhojnalaya", "chinese", "fast food"
        ),
        Category.GROCERIES to listOf(
            "bigbasket", "grofers", "blinkit", "zepto", "dmart", "grocery", "groceries",
            "supermarket", "reliance fresh", "more supermarket", "instamart", "jiomart", "kirana",
            "general store", "provision", "vegetable", "sabzi", "sabji", "fruit", "milk", "dairy", "amul",
            "mother dairy", "country delight", "milkbasket", "licious", "freshtohome", "nature's basket",
            "star bazaar", "spencer", "easyday", "ration shop", "bazaar", "bazar", "sabzi mandi"
        ),
        Category.ENTERTAINMENT to listOf(
            "netflix", "prime video", "amazon prime", "hotstar", "spotify", "bookmyshow", "book my show",
            "pvr", "inox", "cinema", "movie", "gaana", "youtube premium", "youtube", "sonyliv", "sony liv",
            "zee5", "jiocinema", "wynk", "apple music", "google play", "playstation", "xbox",
            "gaming", "concert", "arcade", "paytm insider"
        ),
        Category.TRAVEL to listOf(
            "uber", "ola", "rapido", "namma yatri", "nammayatri", "blusmart", "blu smart", "meru", "yulu",
            "irctc", "railway", "airlines", "indigo", "spicejet", "air india", "vistara", "akasa", "airasia",
            "makemytrip", "goibibo", "ixigo", "cleartrip", "yatra", "easemytrip", "redbus", "abhibus",
            "flight", "cab", "taxi", "rickshaw", "auto", "metro rail", "metro card", "dmrc", "bmtc", "ksrtc", "msrtc",
            "petrol", "diesel", "fuel", "indian oil", "iocl", "bharat petroleum", "bpcl", "hpcl", "nayara",
            "parking", "toll", "fastag", "highway"
        ),
        Category.HEALTH to listOf(
            "pharmacy", "apollo", "hospital", "clinic", "medplus", "netmeds", "pharmeasy", "1mg",
            "diagnostic", "medical", "medicine", "chemist", "doctor", "dental", "dentist", "optical",
            "pathology", "thyrocare", "lal path", "practo", "physio", "wellness", "healthkart", "cult.fit",
            "cultfit", "fitness", "gym", "yoga", "nursing home", "healthcare", "health care"
        ),
        Category.BILLS to listOf(
            "electricity", "recharge", "broadband", "wifi", "postpaid",
            "prepaid", "gas bill", "water bill", "bill payment", "airtel",
            "jio", "jiofiber", "vodafone", "vi ", "bsnl", "tata sky", "tatasky", "dish tv", "d2h",
            "hathway", "act fibernet", "tata power", "adani electricity", "bescom", "msedcl", "bses",
            "torrent power", "mahanagar gas", "indane", "bharat gas", "hp gas", "lpg", "cylinder",
            "municipal", "property tax", "maintenance", "rent", "insurance", "policybazaar", "lic",
            "emi", "loan", "cred"
        ),
        Category.SHOPPING to listOf(
            "amazon", "flipkart", "myntra", "ajio", "nykaa", "meesho", "croma", "reliance digital",
            "lenskart", "firstcry", "tata cliq", "snapdeal", "shopsy", "bewakoof", "zudio", "westside",
            "pantaloons", "decathlon", "ikea", "pepperfry", "urban ladder", "clothing", "garment",
            "fashion", "boutique", "footwear", "shoes", "jewel", "electronics", "stationery", "gift",
            "toys", "furniture", "hardware", "bookstore",
            "mall", "store", "shop", "retail"
        ),
        // Only explicit movement-of-money wording. This used to be "upi",
        // "sent to" and "received from", which appear in nearly every UPI and
        // bank message, so any payment to a merchant the keyword lists above
        // did not know became a "Transfer" - and one large payment then swamped
        // the month's totals and budgets. An unrecognised payment is now
        // Category.OTHER (uncategorised), which the user can change by hand,
        // rather than a confident wrong label. A payment to what looks like a
        // PERSON is the one exception (see PersonDetector): that is a transfer.
        Category.TRANSFER to listOf(
            "transfer", "neft", "imps", "rtgs", "own account"
        )
    )

    /**
     * Keywords of four characters or fewer must match a WHOLE word. As plain
     * substrings they fired inside ordinary names: "vi " in "Ravi Kumar"
     * (Bills), "dine" in "Dinesh" (Food), "ola" in "Coca-Cola" (Travel),
     * "mall" in "Small". Longer keywords stay substring matches, so
     * "restaurant" still finds "Restaurants Pvt Ltd".
     */
    private fun matches(text: String, keyword: String): Boolean {
        val k = keyword.trim()
        if (k.length > MAX_WHOLE_WORD_LENGTH) return text.contains(keyword)
        var from = 0
        while (true) {
            val i = text.indexOf(k, from)
            if (i < 0) return false
            val before = if (i == 0) ' ' else text[i - 1]
            val afterIndex = i + k.length
            val after = if (afterIndex >= text.length) ' ' else text[afterIndex]
            if (!before.isLetterOrDigit() && !after.isLetterOrDigit()) return true
            from = i + 1
        }
    }

    private const val MAX_WHOLE_WORD_LENGTH = 4

    // Paying a credit card bill moves money to your own card; the purchases on that card are
    // the spending. Counting both would count it twice, and a Bills budget would absorb it.
    private val CARD_BILL_TEXT = listOf("credit card bill", "credit card payment", "creditcard bill", "card bill payment", "cc bill")
    private val CARD_BILLER_NAME = listOf("credit card", "creditcard", "sbi card", "sbicard")

    internal fun isCardBillPayment(merchantLower: String, textLower: String): Boolean =
        CARD_BILLER_NAME.any { merchantLower.contains(it) } ||
            CARD_BILL_TEXT.any { merchantLower.contains(it) || textLower.contains(it) }

    fun categorize(merchant: String?, rawText: String): Category {
        val merchantLower = merchant?.lowercase().orEmpty()
        val textLower = rawText.lowercase()

        if (isCardBillPayment(merchantLower, textLower)) return Category.TRANSFER

        // Check merchant name first — more reliable signal than the full message.
        for ((category, keywords) in rules) {
            if (keywords.any { matches(merchantLower, it) }) return category
        }
        // No keyword fits. A payment to what looks like a PERSON ("Ravi Kumar", or a phone
        // number used as a UPI ID) is a transfer to a person rather than an unknown merchant.
        if (PersonDetector.looksLikePerson(merchant)) return Category.TRANSFER
        // Fall back to scanning the full message text.
        for ((category, keywords) in rules) {
            if (keywords.any { matches(textLower, it) }) return category
        }
        return Category.OTHER
    }
}