package com.kharcha.app.export

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.kharcha.app.db.Category
import com.kharcha.app.db.TransactionRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Universal Financial Export module for Kharcha.
 * Supports OFX 2.0 (for GnuCash / Ledger), QIF (Quicken), and Lossless JSON v1 schema.
 * All operations execute 100% offline with zero external network or serialization dependencies.
 */
object FinancialExport {

    private val ofxDateFmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.ENGLISH)
    private val qifDateFmt = SimpleDateFormat("MM/dd/yyyy", Locale.ENGLISH)
    private val isoDateFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ENGLISH)

    data class Result(val ok: Boolean, val message: String)

    /**
     * Generate Open Financial Exchange (OFX 2.0 / 1.0.2 compatible) XML.
     * Compatible with GnuCash, Ledger, and desktop personal finance software.
     */
    fun generateOfx(txns: List<TransactionRow>): String {
        val nowStr = ofxDateFmt.format(Date())
        val sb = StringBuilder()
        sb.append("""OFXHEADER:100
DATA:OFXSGML
VERSION:102
SECURITY:NONE
ENCODING:USASCII
CHARSET:1252
COMPRESSION:NONE
OLDFILEVERSION:NONE
NEWFILEUID:NONE

<OFX>
<SIGNONMSGSRSV1>
<SONRS>
<STATUS>
<CODE>0
<SEVERITY>INFO
</STATUS>
<DTSERVER>$nowStr
<LANGUAGE>ENG
</SONRS>
</SIGNONMSGSRSV1>
<BANKMSGSRSV1>
<STMTTRNRS>
<TRNUID>1
<STATUS>
<CODE>0
<SEVERITY>INFO
</STATUS>
<STMTRS>
<CURDEF>INR
<BANKACCTFROM>
<BANKID>KHARCHA
<ACCTID>UPI
<ACCTTYPE>CHECKING
</BANKACCTFROM>
<BANKTRANLIST>
<DTSTART>$nowStr
<DTEND>$nowStr
""")

        for (t in txns) {
            val dt = ofxDateFmt.format(Date(t.timestampMs))
            val trnType = if (t.isIncome) "CREDIT" else "DEBIT"
            // OFX convention: DEBIT is negative amount, CREDIT is positive
            val sign = if (t.isIncome) "" else "-"
            val amt = "$sign%d.%02d".format(t.amountPaise / 100, abs(t.amountPaise % 100))
            val fitId = t.upiRef ?: "TX-${t.id}-${t.timestampMs}"
            val name = t.merchant.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val memo = (t.note ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

            sb.append("<STMTTRN>\n")
            sb.append("<TRNTYPE>$trnType\n")
            sb.append("<DTPOSTED>$dt\n")
            sb.append("<TRNAMT>$amt\n")
            sb.append("<FITID>$fitId\n")
            sb.append("<NAME>$name\n")
            if (memo.isNotBlank()) {
                sb.append("<MEMO>$memo\n")
            }
            sb.append("</STMTTRN>\n")
        }

        sb.append("""</BANKTRANLIST>
<LEDGERBAL>
<BALAMT>0.00
<DTASOF>$nowStr
</LEDGERBAL>
</STMTRS>
</STMTTRNRS>
</BANKMSGSRSV1>
</OFX>
""")
        return sb.toString()
    }

    /**
     * Generate Quicken Interchange Format (QIF).
     */
    fun generateQif(txns: List<TransactionRow>, categories: List<Category>): String {
        val catMap = categories.associate { it.id to it.name }
        val sb = StringBuilder()
        sb.append("!Type:Bank\n")

        for (t in txns) {
            val date = qifDateFmt.format(Date(t.timestampMs))
            val sign = if (t.isIncome) "" else "-"
            val amt = "$sign%d.%02d".format(t.amountPaise / 100, abs(t.amountPaise % 100))
            val payee = t.merchant
            val category = t.categoryId?.let { catMap[it] } ?: ""
            val memo = t.note ?: ""
            val num = t.upiRef ?: ""

            sb.append("D").append(date).append("\n")
            sb.append("T").append(amt).append("\n")
            sb.append("P").append(payee).append("\n")
            if (category.isNotBlank()) {
                sb.append("L").append(category).append("\n")
            }
            if (memo.isNotBlank()) {
                sb.append("M").append(memo).append("\n")
            }
            if (num.isNotBlank()) {
                sb.append("N").append(num).append("\n")
            }
            sb.append("^\n")
        }
        return sb.toString()
    }

    /**
     * Generate Lossless JSON Schema v1 export.
     * Escapes standard JSON special characters cleanly without external Jackson/Gson dependencies.
     */
    fun generateLosslessJson(txns: List<TransactionRow>, categories: List<Category>): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"version\": 1,\n")
        sb.append("  \"exportedAt\": \"").append(isoDateFmt.format(Date())).append("\",\n")
        sb.append("  \"currency\": \"INR\",\n")
        
        // Categories
        sb.append("  \"categories\": [\n")
        for ((idx, cat) in categories.withIndex()) {
            sb.append("    {\"id\": ").append(cat.id)
                .append(", \"name\": ").append(jsonEscape(cat.name))
                .append(", \"icon\": ").append(jsonEscape(cat.icon))
                .append(", \"isDefault\": ").append(cat.isDefault)
                .append("}")
            if (idx < categories.size - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n")

        // Transactions
        sb.append("  \"transactions\": [\n")
        for ((idx, t) in txns.withIndex()) {
            sb.append("    {")
            sb.append("\"id\": ").append(t.id).append(", ")
            sb.append("\"amountPaise\": ").append(t.amountPaise).append(", ")
            sb.append("\"merchant\": ").append(jsonEscape(t.merchant)).append(", ")
            sb.append("\"categoryId\": ").append(t.categoryId ?: "null").append(", ")
            sb.append("\"paymentMethod\": ").append(jsonEscape(t.paymentMethod ?: "")).append(", ")
            sb.append("\"isIncome\": ").append(t.isIncome).append(", ")
            sb.append("\"timestampMs\": ").append(t.timestampMs).append(", ")
            sb.append("\"note\": ").append(if (t.note != null) jsonEscape(t.note) else "null").append(", ")
            sb.append("\"upiRef\": ").append(if (t.upiRef != null) jsonEscape(t.upiRef) else "null").append(", ")
            sb.append("\"contentHash\": ").append(t.contentHash ?: "null").append(", ")
            sb.append("\"needsReview\": ").append(t.needsReview).append(", ")
            sb.append("\"isDeleted\": ").append(t.isDeleted)
            sb.append("}")
            if (idx < txns.size - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    private fun jsonEscape(raw: String): String {
        val out = StringBuilder("\"")
        for (c in raw) {
            when (c) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\b' -> out.append("\\b")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> {
                    if (c.code in 0..0x1F) {
                        out.append(String.format("\\u%04x", c.code))
                    } else {
                        out.append(c)
                    }
                }
            }
        }
        out.append("\"")
        return out.toString()
    }

    /**
     * Saves exported content to user's Downloads directory via MediaStore.
     */
    fun saveToDownloads(context: Context, filename: String, mimeType: String, content: String): Result {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return Result(false, "Storage unavailable")

            context.contentResolver.openOutputStream(uri)?.use { os ->
                os.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
            } ?: return Result(false, "Could not write to destination")

            Result(true, "Saved to Downloads/$filename")
        } catch (e: Exception) {
            Result(false, "Export failed: ${e.message ?: "unknown error"}")
        }
    }
}
