package io.kharcha.nativeapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaHaptic
import io.kharcha.nativeapp.ui.design.KharchaMotion
import io.kharcha.nativeapp.ui.design.composeEasing
import io.kharcha.nativeapp.ui.design.rememberKharchaHaptics
import io.kharcha.nativeapp.ui.design.rememberReducedMotion
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Achievement-unlock celebration: the pure queue/persistence helpers, the
 * SettingsStore-backed "already celebrated" memory and the one-shot overlay.
 *
 * Every decision that can be reasoned about without a frame lives here as a
 * plain function ([celebrationQueue], [markCelebrated], [decodeCelebrated],
 * [encodeCelebrated], [confettiParticles]) so it is JVM-unit-testable; the
 * composables only animate and draw what those functions decide.
 */

/** Same store the achievements route already receives, compact comma-joined ids. */
const val ACHIEVEMENTS_CELEBRATED_SETTINGS_KEY = "achievements.celebrated.v1"

private const val CELEBRATED_SEPARATOR = ","
private const val MAX_CELEBRATED_IDS = 200
private const val MAX_ID_LENGTH = 64

/** Ids are catalogue slugs: letters, digits and `- _ .` only. */
private fun isCelebratableId(id: String): Boolean =
    id.isNotEmpty() &&
        id.length <= MAX_ID_LENGTH &&
        id.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }

/**
 * Ids that just unlocked but were never celebrated, in unlock order.
 *
 * The input order is stable (catalogue order from the rows), duplicates and
 * malformed ids are dropped, and anything already celebrated is excluded.
 */
fun celebrationQueue(unlockedIds: List<String>, celebratedIds: List<String>): List<String> {
    val celebrated = celebratedIds.map { it.trim() }.toSet()
    val queue = LinkedHashSet<String>()
    for (raw in unlockedIds) {
        val id = raw.trim()
        if (isCelebratableId(id) && id !in celebrated) queue += id
    }
    return queue.toList()
}

/** Merge one celebrated id into the persisted set, dropping junk and duplicates. */
fun markCelebrated(ids: List<String>, id: String): List<String> {
    val merged = LinkedHashSet<String>()
    ids.forEach { raw -> raw.trim().takeIf(::isCelebratableId)?.let(merged::add) }
    id.trim().takeIf(::isCelebratableId)?.let(merged::add)
    // The cap is a safety bound, not a product limit: keep the newest ids so a
    // fresh unlock is never the one dropped.
    return merged.toList().let { if (it.size > MAX_CELEBRATED_IDS) it.takeLast(MAX_CELEBRATED_IDS) else it }
}

/** Parse the compact stored string; junk entries and duplicates are discarded. */
fun decodeCelebrated(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val out = LinkedHashSet<String>()
    for (part in raw.split(CELEBRATED_SEPARATOR)) {
        if (out.size >= MAX_CELEBRATED_IDS) break
        val id = part.trim()
        if (isCelebratableId(id)) out += id
    }
    return out.toList()
}

/** Compact stored form; sanitizes through [decodeCelebrated] so junk never persists. */
fun encodeCelebrated(ids: List<String>): String =
    decodeCelebrated(ids.joinToString(CELEBRATED_SEPARATOR)).joinToString(CELEBRATED_SEPARATOR)

/**
 * Persistence for celebrated ids: [SettingsStore] when wired, otherwise an
 * in-memory fallback for previews and tests (same pattern as [AccountStore]).
 */
class AchievementCelebrationStore(private val settingsStore: SettingsStore?) {
    private val memory = MutableStateFlow<List<String>>(emptyList())

    suspend fun celebratedIds(): List<String> =
        if (settingsStore == null) {
            memory.value
        } else {
            decodeCelebrated(settingsStore.stringFlow(ACHIEVEMENTS_CELEBRATED_SETTINGS_KEY).first())
        }

    /** Record that [id] was shown; returns the sanitized set after the merge. */
    suspend fun markShown(id: String): List<String> {
        val next = markCelebrated(celebratedIds(), id)
        if (settingsStore == null) {
            memory.value = next
        } else {
            settingsStore.setString(ACHIEVEMENTS_CELEBRATED_SETTINGS_KEY, encodeCelebrated(next))
        }
        return next
    }
}

/** One deterministic confetti piece; all geometry is a fraction of the canvas. */
data class ConfettiParticle(
    val xStart: Float,
    val yStart: Float,
    val fall: Float,
    val drift: Float,
    val size: Float,
    val colorIndex: Int,
    val spinDegrees: Float,
    val aspect: Float,
)

/**
 * Seeded confetti pieces, 40-60 of them. The same seed always yields the same
 * pieces so a recomposition cannot reshuffle the burst; [count] is clamped to
 * the intended density band.
 */
fun confettiParticles(seed: Int, count: Int = 48): List<ConfettiParticle> {
    val safeCount = count.coerceIn(40, 60)
    val random = Random(seed)
    return List(safeCount) {
        ConfettiParticle(
            xStart = random.nextFloat(),
            yStart = -0.15f - random.nextFloat() * 0.35f,
            fall = 1.1f + random.nextFloat() * 0.5f,
            drift = (random.nextFloat() - 0.5f) * 0.4f,
            size = 0.012f + random.nextFloat() * 0.018f,
            colorIndex = random.nextInt(5),
            spinDegrees = (random.nextFloat() - 0.5f) * 720f,
            aspect = 0.4f + random.nextFloat() * 0.8f,
        )
    }
}

