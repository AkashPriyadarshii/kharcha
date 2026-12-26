package io.kharcha.nativeapp.quality

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * No-slop source check - the mechanical half of the STOP list in
 * docs/visual-direction.md and scratch/synthesis-frontend-10000x.md.
 *
 * HARD rules fail the build:
 * - no slop palette hexes (purple/indigo fingerprint)
 * - no astral emoji as UI content
 * - no gradients outside chart code
 * - no infinite loops outside the skeleton in KharchaComponents
 *
 * SOFT rules only report (radius inventory, marketing copy) so they can be
 * burned down without a red gate; promote them once clean.
 */
class NoSlopCheckTest {

    private val sourceRoot: File = sequenceOf("src/main/java", "app/src/main/java")
        .map(::File)
        .firstOrNull { it.isDirectory }
        ?: error("Cannot locate app main sources from ${File(".").absolutePath}")

    private val kotlinFiles: List<File> =
        sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private data class Hit(val file: String, val line: Int, val text: String) {
        override fun toString() = "$file:$line: ${text.trim()}"
    }

    private fun scan(pattern: Regex, allow: (File) -> Boolean = { false }): List<Hit> =
        kotlinFiles.filterNot(allow).flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (pattern.containsMatchIn(line)) {
                    Hit(file.relativeTo(sourceRoot).path, index + 1, line)
                } else {
                    null
                }
            }
        }

    @Test
    fun `no slop palette hexes`() {
        val hits = scan(Regex("0xFF(6366F1|8B5CF6|A855F7|7C3AED)", RegexOption.IGNORE_CASE))
        assertEquals("Slop palette found:\n${hits.joinToString("\n")}", 0, hits.size)
    }

    @Test
    fun `no astral emoji in ui`() {
        val hits = scan(Regex("[\\uD83C-\\uD83E][\\uDC00-\\uDFFF]"))
        assertEquals("Emoji as UI content found:\n${hits.joinToString("\n")}", 0, hits.size)
    }

    @Test
    fun `no gradients outside charts`() {
        // Explicit allowlist (1 occurrence each) for verified intentional gradients:
        // - LedgerScreen.kt: chip row scroll-fade mask (Brush.horizontalGradient)
        // - PulseScreen.kt: Pulse chart wave area fill (Brush.verticalGradient)
        val allowedOnce = listOf(
            "LedgerScreen.kt" to "Brush.horizontalGradient(",
            "PulseScreen.kt" to "Brush.verticalGradient(",
        )
        val remaining = scan(Regex("Brush\\.(linear|radial|sweep|horizontal|vertical)Gradient")).toMutableList()
        for ((fileName, marker) in allowedOnce) {
            val idx = remaining.indexOfFirst {
                it.file.substringAfterLast(File.separatorChar) == fileName && it.text.contains(marker)
            }
            if (idx >= 0) remaining.removeAt(idx)
        }
        assertEquals(
            "Gradient found (only allowlisted mask/chart sites permitted):\n${remaining.joinToString("\n")}",
            0,
            remaining.size,
        )
    }

    @Test
    fun `infinite animation only in skeleton`() {
        val hits = scan(Regex("infiniteRepeatable")) { it.name == "KharchaComponents.kt" }
        assertEquals("Infinite animation outside the skeleton:\n${hits.joinToString("\n")}", 0, hits.size)
    }

    @Test
    fun `soft - radius inventory`() {
        val radius = Regex("RoundedCornerShape\\((\\d+(?:\\.\\d+)?)\\.dp")
        val offenders = kotlinFiles.mapNotNull { file ->
            val values = file.readLines().flatMap { line ->
                radius.findAll(line).map { it.groupValues[1] }.toList()
            }
            if (values.size > 3) "${file.name}: ${values.size} radius literals (${values.distinct().joinToString()})" else null
        }
        println("Radius inventory (soft, burn down in W3):\n${offenders.joinToString("\n")}")
    }

    @Test
    fun `soft - marketing copy`() {
        val words = Regex("(?i)\\b(unlock|elevate|seamless|supercharge|effortless)\\b")
        val hits = scan(words)
        assertTrue("Soft report only", true)
        println("Marketing copy (soft):\n${hits.joinToString("\n")}")
    }
}
