//! UPI/bank payment parsing from notification/SMS text. Rule-based, no AI.
//! Port of `lib/core/upi_parser.dart` (`parseUpiNotification`, `_cleanMerchant`,
//! `encodeInboxLine`). Covers UPI apps, bank apps, and messaging apps
//! (amount + payment keyword).
//!
//! Regex notes: every pattern is verbatim from the Dart source wrapped in
//! `(?i:...)`, with mechanical `\d`→`[0-9]` / `\s`→`[ \t\n\x0B\f\r]`
//! (see `non_transaction.rs` for why).

use std::sync::LazyLock;

use fancy_regex::{Captures, Regex};

use crate::money::parse_amount_paise;
use crate::non_transaction::{is_non_transaction, ASCII_CI};

/// Hard input cap — the parser's own guard, so DIRECT callers (not just
/// `engine::parse`) can't regex-paste megabytes. Real SMS/notifications are
/// <2 KB; anything past 16 KB is a paste-attack or a corrupt read. (Audit #4:
/// the cap previously lived only in engine.rs; `parse_upi_notification` is
/// `pub` and callable on its own.)
pub const MAX_INPUT_BYTES: usize = 16 * 1024;

/// A UPI/bank payment parsed from a notification's text.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ParsedPayment {
    /// Integer paise (Dart stores a 2dp double; same value, exact).
    pub amount_paise: i64,
    pub merchant: String,
    /// True when money came IN (received/credited). False for spending.
    pub is_income: bool,
    pub upi_ref: Option<String>,
    /// True bank balance extracted from the message, paise.
    pub balance_paise: Option<i64>,
    pub account_mask: Option<String>,
    pub bank_name: Option<String>,
    pub needs_review: bool,
    pub payment_method: Option<String>,
    pub note: Option<String>,
}

macro_rules! static_re {
    ($name:ident, $pat:expr) => {
        static $name: LazyLock<Regex> =
            LazyLock::new(|| Regex::new(&format!("{ASCII_CI}{})", $pat)).expect("static pattern"));
    };
}

