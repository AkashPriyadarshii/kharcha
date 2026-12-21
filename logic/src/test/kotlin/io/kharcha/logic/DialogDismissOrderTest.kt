package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Port of `src/utils/dialogDismissOrder.test.mjs` (7 tests, 1:1).
 *
 * Rendered order (later sibling / later open = on top):
 *   confirmSmsDisclosure, privacy, licenses, confirmWipe,
 *   confirmRestore, exportSheet, restoreSheet, aboutSheet
 * confirmRestore/confirmWipe are opened from a sheet or base screen, so they
 * always sit above whatever spawned them.
 */
class DialogDismissOrderTest {

    private val closedDialogs = OpenDialogs(
        aboutSheet = false,
        restoreSheet = false,
        exportSheet = false,
        confirmRestore = false,
        confirmWipe = false,
        licenses = false,
        privacyPolicy = false,
        confirmSmsDisclosure = false,
    )

    private val closedState = DismissState(
        dialogs = closedDialogs,
        restoring = false,
        wiping = false,
        csvBusy = false,
        biometricBusy = false,
    )

    @Test
    fun topDialogSingleOpenDialogIsTheTopOne() {
        assertEquals(DialogKey.AboutSheet, topDialog(OpenDialogs(aboutSheet = true)))
        assertEquals(DialogKey.ConfirmWipe, topDialog(OpenDialogs(confirmWipe = true)))
        assertEquals(DialogKey.Licenses, topDialog(OpenDialogs(licenses = true)))
    }

    @Test
    fun topDialogRestoreConfirmSitsAboveTheRestoreSheetThatOpenedIt() {
        assertEquals(
            DialogKey.ConfirmRestore,
            topDialog(OpenDialogs(restoreSheet = true, confirmRestore = true)),
        )
    }

    @Test
    fun topDialogLaterMountedSheetWinsOverAnEarlierSibling() {
        assertEquals(DialogKey.AboutSheet, topDialog(OpenDialogs(exportSheet = true, aboutSheet = true)))
        assertEquals(DialogKey.RestoreSheet, topDialog(OpenDialogs(exportSheet = true, restoreSheet = true)))
        assertEquals(DialogKey.Licenses, topDialog(OpenDialogs(licenses = true, privacyPolicy = true)))
    }

    @Test
    fun topDialogNothingOpenReturnsNull() {
        assertNull(topDialog(OpenDialogs()))
        assertNull(topDialog(closedDialogs))
    }

    @Test
    fun dialogDismissDecisionDismissesTheTopMostDialog() {
        assertEquals(
            DismissDecision.Dismiss(DialogKey.ConfirmRestore),
            dialogDismissDecision(
                closedState.copy(dialogs = closedDialogs.copy(restoreSheet = true, confirmRestore = true)),
            ),
        )
        assertEquals(
            DismissDecision.Dismiss(DialogKey.AboutSheet),
            dialogDismissDecision(closedState.copy(dialogs = closedDialogs.copy(aboutSheet = true))),
        )
    }

    @Test
    fun dialogDismissDecisionDestructiveCommitInFlightConsumesBack() {
        val busyStates = listOf(
            "restoring" to closedState.copy(restoring = true),
            "wiping" to closedState.copy(wiping = true),
            "csvBusy" to closedState.copy(csvBusy = true),
            "biometricBusy" to closedState.copy(biometricBusy = true),
        )
        for ((name, state) in busyStates) {
            assertEquals(
                "$name must consume back with a dialog open",
                DismissDecision.Consume,
                dialogDismissDecision(
                    state.copy(dialogs = closedDialogs.copy(restoreSheet = true, confirmRestore = true)),
                ),
            )
            assertEquals(
                "$name must consume back with no dialog open",
                DismissDecision.Consume,
                dialogDismissDecision(state),
            )
        }
    }

    @Test
    fun dialogDismissDecisionNoDialogAndNoCommitPassesThrough() {
        assertEquals(DismissDecision.PassThrough, dialogDismissDecision(closedState))
    }
}
