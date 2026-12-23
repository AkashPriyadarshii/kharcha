package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.DraftTx
import io.kharcha.logic.ParseStatementResult
import io.kharcha.logic.StatementHeaderMapping
import io.kharcha.logic.StatementPreviewEntry
import io.kharcha.logic.StatementPreviewResult
import io.kharcha.logic.StatementRow
import io.kharcha.logic.StatementVerdict
import io.kharcha.nativeapp.ui.ImportDone
import io.kharcha.nativeapp.ui.ImportStatementScreen
import io.kharcha.nativeapp.ui.ImportStatementUiState
import io.kharcha.nativeapp.ui.StatementRowFix
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Import statement visual contracts: honest idle state, preview rows with mixed verdicts,
 * the inline row fixer with a validation error, and the completed-import summary.
 * Record: gradlew.bat recordRoborazziDebug --tests "*ImportStatementScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ImportStatementScreenshotTest {

    private val originalZone: java.util.TimeZone = java.util.TimeZone.getDefault()

    @org.junit.Before
    fun pinZone() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Kolkata"))
    }

    @org.junit.After
    fun restoreZone() {
        java.util.TimeZone.setDefault(originalZone)
    }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun import_idle_light() = composeRule.captureImport("import-idle-light", dark = false, state = ImportStatementUiState())

    @Test
    fun import_preview_dark() = composeRule.captureImport(
        "import-preview-dark",
        dark = true,
        state = ImportStatementUiState(
            fileName = "hdfc-statement-nov-2025.csv",
            parsed = parsedStatement,
            fixedParsed = parsedStatement,
            preview = previewStatement,
            bankNameInput = "HDFC",
            accountMaskInput = "4821",
        ),
    )

    @Test
    fun import_fixing_row_dark() = composeRule.captureImport(
        "import-fixing-row-dark",
        dark = true,
        state = ImportStatementUiState(
            fileName = "hdfc-statement-nov-2025.csv",
            parsed = parsedStatement,
            fixedParsed = parsedStatement,
            preview = previewStatement,
            bankNameInput = "HDFC",
            accountMaskInput = "4821",
            editingRow = 3,
            fixDraft = StatementRowFix(
                rowIndex = 3,
                dateText = "31/02/2025",
                merchant = "Zomato",
                amountText = "249",
                category = "Food",
            ),
            fixError = "Enter a real date, like 01/11/2025.",
            commitError = "1 row couldn't be saved - nothing was imported.",
        ),
    )

    @Test
    fun import_done_light() = composeRule.captureImport(
        "import-done-light",
        dark = false,
        state = ImportStatementUiState(
            fileName = "hdfc-statement-nov-2025.csv",
            done = ImportDone(inserted = 12, skippedDuplicates = 3, rowErrors = 1),
        ),
    )
}

private fun dateMs(year: Int, month: Int, day: Int): Long =
    LocalDate.of(year, month, day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

private val statementHeader = StatementHeaderMapping(
    dateCol = 0,
    descriptionCol = 1,
    debitCol = 2,
    creditCol = 3,
    balanceCol = null,
    signedAmountCol = null,
)

private fun sourceRow(
    index: Int,
    dateRaw: String,
    description: String,
    debitPaise: Long? = null,
    creditPaise: Long? = null,
) = StatementRow(
    rowIndex = index,
    dateRaw = dateRaw,
    description = description,
    debitPaise = debitPaise,
    creditPaise = creditPaise,
    signedPaise = null,
    balancePaise = null,
)

private fun draft(
    merchant: String,
    paise: Long,
    category: String,
    income: Boolean = false,
    ts: Long,
) = DraftTx(
    merchant = merchant,
    amountPaise = paise,
    isIncome = income,
    category = category,
    bankName = "HDFC",
    accountMask = "4821",
    timestampMs = ts,
    note = "UPI/$merchant/4821",
)

private val parsedStatement = ParseStatementResult(
    rows = listOf(
        sourceRow(0, "01/11/2025", "SWIGGY BANGALORE", debitPaise = 34_900L),
        sourceRow(1, "02/11/2025", "SALARY NOV 2025", creditPaise = 4_500_000L),
        sourceRow(2, "04/11/2025", "AMAZON PAY INDIA", debitPaise = 129_900L),
        sourceRow(3, "31/02/2025", "ZOMATO ORDER", debitPaise = 24_900L),
    ),
    rejected = emptyList(),
    header = statementHeader,
    totalDataRows = 4,
    truncated = false,
)

private val previewStatement = StatementPreviewResult(
    entries = listOf(
        StatementPreviewEntry(
            rowIndex = 0,
            dateMs = dateMs(2025, 11, 1),
            draft = draft("Swiggy", 34_900L, "Food", ts = dateMs(2025, 11, 1)),
            verdict = StatementVerdict.NEW,
            reason = null,
        ),
        StatementPreviewEntry(
            rowIndex = 1,
            dateMs = dateMs(2025, 11, 2),
            draft = draft("Salary", 4_500_000L, "Income", income = true, ts = dateMs(2025, 11, 2)),
            verdict = StatementVerdict.NEW,
            reason = null,
        ),
        StatementPreviewEntry(
            rowIndex = 2,
            dateMs = dateMs(2025, 11, 4),
            draft = draft("Amazon", 129_900L, "Shopping", ts = dateMs(2025, 11, 4)),
            verdict = StatementVerdict.DUPLICATE_REFERENCE,
            reason = "dup-ref",
        ),
        StatementPreviewEntry(
            rowIndex = 3,
            dateMs = null,
            draft = null,
            verdict = StatementVerdict.REJECTED,
            reason = "bad-date",
        ),
    ),
    counts = mapOf("new" to 2, "duplicate-reference" to 1, "rejected" to 1),
    newCount = 2,
    duplicateCount = 1,
    rejectedCount = 1,
)

private fun ComposeContentTestRule.captureImport(
    name: String,
    dark: Boolean,
    state: ImportStatementUiState,
) = captureGolden(name, dark) {
    ImportStatementScreen(
        state = state,
        onPick = {},
        onSelectSheet = {},
        onActiveRoleChange = {},
        onAssignColumn = {},
        onApplyMapping = {},
        onBankNameChange = {},
        onAccountMaskChange = {},
        onToggleRow = {},
        onStartFix = {},
        onFixDraftChange = {},
        onSaveFix = {},
        onCancelFix = {},
        onImportFixedRows = {},
        onCommit = {},
        onBack = {},
    )
}