// ponytail: one static per pattern (compiled once, shared). A single combined
// pass if profiling ever says parse is hot — it is per-message, it won't be.
static_re!(AMOUNT_RE, r"(?:₹|Rs\.?|INR)[ \t\n\x0B\f\r]*([0-9,]+(?:\.[0-9]{1,2})?)");
static_re!(
    AMOUNT_TRAILING_RE,
    r"([0-9,]+(?:\.[0-9]{1,2})?)[ \t\n\x0B\f\r]*(?:₹|Rs\.?|INR)"
);
static_re!(
    CONTEXTUAL_AMOUNT_RE,
    r"(?:debited (?:by|for)|credited (?:with|by)|spent|paid|amount of|txn of|transfer of)[ \t\n\x0B\f\r]+(?:INR|Rs\.?|₹)?[ \t\n\x0B\f\r]*([0-9,]+(?:\.[0-9]{1,2})?)"
);
static_re!(
    SPEND_RE,
    r"\b(?:debited|paid|transferred|sent|spent|payment|txn|transaction|purchase|withdrawn|drawn|charged|deducted)\b"
);
static_re!(
    RECEIVE_RE,
    // Premortem: ATM/failed-txn reversals ("Rs 5000 reversed to your account")
    // are real money-in that Dart drops (no revers* verb). Deliberate
    // improvement — Kotlin's refund regex already treats them as income.
    r"\b(?:received|credited|added to your|added in your|added to|refund|refunded|reversed|reversal|cashback|paid you|sent you|(?:sent|paid|transferred|given|credited).{0,20}to you|deposited|credited with|money received|inward)\b"
);
static_re!(
    BANK_NARRATION_RE,
    r"UPI\/(?:(?:DR|CR|P2A|P2M|P2P|REV)\/)?([0-9]+)\/([A-Za-z0-9][A-Za-z0-9 &\-_]{0,60}?)(?=[ \t\n\x0B\f\r]*\.[ \t\n\x0B\f\r]+|[ \t\n\x0B\f\r]*\.$|[ \t\n\x0B\f\r]+(?:Avl|Available|Bal|Balance|Limit|Ref|UPI)|\/|$)"
);
static_re!(
    INCOME_CREDITED_BY_RE,
    r"credited[ \t\n\x0B\f\r]+(?:by|with)[ \t\n\x0B\f\r]+(?!(?:rs\.?|inr|₹|you|your|upi|ref|bank)\b)([A-Za-z0-9_][A-Za-z0-9 &.\-_@]{1,60}?)(?=[ \t\n\x0B\f\r]+(?:to|into|in|via|using|on|for)|[ \t\n\x0B\f\r]*\.?$|\(|Ref|UPI|Bal)"
);
static_re!(
    WALLET_MERCHANT_RE,
    r"(?:to|in|into|in)[ \t\n\x0B\f\r]+(?:your[ \t\n\x0B\f\r]+)?([A-Za-z0-9][A-Za-z0-9 &.\-]{1,30}?)[ \t\n\x0B\f\r]+wallet(?=[ \t\n\x0B\f\r]*\.|$)"
);
static_re!(
    GPAY_MERCHANT_RE,
    r"·[ \t\n\x0B\f\r]*([A-Za-z0-9][A-Za-z0-9 &.\-]{1,60}?)(?=[ \t\n\x0B\f\r]*·|[ \t\n\x0B\f\r]+UPI|[ \t\n\x0B\f\r]+Ref|$)"
);
// Deliberate improvement over Dart (owner-approved, 2026-09-16 research):
// Dart blocks ALL digit-start merchants (`\d` in the lookahead + `\d+` in
// GENERIC_NAME_RE), so numeric payees (UPI Number / mobile@handle — the most
// common P2P format) land on Unknown. Here 8–10 digit names are kept;
// 1–7 digit fragments and 11+ digit account/refs stay blocked.
static_re!(
    RECIPIENT_MERCHANT_RE,
    concat!(
        r"(?:spent on .*? at|(?:paid|payment|transferred|sent)[ \t\n\x0B\f\r]+(?:(?:₹|rs\.?|inr)[ \t\n\x0B\f\r]*[0-9,.]+[ \t\n\x0B\f\r]+)?(?:to|at|on)|paid to|transferred to|sent to|payment to|sent .{0,12}to|done at|\bto\b|\bat\b)[ \t\n\x0B\f\r]+",
        r"(?!(?:you|your|rs\.?|inr|₹)\b)(?![0-9]{1,7}\b|[0-9]{11,}\b(?!@))([+A-Za-z0-9_][A-Za-z0-9 &.\-_@]{1,60}?)(?=,|\.|$|:|[ \t\n\x0B\f\r]+(?:of[ \t\n\x0B\f\r]*(?:₹|Rs\.?|INR|[0-9])|upi|ref|utr|trans|txn|bal|balance|on[ \t\n\x0B\f\r]+[0-9]|on[ \t\n\x0B\f\r]+[A-Za-z]|at[ \t\n\x0B\f\r]+[0-9]|money|into|via|bank|a/c|by|from|using|credited|debited|successful|is[ \t\n\x0B\f\r]+successful|was[ \t\n\x0B\f\r]+successful))",
    )
);
static_re!(
    FALLBACK_MERCHANT_RE,
    concat!(
        r"(?:from|towards|for|debited (?:at|from))[ \t\n\x0B\f\r]+",
        r"(?!(?:you|your|a/c|acct|account|rs\.?|inr|₹)\b)(?![0-9]{1,7}\b|[0-9]{11,}\b)([A-Za-z0-9_][A-Za-z0-9 &.\-_@]{1,60}?)(?=,|\.|$|:|[ \t\n\x0B\f\r]+(?:of[ \t\n\x0B\f\r]*(?:₹|Rs\.?|INR|[0-9])|upi|ref|utr|trans|txn|bal|balance|on[ \t\n\x0B\f\r]+[0-9]|on[ \t\n\x0B\f\r]+[A-Za-z]|at[ \t\n\x0B\f\r]+[0-9]|money|into|via|bank|a/c|by|from|using|credited|debited|successful|is[ \t\n\x0B\f\r]+successful|was[ \t\n\x0B\f\r]+successful))",
    )
);
static_re!(
    MANDATE_MERCHANT_RE,
    r"(?:mandate|autopay|standing instruction|nach|si|auto-debit|subscription)[ \t\n\x0B\f\r]+(?:for|towards|to)[ \t\n\x0B\f\r]+([A-Za-z0-9][A-Za-z0-9 &.\-@]{1,60}?)(?=,|\.|$|:|[ \t\n\x0B\f\r]+(?:of[ \t\n\x0B\f\r]*(?:₹|Rs\.?|INR|[0-9])|upi|ref|utr|trans|txn|bal|balance|on|via|using|successful|is|was))"
);
static DIRECT_PAYEE_RE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r"(?i:(?:transferred|sent|paid)[ \t\n\x0B\f\r]+(?:(?:₹|rs\.?|inr)[ \t\n\x0B\f\r]*[0-9,.]+[ \t\n\x0B\f\r]+|[0-9,.]+[ \t\n\x0B\f\r]*(?:₹|rs\.?|inr)[ \t\n\x0B\f\r]+))",
        r"(?!(?i:(?:from|using|via|on|at|to|through|for|is|was|by|your|a/c|acct|account|rs\.?|inr|₹|instantly|successfully))\b)",
        r"([A-Z][A-Za-z0-9 &.\-@]{1,40}?)",
        r"(?=[ \t\n\x0B\f\r]+(?i:(?:via|using|on|Ref|UPI|UTR|is|was|successful|successfully))|[ \t\n\x0B\f\r]*[.,:]|$)"
    )).unwrap()
});
static_re!(
    ATM_WITHDRAWAL_RE,
    r"\b(?:atm[ \t\n\x0B\f\r]*(?:wdl|withdrawal|cash|txn)|cash[ \t\n\x0B\f\r]*withdrawal|withdrawn[ \t\n\x0B\f\r]*(?:from|at)[ \t\n\x0B\f\r]*atm|cash[ \t\n\x0B\f\r]*dispensed|nfs[ \t\n\x0B\f\r]*(?:\/|atm)|e-atm)\b"
);
static_re!(
    UPI_REF_RE,
    r"(?:upi[ \t\n\x0B\f\r]*ref(?:erence)?(?:[ \t\n\x0B\f\r]*no)?|\bupi\b|utr(?:[ \t\n\x0B\f\r]*no)?|rrn|ref(?:erence)?[ \t\n\x0B\f\r]*(?:id|no)?|trans(?:action)?[ \t\n\x0B\f\r]*id|txn[ \t\n\x0B\f\r]*id)[ \t\n\x0B\f\r]*[:#-]?[ \t\n\x0B\f\r]*([A-Za-z0-9]{8,22})"
);
static_re!(UPI_REF_BARE_RE, r"\b([0-9]{12})\b");
static_re!(
    INFO_MERCHANT_RE,
    r"Info[:\-][ \t\n\x0B\f\r]*(?:UPI\/(?:DR|CR|P2A|P2M|P2P|REV)\/[0-9]+\/|UPI\/[0-9]+\/)?([A-Za-z0-9][A-Za-z0-9 &.\-@]{1,60}?)(?=[ \t\n\x0B\f\r]*\.|[ \t\n\x0B\f\r]+(?:Avl|Available|Bal|Balance|Limit|Ref|UPI|Call)|$)"
);
static_re!(
    INCOME_MID_SENDER_RE,
    r"credited[ \t\n\x0B\f\r]+(?:by|with)[ \t\n\x0B\f\r]+(?:(?:₹|rs\.?|inr)[ \t\n\x0B\f\r]*[0-9,.]+[ \t\n\x0B\f\r]+)?(?:on[ \t\n\x0B\f\r]+[^ \t\n\x0B\f\r]+[ \t\n\x0B\f\r]+)?by[ \t\n\x0B\f\r]+([A-Za-z0-9][A-Za-z0-9 &.\-]{1,60}?)(?=[ \t\n\x0B\f\r]*\(|[ \t\n\x0B\f\r]+(?:Ref|UPI|Bal|Available)|$)"
);
static_re!(
    ACCOUNT_MASK_RE,
    concat!(
        r"(?:a/c|acct|account|card|credit card|debit card|bank)",
        r"(?:[ \t\n\x0B\f\r]*no\.?|[ \t\n\x0B\f\r]*number)?",
        r"(?:[ \t\n\x0B\f\r]*ending[ \t\n\x0B\f\r]*(?:in|with))?",
        r"[ \t\n\x0B\f\r]*(?:x|X|\*|•|●|-)*[ \t\n\x0B\f\r]*([0-9]{3,18})\b"
    )
);
static_re!(
    CARD_MASK_RE,
    r"(?:credit card|rupay card|rupay cc|rupay|credit line|credit line on upi)[ \t\n\x0B\f\r]+(?:a/c[ \t\n\x0B\f\r]+)?(?:ending[ \t\n\x0B\f\r]+)?(?:[xX*•●\-]*)([0-9]{3,6})\b"
);
static_re!(BULLET_MASK_RE, r"[•●]{2,}[ \t\n\x0B\f\r]*([0-9]{3,6})\b");
static_re!(
    BANK_NAME_RE,
    r"\b(SBI|HDFC|ICICI|Axis|Kotak|PNB|BOB|IDFC|IndusInd|Yes Bank|Canara|Union Bank|Indian Bank|State Bank of India|Bank of Baroda|Paytm Payments Bank|Airtel Payments Bank|Jio Payments Bank|Federal Bank|South Indian Bank|Bank of India|IDBI|RBL|UCO|Indian Overseas|Karnataka Bank|Karur Vysya|AU Small Finance|Citi|HSBC|Standard Chartered|DBS)\b"
);
static_re!(
    BALANCE_PREFIX_RE,
    r"\b(?:bal|balance|avl[ \t\n\x0B\f\r]*(?:bal|balance|lmt|limit)|available[ \t\n\x0B\f\r]*(?:bal|balance|limit)|avail[ \t\n\x0B\f\r]*lmt|clr[ \t\n\x0B\f\r]*bal|net[ \t\n\x0B\f\r]*bal|limit|credit[ \t\n\x0B\f\r]*limit)[ \t\n\x0B\f\r:=-]*$"
);
static_re!(
    ACCOUNT_PREFIX_RE,
    r"(?:a/c|acct|account|card)(?:[ \t\n\x0B\f\r]*no\.?|[ \t\n\x0B\f\r]*number)?(?:[ \t\n\x0B\f\r]*ending[ \t\n\x0B\f\r]*(?:in|with)?)?[ \t\n\x0B\f\r]*(?:x|X|\*)*[ \t\n\x0B\f\r]*$"
);
static_re!(
    BAL_RE,
    r"(?:bal|balance|avl[ \t\n\x0B\f\r]*(?:bal|balance|lmt|limit)|available[ \t\n\x0B\f\r]*(?:bal|balance|limit)|curr[ \t\n\x0B\f\r]*bal|ledger[ \t\n\x0B\f\r]*bal|closing[ \t\n\x0B\f\r]*bal|eff[ \t\n\x0B\f\r]*avl[ \t\n\x0B\f\r]*bal|clr[ \t\n\x0B\f\r]*bal|avail[ \t\n\x0B\f\r]*lmt|avl[ \t\n\x0B\f\r]*limit|outstanding|total[ \t\n\x0B\f\r]*bal|lite[ \t\n\x0B\f\r]*bal|remaining[ \t\n\x0B\f\r]+(?:upi[ \t\n\x0B\f\r]+lite[ \t\n\x0B\f\r]+)?bal(?:ance)?|avl[ \t\n\x0B\f\r]*credit[ \t\n\x0B\f\r]*line)[^0-9]*?(?:₹|Rs\.?|INR)?[ \t\n\x0B\f\r]*([0-9,]+(?:\.[0-9]{1,2})?)"
);
static_re!(
    UPI_CIRCLE_RE,
    r"(?:by delegated user|payment made by)[ \t\n\x0B\f\r]+([A-Za-z0-9_][A-Za-z0-9 ]{1,40}?)[ \t\n\x0B\f\r]+(?:at|to)[ \t\n\x0B\f\r]+([A-Za-z0-9_][A-Za-z0-9 &.\-_@]{1,60}?)(?=[ \t\n\x0B\f\r]*(?:\.|,)|[ \t\n\x0B\f\r]+(?:on|via|Ref|UTR|Circle|at|Avail|Avl)|$)"
);
static_re!(
    CARD_UPI_MERCHANT_RE,
    r"(?:on|with)[ \t\n\x0B\f\r]+(?:credit card|rupay cc|rupay card|rupay|card|credit line)[^.\n]*?(?:via upi|using upi)[ \t\n\x0B\f\r]+(?:to|at)[ \t\n\x0B\f\r]+([+A-Za-z0-9_][A-Za-z0-9 &.\-_@]{1,60}?)(?=,|\.|$|:|[ \t\n\x0B\f\r]+(?:of|upi|ref|utr|trans|txn|bal|avail|total|on|at))"
);
static_re!(
    FOREIGN_CURRENCY_RE,
    r"\(([A-Z]{3}[ \t\n\x0B\f\r]*[0-9,]+(?:\.[0-9]{1,2})?)\)|\b(SGD|USD|EUR|GBP|AED|NPR|THB|AUD|CAD|JPY)[ \t\n\x0B\f\r]*([0-9,]+(?:\.[0-9]{1,2})?)\b"
);
static_re!(TRAILING_KEYWORD_RE, r"[ \t\n\x0B\f\r]+(?:subscription|via|using|on|through|in|UPI|Ref|UTR|Bank|A/c|Account|Pv|Pvt|Ltd|Limited|is|was|successful|successfully)$");
static_re!(TRAILING_PUNCT_RE, r"[ \t\n\x0B\f\r.,:;/\-]+$");
static_re!(
    GENERIC_NAME_RE,
    // Audit + UPI-Number research: all-digit names are rejected EXCEPT 8–10
    // digits (UPI Number / mobile payee — the most common P2P format). Shorter
    // is a fragment, longer is an account/ref.
    r"^(?:your|your a/c|your account|account|bank|upi|self|vpa|cashback|(?:[0-9]{1,7}|[0-9]{11,})|rs\.?.*|inr.*)$"
);
static_re!(
    CREDIT_TO_YOU_RE,
    r"(?:sent|paid|transferred|given|credited).{0,20}to you"
);
static_re!(
    CREDITED_TO_ACCT_RE,
    r"(?:credited|deposited|added)[ \t\n\x0B\f\r]+(?:to|in|into)[ \t\n\x0B\f\r]+(?:your[ \t\n\x0B\f\r]+)?(?:a\/c|acct|account|wallet|balance)"
);
static_re!(
    PAYMENT_RECEIVED_FROM_RE,
    r"(?:payment|amount|money|\b)[ \t\n\x0B\f\r]*received[ \t\n\x0B\f\r]+(?:(?:(?:rs\.?|inr|₹)[ \t\n\x0B\f\r]*[0-9,.]+|[0-9,.]+)[ \t\n\x0B\f\r]+)?from\b"
);
static_re!(RECEIVED_BY_RE, r"received[ \t\n\x0B\f\r]+(?:by|for|towards|at)\b");
static_re!(
    REFUND_MERCHANT_RE,
    r"refund[ \t\n\x0B\f\r]+(?:of[ \t\n\x0B\f\r]+(?:(?:₹|rs\.?|inr)[ \t\n\x0B\f\r]*[0-9,.]+[ \t\n\x0B\f\r]+)?)?from[ \t\n\x0B\f\r]+([A-Za-z0-9_][A-Za-z0-9 &.\-_@]{1,60}?)(?=,|\.|$|:|[ \t\n\x0B\f\r]+(?:upi|ref|utr|trans|txn|bal|avail|avl|processed|completed|successful|credited|paid|is|was))"
);
static_re!(
    INCOME_SENDER_RE,
    r"^([A-Za-z0-9][A-Za-z0-9 &.\-@]{1,60}?)[ \t\n\x0B\f\r]+(?:sent|paid|transferred|given|credited)"
);

