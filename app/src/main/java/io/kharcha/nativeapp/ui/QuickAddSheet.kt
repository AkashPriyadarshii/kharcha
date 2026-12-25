package io.kharcha.nativeapp.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.Money
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.design.pressScale

/** Hosts the quick-add sheet; closes and refreshes the ledger after a saved insert. */
@Composable
fun QuickAddRoute(
    repository: KharchaRepository,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val viewModel: QuickAddViewModel = viewModel(factory = quickAddViewModelFactory(repository))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.saved) {
        if (state.saved) {
            // Reset before closing so reopening the sheet doesn't auto-close.
            viewModel.consumeSaved()
            onSaved()
        }
    }
    QuickAddSheet(
        state = state,
        onAmountChange = viewModel::onAmountTextChange,
        onKey = viewModel::onKey,
        onMerchantChange = viewModel::onMerchantChange,
        onCategoryChange = viewModel::onCategoryChange,
        onKindChange = viewModel::onKindChange,
        onSave = viewModel::save,
        onDismiss = onDismiss,
        onVoiceEntry = viewModel::applySpokenEntry,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    state: QuickAddUiState,
    onAmountChange: (String) -> Unit,
    onKey: (String) -> Unit,
    onMerchantChange: (String) -> Unit,
    onCategoryChange: (String) -> Unit,
    onKindChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    onVoiceEntry: ((String) -> Unit)? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        QuickAddSheetContent(
            state = state,
            onKey = onKey,
            onMerchantChange = onMerchantChange,
            onCategoryChange = onCategoryChange,
            onKindChange = onKindChange,
            onSave = onSave,
            onDismiss = onDismiss,
            onVoiceEntry = onVoiceEntry,
        )
    }
}

/**
 * The sheet body without the dialog host: JVM screenshot goldens render this
 * directly so the baseline shows the real layout at real screen width (the
 * ModalBottomSheet dialog window mis-measures under Robolectric).
 */
@Composable
fun QuickAddSheetContent(
    state: QuickAddUiState,
    onKey: (String) -> Unit,
    onMerchantChange: (String) -> Unit,
    onCategoryChange: (String) -> Unit,
    onKindChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    onVoiceEntry: ((String) -> Unit)? = null,
) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "Add transaction", style = MaterialTheme.typography.headlineMedium)

            val paise = state.amountPaise
            val previewPaise = remember(state.amountText, paise) {
                if (paise == null && state.amountText.isNotBlank()) {
                    (QuickAddExpression.evaluate(state.amountText) as? QuickAddExpression.Result.Success)?.paise
                } else {
                    null
                }
            }
            val amountColor = if (state.error != null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KharchaPill(
                    text = "Expense",
                    selected = !state.isIncome,
                    selectable = true,
                    onClick = { onKindChange(false) },
                )
                KharchaPill(
                    text = "Income",
                    selected = state.isIncome,
                    selectable = true,
                    onClick = { onKindChange(true) },
                )
            }

            KharchaCard {
                // Read-only amount display driven by the custom Keypad so the OS
                // decimal keyboard never pops over the sheet buttons.
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (paise != null) {
                        MoneyText(
                            paise = paise,
                            style = MaterialTheme.typography.headlineMedium,
                            color = amountColor,
                        )
                    } else {
                        Text(
                            text = state.amountText.ifBlank { "₹0" },
                            style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                            color = amountColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val hasOperator = state.amountText.any { it in "+-×÷*/xX" }
                    val subtitle = when {
                        state.error != null -> state.error
                        previewPaise != null && hasOperator -> "= ${Money.formatPaise(previewPaise)}"
                        paise != null && hasOperator -> Money.formatPaise(paise)
                        state.amountText.isBlank() -> "Use the keypad, then tap ="
                        !hasOperator -> null
                        else -> "Tap = to evaluate"
                    }
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = if (state.error != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                Keypad(onKey = onKey)
            }

            if (onVoiceEntry != null) {
                VoiceQuickAdd(onEntry = onVoiceEntry, modifier = Modifier.fillMaxWidth())
            }

            OutlinedTextField(
                value = state.merchant,
                onValueChange = onMerchantChange,
                label = { Text("Merchant") },
                placeholder = { Text("Optional") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = "Category",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryRegistry.BUILTIN_CATEGORIES.forEach { entry ->
                    KharchaPill(
                        text = entry.name,
                        selected = state.category == entry.name,
                        selectable = true,
                        onClick = { onCategoryChange(entry.name) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(
                        text = "Cancel",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = onSave,
                    enabled = state.canSave,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = if (state.isSaving) "Saving…" else "Save")
                }
            }
        }
}

@Composable
private fun Keypad(onKey: (String) -> Unit, modifier: Modifier = Modifier) {
    val rows = listOf(
        listOf("7", "8", "9", "÷"),
        listOf("4", "5", "6", "×"),
        listOf("1", "2", "3", "-"),
        listOf(".", "0", "⌫", "+"),
    )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    KeypadKey(label = key, onKey = onKey, modifier = Modifier.weight(1f))
                }
            }
        }
        KeypadKey(label = "=", onKey = onKey, modifier = Modifier.fillMaxWidth(), primary = true)
    }
}

