package io.kharcha.nativeapp.ui

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import io.kharcha.logic.PeriodKind
import io.kharcha.logic.PeriodReviewEntry
import io.kharcha.logic.PeriodReviewResult
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale
import kotlin.math.floor

/**
 * Period report as a PDF, drawn with the platform [PdfDocument] (no dependency)
 * and written through SAF CreateDocument.
 *
 * Everything that decides what the PDF contains lives here as pure functions so
 * it is JVM-unit-testable: period filtering, category/merchant summaries, the
 * file name, the flowing line list and pagination. [writePeriodReportPdf] is the
 * only Android-bound part and stays a thin painter over the pure layout.
 */

const val PERIOD_REPORT_MIME_TYPE = "application/pdf"
const val PERIOD_REPORT_APP_NAME = "Kharcha"

/** Same mask the reviews screen uses under stealth. */
const val PERIOD_REPORT_STEALTH_MASK = REVIEW_STEALTH_MASK

/**
 * A report is still an export: even with amounts masked, merchants, categories
 * and dates leave the app in plain text, so the confirm line says what the file
 * still carries (the CSV dialog's warning, narrowed to what is true here).
 */
const val PERIOD_REPORT_STEALTH_WARNING =
    "Stealth mode masks amounts in this report, but it still contains your " +
        "merchants, categories and transaction dates in plain text."

/** How many merchants the report lists before the transaction rows. */
const val PERIOD_REPORT_MAX_MERCHANTS = 5

/** Character budget for a table row's left column before it wraps. */
const val PERIOD_REPORT_ROW_LEFT_CHARS = 68

/** A4 in PostScript points (72 dpi), the size Android's PdfDocument expects. */
const val PERIOD_REPORT_PAGE_WIDTH = 595
const val PERIOD_REPORT_PAGE_HEIGHT = 842
const val PERIOD_REPORT_MARGIN = 40f
const val PERIOD_REPORT_FOOTER_HEIGHT = 24f
const val PERIOD_REPORT_CONTINUATION_HEADER_HEIGHT = 20f

private val REPORT_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val REPORT_STAMP: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)

/** One transaction as the report sees it (a merchant-bearing view of a stored row). */
data class ReportTransaction(
    val timestampMs: Long,
    val merchant: String,
    val category: String,
    val isIncome: Boolean,
    val amountPaise: Long,
    val paymentMethod: String? = null,
    val isDeleted: Boolean = false,
)

data class ReportSummary(
    val spentLabel: String,
    val incomeLabel: String,
    val countLabel: String,
    val deltaLabel: String,
)

data class ReportCategoryLine(val category: String, val spentPaise: Long, val sharePct: Long)
data class ReportMerchantLine(val merchant: String, val spentPaise: Long, val sharePct: Long)
data class ReportTransactionLine(
    val dateLabel: String,
    val merchant: String,
    val category: String,
    val isIncome: Boolean,
    val amountPaise: Long,
)

data class PeriodReport(
    val periodLabel: String,
    val generatedLabel: String,
    val fileName: String,
    val stealth: Boolean,
    val summary: ReportSummary,
    val categories: List<ReportCategoryLine>,
    val merchants: List<ReportMerchantLine>,
    val transactions: List<ReportTransactionLine>,
    val empty: Boolean,
)

/** Visual role of one flowing report line; [lineHeight] drives pagination. */
enum class ReportLineStyle(
    val lineHeight: Float,
    val textSize: Float,
    val bold: Boolean,
    val muted: Boolean = false,
) {
    TITLE(34f, 22f, true),
    SUBTITLE(16f, 11f, false, muted = true),
    SECTION(22f, 12f, true),
    TABLE_HEADER(15f, 9f, true, muted = true),
    ROW(14f, 10f, false),
    SUMMARY(17f, 12f, false),
    BODY(13f, 9f, false, muted = true),
    EMPTY(18f, 11f, false, muted = true),
    SPACER(10f, 0f, false, muted = true),
}