fn group(caps: &Captures<'_>, i: usize) -> Option<String> {
    caps.get(i).map(|m| m.as_str().to_string())
}

/// Engine hiccups fail closed to None (not-a-payment); static patterns are
/// covered by the parity suite, so a live Err means pathological input.
fn is_match(re: &Regex, text: &str) -> bool {
    re.is_match(text).unwrap_or(false)
}
fn captures<'a>(re: &Regex, text: &'a str) -> Option<Captures<'a>> {
    re.captures(text).unwrap_or(None)
}
fn find_all<'a>(re: &Regex, text: &'a str) -> Vec<fancy_regex::Match<'a>> {
    re.find_iter(text).filter_map(|r| r.ok()).collect()
}
fn replace_all(re: &Regex, text: &str, rep: &str) -> String {
    re.replace_all(text, rep).into_owned()
}

/// Byte-slicing with a total guard. Match offsets into multibyte text can
/// land on non-char-boundaries (Unicode `\b` handling) — `s[..i]` would
/// panic across FFI. Fail-open to "" (prefix checks then simply don't match).
fn prefix_of(s: &str, end: usize) -> &str {
    s.get(..end).unwrap_or("")
}
fn span_of(s: &str, from: usize, to: usize) -> &str {
    s.get(from..to).unwrap_or("")
}

