package com.kharcha.app.ui

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.kharcha.app.db.Category
import com.kharcha.app.db.TransactionRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.kharcha.app.export.FinancialExport

private val exportDateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH)

/** RFC-4180 field: wrap in quotes, double internal quotes. */
private fun csvField(raw: String): String = "\"${raw.replace("\"", "\"\"")}\""

/** Prefix with ' so spreadsheet apps never execute merchant/note text as formulas. */
private fun csvSafeText(raw: String): String {
    val guarded = if (raw.firstOrNull() in listOf('=', '+', '-', '@', '\t')) "'$raw" else raw
    return csvField(guarded)
}

/** Universal financial export to Downloads (CSV, OFX 2.0, QIF, Lossless JSON v1). */
@Composable
fun ExportButton(
    vm: AppViewModel,
    categories: List<Category>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val txns = vm.transactions.collectAsState().value
    val scope = rememberCoroutineScope()
    var showDialog by remember { mutableStateOf(false) }
    var selectedFormat by remember { mutableStateOf("CSV") }

    Button(modifier = modifier, onClick = { showDialog = true }) {
        Text("Export Data")
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Export Transactions") },
            text = {
                Column {
                    listOf(
                        "CSV" to "Standard spreadsheet format",
                        "OFX" to "Open Financial Exchange (GnuCash / Ledger)",
                        "QIF" to "Quicken Interchange Format",
                        "JSON" to "Lossless JSON v1 (Full Schema Backup)",
                    ).forEach { (format, desc) ->
                        Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedFormat = format }
                                .padding(vertical = 4.dp),
                        ) {
                            RadioButton(
                                selected = (selectedFormat == format),
                                onClick = { selectedFormat = format },
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(format, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDialog = false
                    scope.launch(Dispatchers.IO) {
                        val stamp = System.currentTimeMillis()
                        val result = when (selectedFormat) {
                            "OFX" -> {
                                val content = FinancialExport.generateOfx(txns)
                                FinancialExport.saveToDownloads(context, "kharcha-$stamp.ofx", "application/x-ofx", content)
                            }
                            "QIF" -> {
                                val content = FinancialExport.generateQif(txns, categories)
                                FinancialExport.saveToDownloads(context, "kharcha-$stamp.qif", "text/plain", content)
                            }
                            "JSON" -> {
                                val content = FinancialExport.generateLosslessJson(txns, categories)
                                FinancialExport.saveToDownloads(context, "kharcha-$stamp.json", "application/json", content)
                            }
                            else -> {
                                val r = exportCsv(context, txns, categories)
                                FinancialExport.Result(r.ok, r.message)
                            }
                        }
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }) {
                    Text("Export")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

data class ExportResult(val ok: Boolean, val message: String)

private fun exportCsv(context: Context, txns: List<TransactionRow>, categories: List<Category>): ExportResult {
    val catName = categories.associate { it.id to it.name }
    return try {
        val name = "kharcha-${System.currentTimeMillis()}.csv"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return ExportResult(false, "Export failed: storage unavailable")

        context.contentResolver.openOutputStream(uri)?.use { os ->
            os.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("date,amount_rupees,merchant,category,note,upi_ref,income,payment_method,needs_review\n")
                for (t in txns) {
                    val rupees = "%d.%02d".format(t.amountPaise / 100, kotlin.math.abs(t.amountPaise % 100))
                    writer.write(exportDateFmt.format(Date(t.timestampMs)))
                    writer.write(",")
                    writer.write(rupees)
                    writer.write(",")
                    writer.write(csvSafeText(t.merchant))
                    writer.write(",")
                    writer.write(csvField(t.categoryId?.let { catName[it] } ?: ""))
                    writer.write(",")
                    writer.write(csvSafeText(t.note ?: ""))
                    writer.write(",")
                    writer.write(csvField(t.upiRef ?: ""))
                    writer.write(",")
                    writer.write(if (t.isIncome) "income" else "expense")
                    writer.write(",")
                    writer.write(csvField(t.paymentMethod ?: ""))
                    writer.write(",")
                    writer.write(t.needsReview.toString())
                    writer.write("\n")
                }
                writer.flush()
            }
        } ?: return ExportResult(false, "Export failed: could not write file")

        ExportResult(true, "Exported ${txns.size} rows to Downloads/$name")
    } catch (e: SecurityException) {
        ExportResult(false, "Export failed: storage permission denied")
    } catch (e: Exception) {
        ExportResult(false, "Export failed: ${e.message ?: "unknown error"}")
    }
}