/** One drawn line: [left] starts at the margin, [right] is right-aligned. */
data class ReportLine(
    val left: String,
    val right: String = "",
    val style: ReportLineStyle,
) {
    val height: Float get() = style.lineHeight
}

/** Page geometry and the two content heights (first page has no repeat header). */
data class PdfPageSpec(
    val width: Int = PERIOD_REPORT_PAGE_WIDTH,
    val height: Int = PERIOD_REPORT_PAGE_HEIGHT,
    val margin: Float = PERIOD_REPORT_MARGIN,
    val footerHeight: Float = PERIOD_REPORT_FOOTER_HEIGHT,
    val continuationHeaderHeight: Float = PERIOD_REPORT_CONTINUATION_HEADER_HEIGHT,
) {
    val firstPageContentHeight: Float get() = height - margin * 2 - footerHeight
    val continuationContentHeight: Float
        get() = height - margin * 2 - footerHeight - continuationHeaderHeight
}

/** `kharcha-report-2026-12.pdf`, `kharcha-report-2026.pdf`, `kharcha-report-2026-W02.pdf`. */
fun periodReportFileName(
    period: PeriodKind,
    startMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val date = Instant.ofEpochMilli(startMs).atZone(zoneId)
    val slug = when (period) {
        PeriodKind.MONTH -> String.format(Locale.ENGLISH, "%04d-%02d", date.year, date.monthValue)
        PeriodKind.YEAR -> String.format(Locale.ENGLISH, "%04d", date.year)
        PeriodKind.WEEK -> String.format(
            Locale.ENGLISH,
            "%04d-W%02d",
            date.get(IsoFields.WEEK_BASED_YEAR),
            date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR),
        )
    }
    return "kharcha-report-$slug.pdf"
}

