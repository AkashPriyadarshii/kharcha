package io.kharcha.nativeapp.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHARE_SUMMARY_TITLE = "Kharcha period summary"
private const val SHARE_DIALOG_TITLE = "Share summary"
private const val SHARE_ERROR_COPY = "Couldn't open the share sheet."

/** Cache subdirectory (under cacheDir) exposed by the FileProvider as `shared`. */
private const val SHARE_CARD_PNG_DIR = "shared"

data class ShareCardUiState(
    val isLoading: Boolean = true,
    val period: ShareCardPeriod = ShareCardPeriod.MONTH,
    val model: ShareCardModel? = null,
    val loadError: String? = null,
)

/**
 * Share-card data over the seam: reads [KharchaRepository.liveTransactions]
 * once on [Dispatchers.IO] and rebuilds the pure model when the period tab
 * changes (the anchor is fixed when the screen opens, like the JS `Date.now()`
 * state). No transaction field beyond amount/income/category/timestamp reaches
 * the model.
 */
class ShareCardViewModel(
    private val repository: KharchaRepository,
    initialPeriod: String?,
    private val stealth: Boolean,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val anchorMs: Long = nowMsProvider()
    private val _uiState = MutableStateFlow(ShareCardUiState(period = ShareCardPeriod.parse(initialPeriod)))
    val uiState: StateFlow<ShareCardUiState> = _uiState.asStateFlow()

    private var transactions: List<ShareCardTx> = emptyList()
    private var loadJob: Job? = null

    init {
        load()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
    }

    fun refresh() {
        load()
    }

    fun selectPeriod(period: ShareCardPeriod) {
        _uiState.update { it.copy(period = period) }
        // While a load is in flight the load's own rebuild reads the new period.
        if (!_uiState.value.isLoading) rebuild()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            try {
                transactions = withContext(ioDispatcher) {
                    repository.liveTransactions().map { it.toShareCardTx() }
                }
                rebuild()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, loadError = "Couldn't load your transactions.")
                }
            }
        }
    }

    private fun rebuild() {
        val model = buildShareCard(transactions, _uiState.value.period, anchorMs, stealth)
        _uiState.update { it.copy(isLoading = false, model = model) }
    }
}

fun shareCardViewModelFactory(
    repository: KharchaRepository,
    initialPeriod: String?,
    stealth: Boolean,
): ViewModelProvider.Factory =
    kharchaViewModelFactory { ShareCardViewModel(repository, initialPeriod, stealth) }

private fun StoredTransaction.toShareCardTx(): ShareCardTx = ShareCardTx(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    paymentMethod = paymentMethod,
)

/**
 * Route wrapper for the share card. [initialPeriod] is the raw nav argument
 * (`week` / `month` / `year`); unknown values fall back to Month.
 *
 * Stealth is supplied by the caller (it defaults to false when omitted).
 * When true every money figure on the preview and in the shared text is masked
 * by [formatShareMoney].
 */