fn capitalize_first(lower: &str) -> String {
    let mut chars = lower.chars();
    match chars.next() {
        None => String::new(),
        Some(c) => c.to_uppercase().collect::<String>() + chars.as_str(),
    }
}

fn normalize_mobile(s: &str) -> Option<&str> {
    let stripped = if s.len() == 13 && s.starts_with("+91") {
        &s[3..]
    } else if s.len() == 12 && s.starts_with("91") {
        &s[2..]
    } else if s.starts_with("+91") || s.starts_with("91") {
        // 10-digit starting 91 would be mis-stripped; require exact lengths
        return None;
    } else {
        s
    };
    if stripped.len() == 10
        && stripped.chars().all(|c| c.is_ascii_digit())
        && stripped.starts_with(['6', '7', '8', '9'])
    {
        Some(stripped)
    } else {
        None
    }
}

fn clean_merchant(raw: &str) -> String {
    let mut name = raw.trim().to_string();

    // 1. VPA handles, e.g. name@bank.
    // (Dart uses `^paytmqr`-style regexes; `starts_with` on the lowered user
    // is the same match with no engine — ponytail rung 3.)
    if name.contains('@') {
        let vpa_user = name.split('@').next().unwrap_or("").trim().to_string();
        let lower_user = vpa_user.to_lowercase();
        if lower_user.starts_with("paytmqr") {
            name = "Paytm Merchant".to_string();
        } else if lower_user.starts_with("bharatpe") {
            name = "BharatPe Merchant".to_string();
        } else if lower_user.starts_with("gpay") || lower_user.starts_with("googlepay") {
            name = "Google Pay Merchant".to_string();
        } else if lower_user.starts_with("phonepe") {
            name = "PhonePe Merchant".to_string();
        } else if let Some(mobile) = normalize_mobile(&vpa_user) {
            name = mobile.to_string();
        } else {
            let raw_handle = vpa_user.split(['.', '_', '-']).next().unwrap_or("");
            let cleaned = raw_handle.trim_end_matches(|c: char| c.is_ascii_digit());
            // Audit: Dart `length` is UTF-16 units, Rust `len()` is bytes —
            // non-ASCII VPAs took the wrong branch. Match Dart exactly.
            if cleaned.encode_utf16().count() >= 3 {
                name = capitalize_first(&cleaned.to_lowercase());
            } else {
                name = vpa_user;
            }
        }
    } else if let Some(mobile) = normalize_mobile(&name) {
        name = mobile.to_string();
    }

    if is_match(&TRAILING_KEYWORD_RE, &name) {
        name = replace_all(&TRAILING_KEYWORD_RE, &name, "");
    }
    if is_match(&TRAILING_PUNCT_RE, &name) {
        name = replace_all(&TRAILING_PUNCT_RE, &name, "").trim().to_string();
    } else {
        name = name.trim().to_string();
    }
    // Filter generic invalid names.
    if is_match(&GENERIC_NAME_RE, &name) {
        return "Unknown".to_string();
    }
    if !name.is_empty() && name == name.to_lowercase() {
        name = capitalize_first(&name);
    }
    if name.is_empty() {
        "Unknown".to_string()
    } else {
        name
    }
}

