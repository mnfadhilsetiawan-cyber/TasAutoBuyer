package com.tas.autobuyer.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tas.autobuyer.data.NormRect
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

class VisualDetector {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private fun cropNormalized(src: Bitmap, rect: NormRect): Bitmap {
        val left = (rect.left.coerceIn(0f, 0.98f) * src.width).toInt()
        val top = (rect.top.coerceIn(0f, 0.98f) * src.height).toInt()
        val right = (rect.right.coerceIn(left.toFloat() / src.width + 0.02f, 1f) * src.width).toInt()
        val bottom = (rect.bottom.coerceIn(top.toFloat() / src.height + 0.02f, 1f) * src.height).toInt()
        val w = (right - left).coerceAtLeast(16)
        val h = (bottom - top).coerceAtLeast(16)
        return Bitmap.createBitmap(
            src,
            left.coerceAtMost(src.width - w),
            top.coerceAtMost(src.height - h),
            w,
            h
        )
    }

    suspend fun readText(src: Bitmap, rect: NormRect): String {
        val cropped = cropNormalized(src, rect)
        return try {
            suspendCancellableCoroutine { cont ->
                val img = InputImage.fromBitmap(cropped, 0)
                recognizer.process(img)
                    .addOnSuccessListener { result ->
                        if (cont.isActive) cont.resume(result.text.trim())
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume("")
                    }
            }
        } finally {
            if (cropped !== src && !cropped.isRecycled) cropped.recycle()
        }
    }

    /**
     * Ekstraksi angka unit secara ketat (1..99), menghindari salah baca angka harga/mata uang.
     */
    suspend fun readUnitQuantity(src: Bitmap, rect: NormRect): Int? {
        val raw = readText(src, rect)
        if (raw.isBlank()) return null

        // Buang token yang tampak seperti nominal uang besar (mengandung koma/titik ribuan)
        val cleaned = raw
            .replace("\n", " ")
            .replace(Regex("[$€£Rp]+", RegexOption.IGNORE_CASE), "")
            .trim()

        // Cari bilangan bulat standalone yang bukan bagian dari angka ribuan
        val exactMatches = Regex("(?<![\\d.,])(\\d{1,2})(?![\\d.,])")
            .findAll(cleaned)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in 1..99 }
            .toList()

        return if (exactMatches.size == 1) exactMatches.first() else null
    }

    fun matchesAnyKeyword(text: String, csvKeywords: String): Boolean {
        if (text.isBlank()) return false
        val lower = text.lowercase()
        return csvKeywords
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .any { lower.contains(it) }
    }

    /**
     * Hitung rasio perbedaan luminansi (0f..1f) pada area tertentu untuk deteksi perubahan halaman / popup.
     */
    fun regionDelta(before: Bitmap, after: Bitmap, rect: NormRect): Float {
        if (before.width != after.width || before.height != after.height) return 1f
        val c1 = cropNormalized(before, rect)
        val c2 = cropNormalized(after, rect)
        return try {
            val s1 = Bitmap.createScaledBitmap(c1, 24, 24, false)
            val s2 = Bitmap.createScaledBitmap(c2, 24, 24, false)
            var totalDiff = 0.0
            for (y in 0 until 24) {
                for (x in 0 until 24) {
                    val p1 = s1.getPixel(x, y)
                    val p2 = s2.getPixel(x, y)
                    val l1 = 0.299 * Color.red(p1) + 0.587 * Color.green(p1) + 0.114 * Color.blue(p1)
                    val l2 = 0.299 * Color.red(p2) + 0.587 * Color.green(p2) + 0.114 * Color.blue(p2)
                    totalDiff += abs(l1 - l2) / 255.0
                }
            }
            s1.recycle()
            s2.recycle()
            (totalDiff / (24 * 24)).toFloat()
        } finally {
            c1.recycle()
            c2.recycle()
        }
    }

    fun close() {
        recognizer.close()
    }
}