fun reportGeneratedLabel(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
    REPORT_STAMP.format(Instant.ofEpochMilli(nowMs).atZone(zoneId))

fun reportDateLabel(timestampMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
    REPORT_DAY.format(Instant.ofEpochMilli(timestampMs).atZone(zoneId))

/** JS `Math.round(part / whole * 100)` as integer math, 0 when there is no whole. */
fun sharePercent(part: Long, whole: Long): Long =
    if (whole <= 0L) 0L else floor(part.toDouble() * 100.0 / whole.toDouble() + 0.5).toLong()

/**
 * Rows of the chosen period, filtered exactly like [io.kharcha.logic.PeriodReviews]:
 * deleted rows, transfers, non-positive amounts and rows outside
 * `[startMs, endMs)` never reach the report. Chronological, then stable by name.
 */
fun reportRowsForPeriod(
    all: List<ReportTransaction>,
    startMs: Long,
    endMs: Long,
): List<ReportTransaction> = all.asSequence()
    .filter { !it.isDeleted }
    .filter { it.category != "Transfer" && it.paymentMethod != "TRANSFER" }
    .filter { it.amountPaise > 0L }
    .filter { it.timestampMs in startMs until endMs }
    .sortedWith(compareBy({ it.timestampMs }, { it.merchant }, { it.amountPaise }))
    .toList()

/** Category breakdown for the period: only categories with spend, biggest first. */
fun reportCategoryLines(
    entries: List<PeriodReviewEntry>,
    totalSpentPaise: Long,
): List<ReportCategoryLine> = entries
    .filter { it.spentPaise > 0L }
    .sortedWith(compareByDescending<PeriodReviewEntry> { it.spentPaise }.thenBy { it.category })
    .map { ReportCategoryLine(it.category, it.spentPaise, sharePercent(it.spentPaise, totalSpentPaise)) }

/**
 * Top spending merchants, biggest first, capped at [max]. Income is excluded;
 * a blank merchant name is reported as "Unknown" rather than dropped.
 */
fun reportTopMerchants(
    rows: List<ReportTransaction>,
    totalSpentPaise: Long,
    max: Int = PERIOD_REPORT_MAX_MERCHANTS,
): List<ReportMerchantLine> {
    if (max <= 0) return emptyList()
    val totals = LinkedHashMap<String, Long>()
    for (row in rows) {
        if (row.isIncome) continue
        val name = row.merchant.trim().ifEmpty { "Unknown" }
        totals[name] = (totals[name] ?: 0L) + row.amountPaise
    }
    return totals.entries
        .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        .take(max)
        .map { ReportMerchantLine(it.key, it.value, sharePercent(it.value, totalSpentPaise)) }
}

/** Transaction rows with a short date, stable chronological order, merchant fallback. */
fun reportTransactionLines(
    rows: List<ReportTransaction>,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<ReportTransactionLine> = rows
    .sortedWith(compareBy({ it.timestampMs }, { it.merchant }, { it.amountPaise }))
    .map {
        ReportTransactionLine(
            dateLabel = reportDateLabel(it.timestampMs, zoneId),
            merchant = it.merchant.trim().ifEmpty { "Unknown" },
            category = it.category,
            isIncome = it.isIncome,
            amountPaise = it.amountPaise,
        )
    }

/** Assembles the report model from the reviews result, its rows and the clock. */
fun buildPeriodReport(
    review: PeriodReviewResult,
    rows: List<ReportTransaction>,
    period: PeriodKind,
    generatedAtMs: Long,
    stealth: Boolean = false,
    zoneId: ZoneId = ZoneId.systemDefault(),
): PeriodReport {
    val periodLabel = reviewPeriodLabel(period, review.startMs, review.endMs, zoneId)
    return PeriodReport(
        periodLabel = periodLabel,
        generatedLabel = reportGeneratedLabel(generatedAtMs, zoneId),
        fileName = periodReportFileName(period, review.startMs, zoneId),
        stealth = stealth,
        summary = ReportSummary(
            spentLabel = reviewAmountLabel(review.spentPaise, stealth),
            incomeLabel = reviewAmountLabel(review.incomePaise, stealth),
            countLabel = if (review.count == 1) "1 transaction" else "${review.count} transactions",
            deltaLabel = reviewDeltaText(
                review.spentDeltaPct, period, review.startMs, review.prevStartMs, zoneId,
            ),
        ),
        categories = reportCategoryLines(review.entries, review.spentPaise),
        merchants = reportTopMerchants(rows, review.spentPaise),
        transactions = reportTransactionLines(rows, zoneId),
        empty = rows.isEmpty(),
    )
}

private fun moneyLabel(paise: Long, stealth: Boolean): String =
    if (stealth) PERIOD_REPORT_STEALTH_MASK else reviewAmountLabel(paise, false)

/**
 * Flattens the report into flowing lines in the required order: header,
 * summary, category table, top merchants, then every transaction. An empty
 * period stops after a clear empty-state line.
 */
fun reportLines(report: PeriodReport): List<ReportLine> {
    val lines = mutableListOf<ReportLine>()
    lines += ReportLine(
        left = PERIOD_REPORT_APP_NAME,
        right = if (report.stealth) "Amounts hidden" else "",
        style = ReportLineStyle.TITLE,
    )
    lines += ReportLine("Period  ${report.periodLabel}", style = ReportLineStyle.SUBTITLE)
    lines += ReportLine("Generated  ${report.generatedLabel}", style = ReportLineStyle.SUBTITLE)
    lines += ReportLine("", style = ReportLineStyle.SPACER)

    lines += ReportLine("Summary", style = ReportLineStyle.SECTION)
    lines += ReportLine("Spent", report.summary.spentLabel, ReportLineStyle.SUMMARY)
    lines += ReportLine("Income recorded", report.summary.incomeLabel, ReportLineStyle.SUMMARY)
    lines += ReportLine("Transactions", report.summary.countLabel, ReportLineStyle.SUMMARY)
    lines += ReportLine(report.summary.deltaLabel, style = ReportLineStyle.BODY)

    if (report.empty) {
        lines += ReportLine("", style = ReportLineStyle.SPACER)
        lines += ReportLine(
            "No transactions in this period.",
            "Nothing to break down",
            ReportLineStyle.EMPTY,
        )
        return lines
    }

    lines += ReportLine("", style = ReportLineStyle.SPACER)
    lines += ReportLine("By category", style = ReportLineStyle.SECTION)
    if (report.categories.isEmpty()) {
        lines += ReportLine("No spending recorded.", style = ReportLineStyle.BODY)
    } else {
        lines += ReportLine("Category  ·  share", "Amount", ReportLineStyle.TABLE_HEADER)
        report.categories.forEach { line ->
            lines += ReportLine(
                "${line.category}  ·  ${line.sharePct}%",
                moneyLabel(line.spentPaise, report.stealth),
                ReportLineStyle.ROW,
            )
        }
    }

    lines += ReportLine("", style = ReportLineStyle.SPACER)
    lines += ReportLine("Top merchants", style = ReportLineStyle.SECTION)
    if (report.merchants.isEmpty()) {
        lines += ReportLine("No merchant spending.", style = ReportLineStyle.BODY)
    } else {
        report.merchants.forEachIndexed { index, line ->
            lines += ReportLine(
                "${index + 1}. ${line.merchant}  ·  ${line.sharePct}%",
                moneyLabel(line.spentPaise, report.stealth),
                ReportLineStyle.ROW,
            )
        }
    }

    lines += ReportLine("", style = ReportLineStyle.SPACER)
    lines += ReportLine("Transactions (${report.transactions.size})", style = ReportLineStyle.SECTION)
    lines += ReportLine("Date  ·  Merchant  ·  Category", "Amount", ReportLineStyle.TABLE_HEADER)
    report.transactions.forEach { tx ->
        val kind = if (tx.isIncome) "Income" else tx.category
        val amount = if (tx.isIncome) {
            if (report.stealth) PERIOD_REPORT_STEALTH_MASK
            else reviewSignedAmountLabel(tx.amountPaise, false)
        } else {
            moneyLabel(tx.amountPaise, report.stealth)
        }
        lines += ReportLine(
            "${tx.dateLabel}  ·  ${tx.merchant}  ·  $kind",
            amount,
            ReportLineStyle.ROW,
        )
    }
    return wrapReportLines(lines)
}

/**
 * Wraps a long table row into several lines of at most [maxLeftChars]
 * characters: the right-hand amount stays on the first line only. Only [ROW]
 * lines wrap; headers and prose keep their single line.
 */
fun wrapReportLine(
    line: ReportLine,
    maxLeftChars: Int = PERIOD_REPORT_ROW_LEFT_CHARS,
): List<ReportLine> {
    if (line.style != ReportLineStyle.ROW || maxLeftChars <= 0 || line.left.length <= maxLeftChars) {
        return listOf(line)
    }
    return wrapWords(line.left, maxLeftChars).mapIndexed { index, chunk ->
        line.copy(left = chunk, right = if (index == 0) line.right else "")
    }
}

fun wrapReportLines(
    lines: List<ReportLine>,
    maxLeftChars: Int = PERIOD_REPORT_ROW_LEFT_CHARS,
): List<ReportLine> = lines.flatMap { wrapReportLine(it, maxLeftChars) }

private fun wrapWords(text: String, maxChars: Int): List<String> {
    val out = mutableListOf<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotEmpty()) {
            out += current.toString()
            current.clear()
        }
    }
    for (word in text.split(' ')) {
        var rest = word
        while (rest.isNotEmpty()) {
            val room = if (current.isEmpty()) maxChars else maxChars - current.length - 1
            if (rest.length <= room) {
                if (current.isNotEmpty()) current.append(' ')
                current.append(rest)
                rest = ""
            } else if (current.isNotEmpty()) {
                flush()
            } else {
                out += rest.substring(0, maxChars)
                rest = rest.substring(maxChars)
            }
        }
    }
    flush()
    return out
}

/**
 * Greedy top-to-bottom pagination. The first page uses the full content height;
 * later pages reserve room for the repeated continuation header. A line taller
 * than a page is still placed once so pagination can never loop forever.
 */
fun paginateReport(
    lines: List<ReportLine>,
    spec: PdfPageSpec = PdfPageSpec(),
): List<List<ReportLine>> {
    if (lines.isEmpty()) return listOf(emptyList())
    val pages = mutableListOf<List<ReportLine>>()
    var index = 0
    while (index < lines.size) {
        val capacity =
            if (pages.isEmpty()) spec.firstPageContentHeight else spec.continuationContentHeight
        val page = mutableListOf<ReportLine>()
        var used = 0f
        while (index < lines.size) {
            val line = lines[index]
            if (page.isNotEmpty() && used + line.height > capacity) break
            page += line
            used += line.height
            index += 1
        }
        pages += page
    }
    return pages
}

fun pageFooterLabel(pageIndex: Int, pageCount: Int): String =
    "Page ${pageIndex + 1} of $pageCount"

/* ---------------- drawing (thin) ---------------- */

private fun textPaint(size: Float, bold: Boolean, color: Int = Color.BLACK): Paint =
    Paint().apply {
        isAntiAlias = true
        textSize = size
        this.color = color
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

private class ReportPaints {
    val footer: Paint = textPaint(9f, bold = false, color = Color.GRAY)
    val continuation: Paint = textPaint(9f, bold = false, color = Color.GRAY)
    private val byStyle: Map<ReportLineStyle, Paint> = ReportLineStyle.entries.associateWith { style ->
        textPaint(
            size = style.textSize,
            bold = style.bold,
            color = if (style.muted) Color.GRAY else Color.BLACK,
        )
    }

    fun forStyle(style: ReportLineStyle): Paint = byStyle.getValue(style)
}

/**
 * Paints [pages] into a [PdfDocument] and writes it to [output]. The caller owns
 * [output] (SAF stream) and must keep it open until this returns.
 */
fun writePeriodReportPdf(
    report: PeriodReport,
    pages: List<List<ReportLine>>,
    output: OutputStream,
    spec: PdfPageSpec = PdfPageSpec(),
) {
    val document = PdfDocument()
    try {
        val paints = ReportPaints()
        pages.forEachIndexed { pageIndex, lines ->
            val info = PdfDocument.PageInfo.Builder(spec.width, spec.height, pageIndex + 1).create()
            val page = document.startPage(info)
            val canvas = page.canvas
            var y = spec.margin
            if (pageIndex > 0) {
                canvas.drawText(
                    "${PERIOD_REPORT_APP_NAME} · ${report.periodLabel} (continued)",
                    spec.margin,
                    y + paints.continuation.textSize,
                    paints.continuation,
                )
                y += spec.continuationHeaderHeight
            }
            lines.forEach { line ->
                val paint = paints.forStyle(line.style)
                val baseline = y + paint.textSize
                if (line.left.isNotEmpty()) {
                    canvas.drawText(line.left, spec.margin, baseline, paint)
                }
                if (line.right.isNotEmpty()) {
                    val x = spec.width - spec.margin - paint.measureText(line.right)
                    canvas.drawText(line.right, x, baseline, paint)
                }
                y += line.height
            }
            val footer = pageFooterLabel(pageIndex, pages.size)
            canvas.drawText(
                footer,
                spec.width - spec.margin - paints.footer.measureText(footer),
                spec.height - spec.margin,
                paints.footer,
            )
            document.finishPage(page)
        }
        document.writeTo(output)
    } finally {
        document.close()
    }
}
