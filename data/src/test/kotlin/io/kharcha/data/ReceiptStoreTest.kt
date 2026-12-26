package io.kharcha.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the receipt path/mime/size rules. The Android-backed
 * [ReceiptStore] class is not instantiated here: its storage rules are all in
 * the pure helpers, so no ContentResolver or device is needed.
 */
class ReceiptStoreTest {

    @Test
    fun `relative path uses the decimal transaction id and mime extension`() {
        assertEquals("7.jpg", receiptRelativePath(7L, "image/jpeg"))
        assertEquals("7.png", receiptRelativePath(7L, "image/png; charset=binary"))
        assertEquals("7.webp", receiptRelativePath(7L, "IMAGE/WEBP"))
        assertNull(receiptRelativePath(7L, "application/pdf"))
        assertNull(receiptRelativePath(7L, null))
    }

    @Test
    fun `mime normalization accepts params and the jpg alias but rejects non-images`() {
        assertEquals("image/jpeg", normalizeReceiptMime(" image/jpg "))
        assertEquals("image/png", normalizeReceiptMime("image/png;name=a.png"))
        assertNull(normalizeReceiptMime("text/plain"))
        assertNull(normalizeReceiptMime("image/svg+xml"))
        assertNull(normalizeReceiptMime(""))
        assertNull(normalizeReceiptMime(null))
    }

    @Test
    fun `path sanitizer rejects traversal, absolute paths, unknown extensions and control chars`() {
        assertEquals("1.jpg", sanitizeReceiptRelativePath(" 1.jpg "))
        assertEquals("42.webp", sanitizeReceiptRelativePath("42.webp"))
        assertNull(sanitizeReceiptRelativePath("../1.jpg"))
        assertNull(sanitizeReceiptRelativePath("1.jpg/../2.jpg"))
        assertNull(sanitizeReceiptRelativePath("/1.jpg"))
        assertNull(sanitizeReceiptRelativePath("receipts/1.jpg"))
        assertNull(sanitizeReceiptRelativePath("1\\jpg"))
        assertNull(sanitizeReceiptRelativePath("0.jpg"))
        assertNull(sanitizeReceiptRelativePath("01.jpg"))
        assertNull(sanitizeReceiptRelativePath("1.svg"))
        assertNull(sanitizeReceiptRelativePath("1.jpg\u0000"))
        assertNull(sanitizeReceiptRelativePath("1"))
        assertNull(sanitizeReceiptRelativePath("9".repeat(121) + ".jpg"))
        assertNull(sanitizeReceiptRelativePath(null))
    }

    @Test
    fun `ref sanitizer requires the path to match the id and mime`() {
        val ref = sanitizeReceiptRef(12L, "12.png", "image/png")
        assertEquals(ReceiptRef("12.png", "image/png"), ref)
        assertNull(sanitizeReceiptRef(12L, "13.png", "image/png"))
        assertNull(sanitizeReceiptRef(12L, "12.jpg", "image/png"))
        assertNull(sanitizeReceiptRef(12L, "12.png", "image/jpeg"))
        assertNull(sanitizeReceiptRef(12L, "12.svg", "image/svg+xml"))
        assertNull(sanitizeReceiptRef(0L, "0.png", "image/png"))
    }

    @Test
    fun `index round trip is sorted and drops junk`() {
        val text = listOf(
            "2\t2.png\timage/png",
            "1\t1.jpg\timage/jpeg",
            "2\t3.png\timage/png", // path does not match id: dropped
            "3\t3.png\timage/jpeg", // mime does not match ext: dropped
            "4\t../4.png\timage/png",
            "not an index line",
            "",
        ).joinToString("\n")

        val parsed = parseReceiptIndex(text)
        assertEquals(
            mapOf(
                1L to ReceiptRef("1.jpg", "image/jpeg"),
                2L to ReceiptRef("2.png", "image/png"),
            ),
            parsed,
        )
        assertEquals(
            "1\t1.jpg\timage/jpeg\n2\t2.png\timage/png\n",
            serializeReceiptIndex(parsed),
        )
        assertTrue(parseReceiptIndex(null).isEmpty())
    }

    @Test
    fun `copy enforces the byte cap exactly`() {
        val exact = ByteArrayOutputStream()
        assertEquals(4L, copyReceiptStream(ByteArrayInputStream("abcd".toByteArray()), exact, 4L))
        assertEquals("abcd", exact.toString("UTF-8"))

        val over = ByteArrayOutputStream()
        assertNull(copyReceiptStream(ByteArrayInputStream("abcde".toByteArray()), over, 4L))
        assertEquals(0, over.size())

        val empty = ByteArrayOutputStream()
        assertEquals(0L, copyReceiptStream(ByteArrayInputStream(ByteArray(0)), empty, 4L))
        assertEquals(0, empty.size())
    }

    @Test
    fun `attach then cancel deletes the new receipt`() {
        val attached = ReceiptRef("7.png", "image/png")
        assertEquals(
            ReceiptChangePlan(delete = listOf("7.png")),
            receiptRevertPlan(ReceiptChange(original = null, current = attached, dirty = true)),
        )
    }

    @Test
    fun `replace then cancel deletes the new receipt and restores the original`() {
        val original = ReceiptRef("7.jpg", "image/jpeg")
        val replaced = ReceiptRef("7.png", "image/png")
        assertEquals(
            ReceiptChangePlan(delete = listOf("7.png"), restore = listOf("7.jpg")),
            receiptRevertPlan(ReceiptChange(original, replaced, dirty = true)),
        )
    }

    @Test
    fun `attach then save keeps the new receipt`() {
        val attached = ReceiptRef("7.png", "image/png")
        assertEquals(
            ReceiptChangePlan(),
            receiptCommitPlan(ReceiptChange(original = null, current = attached, dirty = true)),
        )
    }

    @Test
    fun `replace then save deletes the superseded original`() {
        val original = ReceiptRef("7.jpg", "image/jpeg")
        val replaced = ReceiptRef("7.png", "image/png")
        assertEquals(
            ReceiptChangePlan(delete = listOf("7.jpg")),
            receiptCommitPlan(ReceiptChange(original, replaced, dirty = true)),
        )
        // Same path, new bytes: commit keeps the file, cancel still restores it.
        assertEquals(
            ReceiptChangePlan(),
            receiptCommitPlan(ReceiptChange(original, original, dirty = true)),
        )
        assertEquals(
            ReceiptChangePlan(restore = listOf("7.jpg")),
            receiptRevertPlan(ReceiptChange(original, original, dirty = true)),
        )
    }

    @Test
    fun `no-op change plans do nothing`() {
        val ref = ReceiptRef("7.jpg", "image/jpeg")
        assertEquals(ReceiptChangePlan(), receiptCommitPlan(ReceiptChange(ref, ref)))
        assertEquals(ReceiptChangePlan(), receiptRevertPlan(ReceiptChange(ref, ref)))
        assertEquals(ReceiptChangePlan(), receiptCommitPlan(ReceiptChange(null, null)))
        assertEquals(ReceiptChangePlan(), receiptRevertPlan(ReceiptChange(null, null)))
    }
}