/**
 * Full-screen dim overlay with a celebratory card for one unlocked [row].
 *
 * Confetti is skipped when the system animator duration scale is zero; the
 * progress bar still reaches its final value so the card never looks
 * half-finished.
 */
@Composable
fun AchievementCelebrationOverlay(
    row: AchievementRow,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val haptics = rememberKharchaHaptics()
    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.error,
        MaterialTheme.colorScheme.primaryContainer,
    )
    val particles = remember(row.id) { confettiParticles(seed = row.id.hashCode()) }
    val confettiProgress = remember(row.id) { Animatable(0f) }
    val barProgress = remember(row.id) { Animatable(0f) }
    val cardEnter = remember(row.id) { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(row.id, reducedMotion) {
        haptics.perform(KharchaHaptic.Success)
        if (reducedMotion) {
            cardEnter.snapTo(1f)
            barProgress.snapTo(1f)
        } else {
            launch {
                cardEnter.animateTo(
                    1f,
                    spring(dampingRatio = 0.78f, stiffness = 380f),
                )
            }
            launch {
                confettiProgress.animateTo(
                    1f,
                    tween(
                        durationMillis = KharchaMotion.durationMillis(
                            KharchaMotion.Duration.Celebration,
                            reducedMotion,
                        ),
                        easing = LinearEasing,
                    ),
                )
            }
            barProgress.animateTo(
                1f,
                tween(
                    durationMillis = KharchaMotion.durationMillis(
                        KharchaMotion.Duration.Long,
                        reducedMotion,
                    ),
                    easing = KharchaMotion.Easing.Decelerate.composeEasing,
                ),
            )
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        // Scrim: dims the screen and swallows taps so the list underneath is inert.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f * cardEnter.value.coerceIn(0f, 1f)))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                },
        )
        if (!reducedMotion) {
            ConfettiCanvas(
                particles = particles,
                progress = { confettiProgress.value },
                palette = palette,
            )
        }
        KharchaCard(
            modifier = Modifier
                .padding(24.dp)
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .graphicsLayer {
                    val t = cardEnter.value
                    val scale = 0.95f + 0.05f * t
                    scaleX = scale
                    scaleY = scale
                    alpha = t.coerceIn(0f, 1f)
                },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TrophyTile()
                Text(
                    text = "ACHIEVEMENT UNLOCKED",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = row.blurb,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CelebrationProgressBar(
                    fraction = barProgress.value,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("Continue")
                }
            }
        }
    }
}

@Composable
private fun ConfettiCanvas(
    particles: List<ConfettiParticle>,
    progress: () -> Float,
    palette: List<Color>,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val t = progress().coerceIn(0f, 1f)
        if (t <= 0f || palette.isEmpty()) return@Canvas
        val fade = 1f - ((t - 0.6f) / 0.4f).coerceIn(0f, 1f)
        val width = size.width
        val height = size.height
        particles.forEach { piece ->
            val x = (piece.xStart + piece.drift * t) * width
            val y = (piece.yStart + piece.fall * t) * height
            val pieceWidth = width * piece.size
            val pieceHeight = pieceWidth * piece.aspect
            rotate(degrees = piece.spinDegrees * t, pivot = Offset(x, y)) {
                drawRect(
                    color = palette[piece.colorIndex % palette.size].copy(alpha = fade),
                    topLeft = Offset(x - pieceWidth / 2f, y - pieceHeight / 2f),
                    size = Size(pieceWidth, pieceHeight),
                )
            }
        }
    }
}

@Composable
private fun TrophyTile() {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = TrophyIcon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(30.dp),
        )
    }
}

/** Hand-drawn trophy: bowl, two handles, stem and base - no emoji, no assets. */
private val TrophyIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "KharchaTrophy",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(6f, 4f)
            lineTo(18f, 4f)
            lineTo(18f, 9f)
            quadTo(18f, 13.5f, 13f, 14.2f)
            lineTo(13f, 17f)
            lineTo(17f, 17f)
            lineTo(17f, 19f)
            lineTo(7f, 19f)
            lineTo(7f, 17f)
            lineTo(11f, 17f)
            lineTo(11f, 14.2f)
            quadTo(6f, 13.5f, 6f, 9f)
            close()
        }
        path(fill = SolidColor(Color.Black)) {
            // Left handle.
            moveTo(6f, 5.5f)
            lineTo(4f, 5.5f)
            lineTo(4f, 8f)
            quadTo(4f, 10.8f, 6.6f, 11.4f)
            lineTo(6.6f, 10f)
            quadTo(5.2f, 9.5f, 5.2f, 8f)
            lineTo(5.2f, 6.7f)
            lineTo(6f, 6.7f)
            close()
            // Right handle.
            moveTo(18f, 5.5f)
            lineTo(20f, 5.5f)
            lineTo(20f, 8f)
            quadTo(20f, 10.8f, 17.4f, 11.4f)
            lineTo(17.4f, 10f)
            quadTo(18.8f, 9.5f, 18.8f, 8f)
            lineTo(18.8f, 6.7f)
            lineTo(18f, 6.7f)
            close()
        }
    }.build()
}

@Composable
private fun CelebrationProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}