@Composable
private fun KeypadKey(
    label: String,
    onKey: (String) -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val keyDescription = when (label) {
        "⌫" -> "Backspace"
        "÷" -> "Divide"
        "×" -> "Multiply"
        "-" -> "Minus"
        "+" -> "Plus"
        "=" -> "Equals"
        "." -> "Decimal point"
        else -> null
    }
    Box(
        modifier = modifier
            .sizeIn(minHeight = 48.dp)
            .pressScale(interactionSource = interaction)
            .clip(MaterialTheme.shapes.small)
            .background(if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (primary) {
                    Modifier
                } else {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                },
            )
            .clickable(interactionSource = interaction, role = Role.Button) { onKey(label) }
            .then(
                if (keyDescription != null) Modifier.semantics { contentDescription = keyDescription }
                else Modifier,
            )
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * One-shot voice capture for the quick-add sheet. Creates the platform
 * [SpeechRecognizer] on the main thread, asks for RECORD_AUDIO only when the
 * mic is tapped, and destroys the recognizer when the sheet leaves
 * composition. Errors are shown as plain text; nothing crashes and nothing
 * listens forever.
 */
@Composable
private fun VoiceQuickAdd(
    onEntry: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var denied by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var startWhenGranted by remember { mutableStateOf(false) }
    val currentOnEntry by rememberUpdatedState(onEntry)

    // Re-check permission when returning from app settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val nowGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        granted = nowGranted
        if (nowGranted) {
            denied = false
            message = null
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { allowed ->
        granted = allowed
        denied = !allowed
        if (allowed) {
            startWhenGranted = true
        } else {
            message = "Microphone access is off, so voice entry can't listen. Type instead, or enable it in Settings."
        }
    }

    val unavailableNote: @Composable () -> Unit = {
        Text(
            text = "Voice entry isn't available on this device. Typing works as usual.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
    }

    val recognitionAvailable = remember { SpeechRecognizer.isRecognitionAvailable(context) }
    if (!recognitionAvailable) {
        unavailableNote()
        return
    }

    val recognizer = remember {
        runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
    }
    DisposableEffect(recognizer) {
        onDispose { recognizer?.destroy() }
    }
    if (recognizer == null) {
        unavailableNote()
        return
    }

    val listener = remember(recognizer) {
        object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
                message = null
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {}

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {}

            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (spoken.isEmpty()) {
                    message = "Didn't catch that. Try again or type it."
                } else {
                    message = "Heard \"$spoken\"."
                    currentOnEntry(spoken)
                }
            }

            override fun onError(error: Int) {
                listening = false
                message = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that. Try again or type it."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Microphone access is off, so voice entry can't listen."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice input is busy. Try again in a moment."
                    SpeechRecognizer.ERROR_AUDIO ->
                        "Couldn't hear the microphone. Check that it isn't in use, then try again."
                    else -> "Voice input didn't work this time. Try again or type it."
                }
            }
        }
    }

    val startListening: () -> Unit = {
        if (!granted) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            recognizer.setRecognitionListener(listener)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            message = null
            listening = true
            runCatching { recognizer.startListening(intent) }.onFailure {
                listening = false
                message = "Voice input couldn't start. Try again or type it."
            }
        }
    }
    val stopListening: () -> Unit = {
        listening = false
        runCatching { recognizer.stopListening() }
    }

    LaunchedEffect(granted, startWhenGranted) {
        if (granted && startWhenGranted) {
            startWhenGranted = false
            startListening()
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VoiceButton(
                label = when {
                    !granted -> "Allow mic"
                    listening -> "Listening…"
                    else -> "Speak"
                },
                listening = listening,
                onClick = { if (listening) stopListening() else startListening() },
            )
            if (granted && !listening && message == null) {
                Text(
                    text = "Say the amount, merchant and category.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (denied) {
            KharchaPill(
                text = "Open settings",
                onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun VoiceButton(
    label: String,
    listening: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val background = if (listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surface
    val foreground = if (listening) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .pressScale(interactionSource = interaction)
            .clip(RoundedCornerShape(999.dp))
            .background(background)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp))
            .clickable(interactionSource = interaction, role = Role.Button, onClick = onClick)
            .sizeIn(minHeight = 48.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MicGlyph(color = foreground)
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = foreground)
    }
}

/** Clean-room mic glyph drawn from simple geometry; no icon dependency. */
@Composable
private fun MicGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(18.dp)) {
        val stroke = 1.5.dp.toPx()
        val w = size.width
        val h = size.height
        // Capsule body.
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.36f, h * 0.06f),
            size = Size(w * 0.28f, h * 0.48f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
            style = Stroke(width = stroke),
        )
        // Cradle under the capsule.
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.22f, h * 0.32f),
            size = Size(w * 0.56f, h * 0.38f),
            style = Stroke(width = stroke),
        )
        // Stem and base.
        drawLine(color, Offset(w * 0.5f, h * 0.7f), Offset(w * 0.5f, h * 0.92f), stroke)
        drawLine(color, Offset(w * 0.34f, h * 0.92f), Offset(w * 0.66f, h * 0.92f), stroke)
    }
}