/// Parses `text` into a payment, or None if it isn't a payment notification
/// (spam, no amount, or no payment verb — e.g. a casual "send me ₹200" chat).
pub fn parse_upi_notification(text: &str) -> Option<ParsedPayment> {
    if text.len() > MAX_INPUT_BYTES {
        return None;
    }
    let clean = text.trim();
    if clean.is_empty() {
        return None;
    }

    // 0. Explicit rejection of non-transaction messages.
    if is_non_transaction(clean) {
        return None;
    }


    // 1. Amount extraction.
    // First non-balance-prefixed amount wins; if every amount looks like a
    // balance ("Avail Bal: Rs 45,000. ... Rs 150"), fall back to the first —
    // same as Dart's `??= allAmountMatches.firstOrNull`.
    let mut used_contextual_amount = false;
    let group1 = |re: &Regex, text: &str| captures(re, text).and_then(|c| group(&c, 1));

    let first_group_in_span = |re: &Regex, span: (usize, usize)| {
        captures(re, span_of(clean, span.0, span.1)).and_then(|c| group(&c, 1))
    };
    let mut raw: Option<String> = None;
    for m in find_all(&AMOUNT_RE, clean) {
        if !is_match(&BALANCE_PREFIX_RE, prefix_of(clean, m.start())) {
            raw = first_group_in_span(&AMOUNT_RE, (m.start(), m.end()));
            break;
        }
    }
    if raw.is_none() {
        raw = group1(&AMOUNT_RE, clean);
    }
    if raw.as_deref().is_none_or(|s: &str| s.is_empty()) {
        for m in find_all(&AMOUNT_TRAILING_RE, clean) {
            if !is_match(&BALANCE_PREFIX_RE, prefix_of(clean, m.start())) {
                raw = first_group_in_span(&AMOUNT_TRAILING_RE, (m.start(), m.end()));
                break;
            }
        }
        if raw.is_none() {
            raw = group1(&AMOUNT_TRAILING_RE, clean);
        }
    }
    if raw.as_deref().is_none_or(|s: &str| s.is_empty()) {
        raw = group1(&CONTEXTUAL_AMOUNT_RE, clean);
        if raw.as_deref().is_some_and(|s: &str| !s.is_empty()) {
            used_contextual_amount = true;
        }
    }
    let raw = raw.filter(|s| !s.is_empty())?;
    let amount_paise = parse_amount_paise(Some(&raw.replace(',', "")))?;
    if amount_paise == 0 {
        return None;
    }

    // 2. Transaction direction (income vs spend).
    let lower = clean.to_lowercase();
    let has_receive = is_match(&RECEIVE_RE, clean);
    let has_spend = is_match(&SPEND_RE, clean);

    // Neither verb → casual chat or unrelated notification.
    if !has_receive && !has_spend {
        return None;
    }

    // Disambiguation: "debited" / "paid to" / "spent" takes priority over
    // cashback/refund mentions unless explicitly incoming.
    let is_income = has_receive
        && (!has_spend
            || lower.contains("paid you")
            || lower.contains("sent you")
            || lower.contains("cashback credited")
            || lower.contains("cashback received")
            || lower.contains("cashback added")
            || is_match(&CREDIT_TO_YOU_RE, clean)
            || is_match(&CREDITED_TO_ACCT_RE, clean)
            || lower.contains("credited with")
            || lower.contains("refund")
            || is_match(&PAYMENT_RECEIVED_FROM_RE, clean)
            || (lower.contains("received")
                && !is_match(&RECEIVED_BY_RE, clean)
                && !lower.contains("debited")
                && !lower.contains("spent")
                && !lower.contains("paid to")));

    // 3. Merchant extraction.
    let mut merchant: Option<String> = None;
    let mut upi_ref: Option<String> = None;

    // UPI Circle spender attribution + merchant
    let mut spender_note: Option<String> = None;
    if clean.to_lowercase().contains("upi circle") {
        if let Some(caps) = captures(&UPI_CIRCLE_RE, clean) {
            if let Some(spender) = group(&caps, 1) {
                spender_note = Some(format!("UPI Circle: {}", spender.trim()));
            }
            if let Some(m) = group(&caps, 2) {
                let cand = clean_merchant(&m);
                if cand != "Unknown" {
                    merchant = Some(cand);
                }
            }
        }
    }

    // Bank narration first: "UPI/DR/123456789012/SWIGGY".
    if let Some(caps) = captures(&BANK_NARRATION_RE, clean) {
        upi_ref = group(&caps, 1);
        if let Some(bm) = group(&caps, 2) {
            if !bm.is_empty() {
                merchant = Some(clean_merchant(&bm));
            }
        }
    }

    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&GPAY_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    // Modern card/bank Info narration: "Info: Swiggy", "Info: UPI/123456/Zomato"
    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&INFO_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    // Mandate/Autopay merchant: "mandate for NETFLIX", "autopay towards SPOTIFY"
    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&MANDATE_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    // Refund merchant: "credited towards refund from SWIGGY", "refund from Amazon"
    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") && is_income {
        if let Some(cand) = group1(&REFUND_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    if is_income {
        if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
            if let Some(cand) = group1(&FALLBACK_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
                if cand != "Unknown" {
                    merchant = Some(cand);
                }
            }
        }
        if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
            if let Some(sender) = group1(&INCOME_SENDER_RE, clean) {
                let cand = clean_merchant(&sender);
                if cand.to_lowercase() != "you" && cand.to_lowercase() != "i" {
                    merchant = Some(cand);
                }
            }
        }
        if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
            if let Some(sender) = group1(&INCOME_CREDITED_BY_RE, clean) {
                let cand = clean_merchant(&sender);
                if cand.to_lowercase() != "you" && cand.to_lowercase() != "i" {
                    merchant = Some(cand);
                }
            }
        }
        if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
            if let Some(sender) = group1(&INCOME_MID_SENDER_RE, clean) {
                let cand = clean_merchant(&sender);
                if cand.to_lowercase() != "you" && cand.to_lowercase() != "i" {
                    merchant = Some(cand);
                }
            }
        }
    }

    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&CARD_UPI_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&RECIPIENT_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    // Direct payee without prepositions: "Transferred INR 500.00 Ramesh Kumar Ref 1234"
    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&DIRECT_PAYEE_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    // Wallet credit: "credited to your Paytm wallet" → the wallet brand, not
    // the possessive phrase. Only when no real payee resolved yet.
    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&WALLET_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
            }
        }
    }

    let mut used_fallback_merchant = false;
    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
        if let Some(cand) = group1(&FALLBACK_MERCHANT_RE, clean).map(|g| clean_merchant(&g)) {
            if cand != "Unknown" {
                merchant = Some(cand);
                used_fallback_merchant = true;
            }
        }
    }

    if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") && is_income {
        if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
            if let Some(sender) = group1(&INCOME_SENDER_RE, clean) {
                let cand = clean_merchant(&sender);
                if cand.to_lowercase() != "you" && cand.to_lowercase() != "i" {
                    merchant = Some(cand);
                }
            }
        }
        if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
            if let Some(sender) = group1(&INCOME_CREDITED_BY_RE, clean) {
                let cand = clean_merchant(&sender);
                if cand.to_lowercase() != "you" && cand.to_lowercase() != "i" {
                    merchant = Some(cand);
                }
            }
        }
        if merchant.as_deref().is_none_or(|m: &str| m == "Unknown") {
            if let Some(sender) = group1(&INCOME_MID_SENDER_RE, clean) {
                let cand = clean_merchant(&sender);
                if cand.to_lowercase() != "you" && cand.to_lowercase() != "i" {
                    merchant = Some(cand);
                }
            }
        }
    }
    let mut merchant = merchant.unwrap_or_else(|| "Unknown".to_string());
    if !is_income
        && is_match(&ATM_WITHDRAWAL_RE, clean)
        && (merchant == "Unknown" || merchant.to_lowercase().contains("atm"))
    {
        merchant = "ATM Cash Withdrawal".to_string();
    }

    // 4. UPI Ref / UTR extraction.
    if upi_ref.is_none() {
        upi_ref = group1(&UPI_REF_RE, clean);
    }
    if upi_ref.is_none() && (has_spend || has_receive) {
        for m in find_all(&UPI_REF_BARE_RE, clean) {
            let prefix = prefix_of(clean, m.start());
            if is_match(&ACCOUNT_PREFIX_RE, prefix) {
                continue;
            }
            let window_start = clean.floor_char_boundary(m.start().saturating_sub(30));
            let window_end = clean.ceil_char_boundary((m.end() + 30).min(clean.len()));
            let window = span_of(clean, window_start, window_end).to_lowercase();
            if !window.contains("ref") && !window.contains("utr") && !window.contains("upi") && !window.contains("txn") {
                continue;
            }
            upi_ref = Some(m.as_str().to_string());
            break;
        }
    }

    // 5. Balance extraction (e.g. "Avail Bal: Rs 10000").
    let balance_paise = group1(&BAL_RE, clean)
        .filter(|s| !s.is_empty())
        .and_then(|raw_bal| parse_amount_paise(Some(&raw_bal.replace(',', ""))));

    // 6. Account mask and bank name.
    let account_mask = group1(&ACCOUNT_MASK_RE, clean)
        .or_else(|| group1(&CARD_MASK_RE, clean))
        .or_else(|| group1(&BULLET_MASK_RE, clean));
    let bank_name = group1(&BANK_NAME_RE, clean);

    // 7. Forex note & payment method classification.
    let forex_note: Option<String> = if let Some(caps) = captures(&FOREIGN_CURRENCY_RE, clean) {
        group(&caps, 1).or_else(|| {
            let code = group(&caps, 2)?;
            let amt = group(&caps, 3)?;
            Some(format!("{code} {amt}"))
        })
    } else {
        None
    };

    let mut payment_method: Option<String> = None;
    let mut note: Option<String> = None;

    if let Some(sn) = spender_note {
        note = Some(sn);
        payment_method = Some("UPI_CIRCLE".to_string());
    } else if let Some(fn_str) = forex_note {
        note = Some(fn_str);
        payment_method = Some("INTERNATIONAL_UPI".to_string());
    } else if lower.contains("credit line") {
        payment_method = Some("CREDIT_LINE".to_string());
    } else if lower.contains("upi circle") {
        payment_method = Some("UPI_CIRCLE".to_string());
    } else if lower.contains("upi lite") || lower.contains("upi lite x") {
        payment_method = Some("UPI_LITE".to_string());
    } else if (lower.contains("rupay") || lower.contains("credit card") || lower.contains(" cc ") || lower.contains(" cc.") || lower.ends_with(" cc")) && lower.contains("upi") {
        payment_method = Some("RUPAY_CC".to_string());
    } else if lower.contains("credit card") || lower.contains("debit card") || lower.contains("rupay") {
        payment_method = Some("CARD".to_string());
    } else if lower.contains("upi") {
        payment_method = Some("UPI".to_string());
    }

    Some(ParsedPayment {
        amount_paise,
        merchant,
        is_income,
        upi_ref,
        balance_paise,
        account_mask,
        bank_name,
        needs_review: used_contextual_amount || used_fallback_merchant,
        payment_method,
        note,
    })
}

/// Encodes a raw capture line for the inbox JSONL file.
pub fn encode_inbox_line(package: &str, text: &str, seen_at: &str) -> String {
    format!(
        "{{\"package\":\"{}\",\"text\":\"{}\",\"seenAt\":\"{}\"}}",
        esc(package),
        esc(text),
        esc(seen_at)
    )
}

fn esc(s: &str) -> String {
    let mut o = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '"' => o.push_str("\\\""),
            '\\' => o.push_str("\\\\"),
            '\n' => o.push_str("\\n"),
            '\r' => o.push_str("\\r"),
            '\t' => o.push_str("\\t"),
            '\u{08}' => o.push_str("\\b"),
            '\u{0C}' => o.push_str("\\f"),
            c if (c as u32) < 0x20 => o.push_str(&format!("\\u{:04x}", c as u32)),
            c => o.push(c),
        }
    }
    o
}