@Composable
fun ShareCardRoute(
    repository: KharchaRepository,
    initialPeriod: String?,
    onBack: () -> Unit,
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val viewModel: ShareCardViewModel = viewModel(
        factory = shareCardViewModelFactory(repository, initialPeriod, stealth),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ShareCardScreen(
        uiState = uiState,
        onBack = onBack,
        stealth = stealth,
        onPeriodSelected = viewModel::selectPeriod,
        onRetry = viewModel::refresh,
        modifier = modifier,
    )
}

/**
 * Share-card screen: period tabs, the rendered card preview and the share
 * action. The preview is captured through a [GraphicsLayer] and shared as a
 * PNG (`Intent.ACTION_SEND` + FileProvider URI); when capture or encoding
 * fails the plain-text summary is shared instead.
 *
 * The capture records exactly what is drawn, so stealth masking applies to
 * the PNG for free: every money figure on the preview already goes through
 * [formatShareMoney], and the text fallback is the model's masked share text.
 */
@Composable
fun ShareCardScreen(
    uiState: ShareCardUiState,
    onBack: () -> Unit,
    stealth: Boolean = false,
    onPeriodSelected: (ShareCardPeriod) -> Unit = {},
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val cardLayer = rememberGraphicsLayer()
    var cardBounds by remember { mutableStateOf<Rect?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var shareError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(uiState.period) { shareError = null }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text(text = "Back")
            }
            Text(text = "Share card", style = MaterialTheme.typography.headlineMedium)
        }

        SharePeriodTabs(selected = uiState.period, onSelect = onPeriodSelected)

        val model = uiState.model
        val loadError = uiState.loadError
        when {
            model != null -> {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .onGloballyPositioned { coords ->
                            cardBounds = coords.boundsInWindow()
                        },
                ) {
                    ShareCardPreview(
                        model = model,
                        stealth = stealth,
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = model.amountsNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = model.privacyNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                KharchaPill(
                    text = if (sharing) "Preparing…" else "Share",
                    selected = true,
                    enabled = !sharing,
                    onClick = {
                        sharing = true
                        shareError = null
                        scope.launch {
                            try {
                                val file = captureShareCardViaPixelCopy(context, view, cardBounds)
                                val shared = (file != null && sharePngFile(context, file)) ||
                                    shareSummaryText(context, model.shareText)
                                if (!shared) shareError = SHARE_ERROR_COPY
                            } finally {
                                sharing = false
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { role = Role.Button },
                )
                Text(
                    text = if (stealth) {
                        "Shares a PNG image when possible; amounts stay hidden."
                    } else {
                        "Shares a PNG image when possible, otherwise a text summary."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                shareError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                loadError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    KharchaPill(
                        text = "Retry",
                        onClick = onRetry,
                        modifier = Modifier.semantics { role = Role.Button },
                    )
                }
            }
            uiState.isLoading -> KharchaEmptyState(
                title = "Loading…",
                subtitle = "Your share card will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            loadError != null -> KharchaEmptyState(
                title = "Couldn't load the share card",
                subtitle = loadError,
                actionLabel = "Retry",
                onAction = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
            else -> KharchaEmptyState(
                title = "Not enough for a share card yet",
                subtitle = shareCardEmptyCopy(stealth),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SharePeriodTabs(
    selected: ShareCardPeriod,
    onSelect: (ShareCardPeriod) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ShareCardPeriod.entries.forEach { period ->
            val isSelected = period == selected
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .sizeIn(minHeight = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .semantics { this.selected = isSelected }
                    .clickable(role = Role.Tab) { onSelect(period) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = period.label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .width(18.dp)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        ),
                )
            }
        }
    }
}

/**
 * The card preview, mirroring `src/components/ShareCard.tsx`. Only aggregate
 * figures from [ShareCardModel] are rendered and every money string goes
 * through [formatShareMoney], so stealth masks the preview too.
 */
@Composable
private fun ShareCardPreview(
    model: ShareCardModel,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    val money = { paise: Long -> formatShareMoney(paise, stealth) }

    KharchaCard(
        modifier = modifier.widthIn(max = 420.dp),
        contentPadding = PaddingValues(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = model.appName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(text = model.periodLabel, style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = model.rangeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            KharchaCard(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                // surfaceVariant would resolve to onSurfaceVariant, dimming the
                // hero SPENT figure below its heading; keep the card's ink.
                contentColor = MaterialTheme.colorScheme.onSurface,
                contentPadding = PaddingValues(16.dp),
            ) {
                Text(
                    text = "SPENT",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = money(model.spentPaise),
                    style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                )
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShareStat(
                        value = money(model.incomePaise),
                        label = "Income recorded",
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .width(1.dp)
                            .height(30.dp)
                            .background(extra.hairline),
                    )
                    ShareStat(
                        value = model.txCount.toString(),
                        label = "Transactions",
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                KharchaSectionHeader(title = "Top categories")
                model.topCategories.forEach { row ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = row.category,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${row.sharePctFloored}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.End,
                                modifier = Modifier.widthIn(min = 40.dp),
                            )
                            Text(
                                text = money(row.spentPaise),
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                textAlign = TextAlign.End,
                                modifier = Modifier.widthIn(min = 72.dp),
                            )
                        }
                        KharchaProgressBar(fraction = row.sharePctFloored / 100f)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = value, style = MaterialTheme.typography.titleMedium)
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Shares the rendered card as a PNG, falling back to the text summary when the
 * layer has nothing drawn yet, capture fails, or the file cannot be written.
 * Runs on the composition's main dispatcher; only encoding touches IO.
 */
/**
 * Captures the exact composited pixels of the visible Share Card using
 * [PixelCopy] (API 26+). Guarantees pixel-perfect PNG output matching what
 * the user sees on screen, avoiding OEM/Android 17 GraphicsLayer bugs.
 */
private suspend fun captureShareCardViaPixelCopy(
    context: Context,
    view: android.view.View,
    boundsInWindow: Rect?,
): File? {
    val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>()
        .firstOrNull() ?: return null
    val window = activity.window ?: return null
    val bounds = boundsInWindow ?: return null
    val width = bounds.width.roundToInt()
    val height = bounds.height.roundToInt()
    if (width <= 0 || height <= 0) return null

    val srcRect = android.graphics.Rect(
        bounds.left.roundToInt().coerceAtLeast(0),
        bounds.top.roundToInt().coerceAtLeast(0),
        (bounds.right.roundToInt()).coerceAtMost(view.width.coerceAtLeast(1)),
        (bounds.bottom.roundToInt()).coerceAtMost(view.height.coerceAtLeast(1)),
    )
    if (srcRect.width() <= 0 || srcRect.height() <= 0) return null

    val bitmap = Bitmap.createBitmap(srcRect.width(), srcRect.height(), Bitmap.Config.ARGB_8888)
    val copyResult = suspendCancellableCoroutine { cont ->
        try {
            PixelCopy.request(
                window,
                srcRect,
                bitmap,
                { result -> if (cont.isActive) cont.resume(result) },
                Handler(Looper.getMainLooper()),
            )
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(PixelCopy.ERROR_UNKNOWN)
        }
    }
    if (copyResult != PixelCopy.SUCCESS) {
        bitmap.recycle()
        return null
    }
    return withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, SHARE_CARD_PNG_DIR)
            if (!dir.isDirectory && !dir.mkdirs()) return@withContext null
            shareCardStalePngs(
                dir.listFiles().orEmpty().map { ShareCardPngFile(it.name, it.lastModified()) },
            ).forEach { stale -> File(dir, stale).delete() }
            val file = File(dir, shareCardPngFileName(System.currentTimeMillis()))
            val written = file.outputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            file.takeIf { written }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } finally {
            bitmap.recycle()
        }
    }
}

private suspend fun shareCardImageOrText(
    context: Context,
    graphicsLayer: GraphicsLayer,
    shareText: String,
): Boolean {
    val file = captureShareCardPng(context, graphicsLayer, System.currentTimeMillis())
    if (file != null && sharePngFile(context, file)) return true
    return shareSummaryText(context, shareText)
}

/**
 * Captures [graphicsLayer] into `cacheDir/shared/share-card-<timestamp>.png`.
 * Old captures are pruned before writing (the newest [SHARE_CARD_PNG_KEEP]
 * survive). Returns null when the layer is empty or the write fails.
 */
private suspend fun captureShareCardPng(
    context: Context,
    graphicsLayer: GraphicsLayer,
    timestampMs: Long,
): File? {
    if (graphicsLayer.size.width <= 0 || graphicsLayer.size.height <= 0) return null
    val bitmap = try {
        graphicsLayer.toImageBitmap()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    } catch (_: OutOfMemoryError) {
        return null
    }
    return withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, SHARE_CARD_PNG_DIR)
            if (!dir.isDirectory && !dir.mkdirs()) return@withContext null
            shareCardStalePngs(
                dir.listFiles().orEmpty().map { ShareCardPngFile(it.name, it.lastModified()) },
            ).forEach { stale -> File(dir, stale).delete() }
            val file = File(dir, shareCardPngFileName(timestampMs))
            val raw = bitmap.asAndroidBitmap()
            val software = if (raw.config == Bitmap.Config.HARDWARE) {
                raw.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                raw
            } ?: return@withContext null
            val written = file.outputStream().use { output ->
                software.compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            if (software !== raw) software.recycle()
            file.takeIf { written }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}

/**
 * `ACTION_SEND` for a captured PNG through the app's FileProvider, with a
 * read-only URI grant (flag + ClipData). True when a chooser opened.
 */
private fun sharePngFile(context: Context, file: File): Boolean {
    return try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = shareCardMimeType(file.name)
            putExtra(Intent.EXTRA_SUBJECT, SHARE_SUMMARY_TITLE)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Share card", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, SHARE_DIALOG_TITLE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** Text fallback share (`Share.share` in the JS app); true when a chooser opened. */
private fun shareSummaryText(context: Context, message: String): Boolean {
    return try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, SHARE_SUMMARY_TITLE)
            putExtra(Intent.EXTRA_TEXT, message)
        }
        val chooser = Intent.createChooser(send, SHARE_DIALOG_TITLE)
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
