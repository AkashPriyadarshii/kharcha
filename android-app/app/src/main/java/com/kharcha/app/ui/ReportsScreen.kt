package com.kharcha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kharcha.app.db.Category
import com.kharcha.app.db.TransactionRow
import java.time.YearMonth

/**
 * Month reports: category breakdown with bars + biggest spenders. Read-only,
 * no new deps — slices the already-loaded transaction list.
 */
@Composable
fun ReportsScreen(
    vm: AppViewModel,
    categories: List<Category>,
) {
    val txns by vm.transactions.collectAsState()
    val month by vm.selectedMonth.collectAsState()
    var monthView by remember { mutableStateOf(month) }

    val monthStart = monthView.atDay(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val monthEnd = monthView.plusMonths(1).atDay(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val monthTxns = txns.filter { it.timestampMs in monthStart until monthEnd }

    val catName = categories.associate { it.id to it.name }
    val catEmoji = categories.associate { it.id to it.emoji }

    val spend = monthTxns.filter { !it.isIncome }
    val income = monthTxns.filter { it.isIncome }
    val totalSpend = spend.sumOf { it.amountPaise }
    val totalIncome = income.sumOf { it.amountPaise }

    // Prior month for category trends
    val prevMonth = monthView.minusMonths(1)
    val prevStart = prevMonth.atDay(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val prevEnd = monthStart
    val prevSpend = txns.filter { it.timestampMs in prevStart until prevEnd && !it.isIncome }
    val prevCatSpendMap = prevSpend.groupBy { it.categoryId }.mapValues { (_, rows) -> rows.sumOf { it.amountPaise } }

    val byCat = spend.groupBy { it.categoryId }.map { (catId, rows) ->
        val catTotal = rows.sumOf { it.amountPaise }
        val prevTotal = prevCatSpendMap[catId]
        val trendText = when {
            prevTotal == null || prevTotal == 0L -> "New"
            catTotal > prevTotal -> "+${((catTotal - prevTotal) * 100 / prevTotal)}% vs last mo"
            catTotal < prevTotal -> "-${((prevTotal - catTotal) * 100 / prevTotal)}% vs last mo"
            else -> "0% vs last mo"
        }
        val isIncrease = prevTotal != null && prevTotal > 0 && catTotal > prevTotal
        CatSpend(catId, catTotal, rows.size, trendText, isIncrease)
    }.sortedByDescending { it.amount }.take(8)
    val topMerchants = spend.groupBy { it.merchant }.map { (m, rows) ->
        m to rows.sumOf { it.amountPaise }
    }.sortedByDescending { it.second }.take(5)

    var showShare by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Reports", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (monthTxns.isNotEmpty()) TextButton(onClick = { showShare = true }) { Text("Share") }
        }
        if (showShare && monthTxns.isNotEmpty()) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showShare = false },
                confirmButton = {
                    ShareCardSharer(
                        context = androidx.compose.ui.platform.LocalContext.current,
                        card = { ShareCardContent(monthView, totalSpend, topMerchants.take(3)) },
                        onShared = { showShare = false },
                    )
                },
                dismissButton = { TextButton(onClick = { showShare = false }) { Text("Close") } },
                text = { ShareCardContent(monthView, totalSpend, topMerchants.take(3)) },
            )
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            // Month pager
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { monthView = monthView.minusMonths(1) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "Previous month",
                    )
                }
                Text(monthLabel(monthView), style = MaterialTheme.typography.titleMedium)
                IconButton(
                    onClick = { monthView = monthView.plusMonths(1) },
                    enabled = monthView < YearMonth.now(),
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Next month",
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            // Summary
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Stat("Spent", totalSpend, modifier = Modifier.weight(1f))
                        Stat("Income", totalIncome, modifier = Modifier.weight(1f))
                        Stat("Net", totalIncome - totalSpend, modifier = Modifier.weight(1f), accent = (totalIncome - totalSpend) >= 0)
                    }
                    if (totalIncome > 0) {
                        Spacer(Modifier.height(14.dp))
                        val savingsRatio = ((totalIncome - totalSpend).coerceAtLeast(0L).toFloat() / totalIncome).coerceIn(0f, 1f)
                        val spendRatio = (totalSpend.toFloat() / totalIncome).coerceIn(0f, 1f)
                        val pctSaved = (savingsRatio * 100).toInt()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "Cash Flow Breakdown",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Text(
                                if (totalSpend > totalIncome) "Deficit (Spent ${((totalSpend * 100) / totalIncome)}%)"
                                else "Saved $pctSaved%",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (totalSpend > totalIncome) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            if (spendRatio > 0f) {
                                Box(
                                    Modifier.weight(spendRatio).fillMaxSize().background(
                                        if (totalSpend > totalIncome) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                                    )
                                )
                            }
                            if (savingsRatio > 0f) {
                                Box(
                                    Modifier.weight(savingsRatio).fillMaxSize().background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            if (monthTxns.isEmpty()) {
                EmptyState(
                    title = "Nothing this month",
                    body = "Spends from ${monthLabel(monthView)} will show up here.",
                    actionLabel = "Back to today",
                    onAction = { monthView = YearMonth.now() },
                )
            } else {
                Text("By category", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (byCat.isEmpty()) {
                    Text("No expenses this month — only income.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
                } else {
                    byCat.forEach { c ->
                        CategoryBar(
                            label = if (c.categoryId != null) "${catEmoji[c.categoryId] ?: "🧾"} ${catName[c.categoryId] ?: "Uncategorised"}" else "Uncategorised",
                            amount = c.amount,
                            total = totalSpend,
                            count = c.count,
                            trend = c.trendText,
                            isIncrease = c.isIncrease,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (topMerchants.isNotEmpty()) {
                    Text("Most spent at", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Card(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            topMerchants.forEachIndexed { i, (merchant, amount) ->
                                if (i > 0) Spacer(Modifier.height(10.dp))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${i + 1}.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.width(24.dp))
                                    Text(merchant, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                    Text(
                                        formatPaiseCompact(amount),
                                        style = TextStyle(fontFamily = TabularNumerals),
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

private data class CatSpend(
    val categoryId: Long?,
    val amount: Long,
    val count: Int,
    val trendText: String = "",
    val isIncrease: Boolean = false,
)

@Composable
private fun Stat(label: String, amount: Long, modifier: Modifier = Modifier, accent: Boolean = true) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        Text(
            formatPaiseCompact(amount),
            style = TextStyle(fontFamily = TabularNumerals, fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
            color = if (accent) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun CategoryBar(
    label: String,
    amount: Long,
    total: Long,
    count: Int,
    trend: String = "",
    isIncrease: Boolean = false,
) {
    val targetRatio = if (total <= 0) 0f else (amount.toFloat() / total).coerceIn(0f, 1f)
    val animRatio by androidx.compose.animation.core.animateFloatAsState(
        targetValue = targetRatio,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioLowBouncy,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
        ),
        label = "cat_bar",
    )
    val pct = (targetRatio * 100).toInt()

    Card(
        modifier = Modifier.fillMaxWidth().pressFeedback(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp).semantics {
                contentDescription = "$label: ${formatPaise(amount)}, $count transactions $trend"
            }
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    if (trend.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            trend,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = if (isIncrease) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    formatPaiseCompact(amount),
                    style = TextStyle(fontFamily = TabularNumerals, fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier.fillMaxWidth(animRatio).fillMaxSize()
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text("$pct% · $count×", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
}
