package io.kharcha.logic

/**
 * Hardware-BACK precedence for the dialogs owned by ProfileSettingsSections.
 *
 * Every dialog in that component is a React Native `Modal`, and on Android a
 * Modal window handles BACK itself via `onRequestClose`, so this order only
 * matters for the JS `BackHandler` fallback (and for any future non-Modal
 * overlay). It is still the single source of truth so the two paths cannot
 * drift apart.
 *
 * Top-most first. Keys follow the dialogs' visual stacking: a confirm opened
 * from a sheet sits above it, and sheets stack in render order (later sibling
 * mounts on top).
 *
 * Port of `src/utils/dialogDismissOrder.ts`. Documented structural collapse:
 * JS `DismissState extends OpenDialogs` (flat spread), here [DismissState]
 * composes an [OpenDialogs] plus the busy flags; [dialogDismissDecision]
 * reads the composed dialog set.
 */
enum class DialogKey {
    ConfirmRestore,
    ConfirmWipe,
    AboutSheet,
    RestoreSheet,
    ExportSheet,
    Licenses,
    PrivacyPolicy,
    ConfirmSmsDisclosure;

    /** JS `open[key] === true` (absent/`undefined`/`false` are all closed). */
    internal fun isOpen(open: OpenDialogs): Boolean = when (this) {
        ConfirmRestore -> open.confirmRestore
        ConfirmWipe -> open.confirmWipe
        AboutSheet -> open.aboutSheet
        RestoreSheet -> open.restoreSheet
        ExportSheet -> open.exportSheet
        Licenses -> open.licenses
        PrivacyPolicy -> open.privacyPolicy
        ConfirmSmsDisclosure -> open.confirmSmsDisclosure
    } == true
}

data class OpenDialogs(
    val aboutSheet: Boolean? = null,
    val restoreSheet: Boolean? = null,
    val exportSheet: Boolean? = null,
    val confirmRestore: Boolean? = null,
    val confirmWipe: Boolean? = null,
    val licenses: Boolean? = null,
    val privacyPolicy: Boolean? = null,
    val confirmSmsDisclosure: Boolean? = null,
)

data class DismissState(
    val dialogs: OpenDialogs = OpenDialogs(),
    val restoring: Boolean = false,
    val wiping: Boolean = false,
    val csvBusy: Boolean = false,
    val biometricBusy: Boolean = false,
)

sealed interface DismissDecision {
    data object Consume : DismissDecision
    data class Dismiss(val dialog: DialogKey) : DismissDecision
    data object PassThrough : DismissDecision
}

// Confirms are hoisted above the sheets that spawn them because that is the
// only nesting that co-occurs. A new dialog that can open on top of a sheet
// which did not spawn it needs its pair added to the test matrix first.
private val TOP_FIRST: List<DialogKey> = listOf(
    DialogKey.ConfirmRestore,
    DialogKey.ConfirmWipe,
    DialogKey.AboutSheet,
    DialogKey.RestoreSheet,
    DialogKey.ExportSheet,
    DialogKey.Licenses,
    DialogKey.PrivacyPolicy,
    DialogKey.ConfirmSmsDisclosure,
)

fun topDialog(open: OpenDialogs): DialogKey? = TOP_FIRST.firstOrNull { it.isOpen(open) }

fun dialogDismissDecision(state: DismissState): DismissDecision {
    if (state.restoring || state.wiping || state.csvBusy || state.biometricBusy) {
        return DismissDecision.Consume
    }
    val dialog = topDialog(state.dialogs)
    return if (dialog != null) DismissDecision.Dismiss(dialog) else DismissDecision.PassThrough
}
