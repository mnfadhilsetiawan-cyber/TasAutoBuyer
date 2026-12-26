package com.tas.autobuyer.engine

import android.content.Context
import android.graphics.Bitmap
import com.tas.autobuyer.data.*
import com.tas.autobuyer.service.NotificationHelper
import com.tas.autobuyer.service.ScreenCaptureService
import com.tas.autobuyer.service.TasAccessibilityService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class AutomationEngine(private val context: Context) {

    companion object {
        @Volatile
        private var instance: AutomationEngine? = null

        fun getInstance(context: Context): AutomationEngine =
            instance ?: synchronized(this) {
                instance ?: AutomationEngine(context.applicationContext).also { instance = it }
            }
    }

    val store = PrefsStore(context)
    private val detector = VisualDetector()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var job: Job? = null
    @Volatile
    private var paused = false

    private val _snapshot = MutableStateFlow(
        DashboardSnapshot(
            targetTotal = store.loadSettings().targetTotal,
            totalBought = store.loadTotalBought(),
            successfulTx = store.loadSuccessfulTx(),
            history = store.loadHistory()
        )
    )
    val snapshot: StateFlow<DashboardSnapshot> = _snapshot.asStateFlow()

    fun refreshTargetFromSettings() {
        val s = store.loadSettings()
        _snapshot.update { it.copy(targetTotal = s.targetTotal) }
    }

    fun resetProgress() {
        if (_snapshot.value.isRunning) return
        store.saveSessionStats(0, 0)
        _snapshot.update {
            it.copy(
                state = AutomationState.IDLE,
                totalBought = 0,
                successfulTx = 0,
                lastError = null,
                lastDetectedQty = null,
                statusMessage = "Progres direset"
            )
        }
    }

    fun clearHistory() {
        store.saveHistory(emptyList())
        _snapshot.update { it.copy(history = emptyList()) }
    }

    fun start() {
        if (job?.isActive == true) return
        val a11y = TasAccessibilityService.instance
        if (a11y == null) {
            fail("Accessibility Service belum aktif. Aktifkan di Pengaturan Android.", false)
            return
        }
        if (!ScreenCaptureService.isReady.value) {
            fail("Tangkapan layar (MediaProjection) belum aktif. Izinkan dulu di Dashboard.", false)
            return
        }

        val settings = store.loadSettings()
        val calib = store.loadCalibration()
        if (!calib.isCalibrated) {
            fail("Koordinat belum dikalibrasi. Jalankan Mode Kalibrasi terlebih dahulu.", false)
            return
        }

        paused = false
        _snapshot.update {
            it.copy(
                isRunning = true,
                isPaused = false,
                targetTotal = settings.targetTotal,
                lastError = null,
                state = AutomationState.OPENING_MARKET,
                statusMessage = "Memulai siklus pembelian..."
            )
        }

        job = scope.launch {
            runLoop(a11y, settings, calib)
        }
    }

    fun pause() {
        if (!_snapshot.value.isRunning || paused) return
        paused = true
        _snapshot.update {
            it.copy(isPaused = true, state = AutomationState.PAUSED, statusMessage = "Dijeda oleh pengguna")
        }
    }

    fun resume() {
        if (!_snapshot.value.isRunning || !paused) return
        paused = false
        _snapshot.update { it.copy(isPaused = false, statusMessage = "Melanjutkan otomatisasi...") }
    }

    fun stop() {
        paused = false
        job?.cancel()
        job = null
        _snapshot.update {
            it.copy(
                isRunning = false,
                isPaused = false,
                state = AutomationState.IDLE,
                statusMessage = "Dihentikan oleh pengguna"
            )
        }
    }

    private suspend fun awaitIfPaused() {
        while (paused && currentCoroutineContext().isActive) {
            delay(200)
        }
    }

    private fun updateState(state: AutomationState, message: String, detectedQty: Int? = _snapshot.value.lastDetectedQty) {
        _snapshot.update {
            it.copy(state = state, statusMessage = message, lastDetectedQty = detectedQty)
        }
    }

    private suspend fun verifyForegroundApp(settings: BotSettings) {
        if (settings.targetPackageName.isBlank()) return
        val pkg = TasAccessibilityService.currentPackage
        if (pkg.isNotBlank() && pkg != settings.targetPackageName) {
            // Tunggu sejenak agar notifikasi sistem transien tidak memicu false stop
            delay(1200)
            val recheck = TasAccessibilityService.currentPackage
            if (recheck != settings.targetPackageName) {
                throw BotException("Aplikasi aktif berpindah ke '$recheck'. Proses dihentikan demi keamanan.")
            }
        }
    }

    private fun captureFrameOrThrow(): Bitmap =
        ScreenCaptureService.captureLatestFrame()
            ?: throw BotException("Frame layar tidak tersedia. Pastikan izin Screen Capture masih aktif.")

    private suspend fun runLoop(
        a11y: TasAccessibilityService,
        settings: BotSettings,
        calib: CalibrationConfig
    ) {
        try {
            while (currentCoroutineContext().isActive) {
                awaitIfPaused()
                val remaining = _snapshot.value.remaining
                if (remaining <= 0) {
                    _snapshot.update {
                        it.copy(
                            isRunning = false,
                            isPaused = false,
                            state = AutomationState.COMPLETED,
                            statusMessage = "Target ${_snapshot.value.targetTotal} unit tercapai!"
                        )
                    }
                    NotificationHelper.postAlert(
                        context,
                        "TAS AUTO BUYER Selesai",
                        "Berhasil membeli ${_snapshot.value.totalBought} unit (${_snapshot.value.successfulTx} transaksi)."
                    )
                    return
                }

                val cycleStart = System.currentTimeMillis()
                val batchTarget = minOf(settings.unitsPerTransaction.coerceIn(1, 30), remaining)

                // 1. Membuka menu Market
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.OPENING_MARKET, "Langkah 1: Deteksi & buka Market")
                openMarketStep(a11y, settings, calib)

                // 2. Memilih jenis pesawat yang ditentukan pengguna
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.SELECTING_AIRCRAFT, "Langkah 2: Memilih ${settings.selectedAircraft.name}")
                selectAircraftStep(a11y, settings, calib)

                // 3. Menggulir layar ke bawah menuju bagian jumlah pembelian
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.SCROLLING_TO_QTY, "Langkah 3: Gulir ke jumlah pembelian")
                scrollToQuantityStep(a11y, settings, calib)

                // 4. Menekan tombol (+) sampai jumlah mencapai target batch (maks 30)
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.ADJUSTING_QTY, "Langkah 4: Mengatur jumlah ke $batchTarget unit")
                adjustQuantityStep(a11y, settings, calib, batchTarget)

                // 5. Memastikan jumlah benar-benar sesuai target batch (verifikasi ganda)
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.VERIFYING_QTY, "Langkah 5: Verifikasi ganda $batchTarget unit")
                verifyExactQuantityOrThrow(calib, batchTarget)

                // 6. Menekan tombol BUY satu kali
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.PRESSING_BUY, "Langkah 6: Menekan tombol BUY (1×)")
                val beforeBuy = captureFrameOrThrow()
                if (!a11y.tapNormalized(calib.buyBtn, settings.gestureDurationMs)) {
                    beforeBuy.recycle()
                    throw BotException("Gestur BUY gagal dikirim oleh AccessibilityService.")
                }

                // 7. Menunggu transaksi selesai & wajib terkonfirmasi sebelum dicatat berhasil
                awaitIfPaused()
                updateState(AutomationState.WAITING_TX_CONFIRM, "Langkah 7: Menunggu konfirmasi transaksi...")
                val confirmed = waitForTransactionConfirmation(beforeBuy, settings, calib)
                beforeBuy.recycle()
                if (!confirmed) {
                    throw BotException("Transaksi tidak terkonfirmasi dalam ${settings.txWaitTimeoutMs / 1000} detik. Pembelian tidak dicatat berhasil.")
                }

                // Catat keberhasilan HANYA setelah konfirmasi nyata
                val dur = System.currentTimeMillis() - cycleStart
                val newBought = _snapshot.value.totalBought + batchTarget
                val newTx = _snapshot.value.successfulTx + 1
                val entry = PurchaseLogEntry(
                    id = System.currentTimeMillis(),
                    timestampMillis = System.currentTimeMillis(),
                    aircraftName = settings.selectedAircraft.name,
                    quantity = batchTarget,
                    success = true,
                    note = "Terkonfirmasi",
                    durationMs = dur
                )
                val updatedHistory = listOf(entry) + _snapshot.value.history
                store.saveSessionStats(newBought, newTx)
                store.saveHistory(updatedHistory)
                _snapshot.update {
                    it.copy(
                        totalBought = newBought,
                        successfulTx = newTx,
                        history = updatedHistory,
                        statusMessage = "Transaksi #$newTx sukses (+$batchTarget unit)"
                    )
                }

                // 8. Kembali ke menu awal game
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.RETURNING_HOME, "Langkah 8: Kembali ke menu awal")
                returnHomeStep(a11y, settings, calib)

                // 9. Menunggu tampilan pesawat muncul
                awaitIfPaused()
                updateState(AutomationState.WAITING_AIRCRAFT_POPUP, "Langkah 9: Menunggu tampilan pesawat")
                waitForAircraftShowcase(settings, calib)

                // 10. Menutup tampilan pesawat (lanjut siklus 11-12 pada iterasi berikutnya)
                awaitIfPaused()
                verifyForegroundApp(settings)
                updateState(AutomationState.CLOSING_AIRCRAFT_POPUP, "Langkah 10: Menutup tampilan pesawat")
                closeAircraftShowcase(a11y, settings, calib)

                delay(350)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (be: BotException) {
            logFailure(settings.selectedAircraft.name, be.message ?: "Error tidak dikenal")
            fail(be.message ?: "Error tidak dikenal", true)
        } catch (e: Exception) {
            val msg = "Kesalahan sistem: ${e.message ?: e.javaClass.simpleName}"
            logFailure(settings.selectedAircraft.name, msg)
            fail(msg, true)
        }
    }

    private suspend fun openMarketStep(
        a11y: TasAccessibilityService,
        settings: BotSettings,
        calib: CalibrationConfig
    ) {
        val before = captureFrameOrThrow()
        try {
            // Cek dulu apakah sudah di halaman Market
            val curMarketText = detector.readText(before, calib.marketIndicatorRect)
            if (detector.matchesAnyKeyword(curMarketText, calib.marketKeyword) &&
                !detector.matchesAnyKeyword(detector.readText(before, calib.homeIndicatorRect), calib.homeKeyword)
            ) {
                return
            }

            // Coba cari node native dulu, fallback ke OCR pada homeIndicatorRect
            val nodeBounds = a11y.findNodeBoundsByText("Market")
            val foundByOcr = if (nodeBounds == null) {
                val homeText = detector.readText(before, calib.homeIndicatorRect)
                detector.matchesAnyKeyword(homeText, calib.homeKeyword)
            } else true

            if (!foundByOcr) {
                throw BotException("Tombol Market tidak terdeteksi di menu awal. Klik dibatalkan.")
            }

            val tapped = if (nodeBounds != null) {
                a11y.tapPixelRectCenter(nodeBounds, settings.gestureDurationMs)
            } else {
                a11y.tapNormalized(calib.marketBtn, settings.gestureDurationMs)
            }
            if (!tapped) throw BotException("Gagal mengirim klik pada tombol Market.")

            // Verifikasi halaman berpindah ke Market
            val ok = pollUntil(settings.pageWaitTimeoutMs) {
                val after = captureFrameOrThrow()
                try {
                    val mText = detector.readText(after, calib.marketIndicatorRect)
                    val delta = detector.regionDelta(before, after, calib.showcaseRect)
                    detector.matchesAnyKeyword(mText, calib.marketKeyword) || delta > 0.14f
                } finally {
                    after.recycle()
                }
            }
            if (!ok) throw BotException("Halaman Market tidak terbuka setelah menunggu batas waktu.")
        } finally {
            before.recycle()
        }
    }

    private suspend fun selectAircraftStep(
        a11y: TasAccessibilityService,
        settings: BotSettings,
        calib: CalibrationConfig
    ) {
        // Opsional gulir daftar Market jika pesawat berada di bawah
        repeat(settings.selectedAircraft.listScrollCount.coerceIn(0, 8)) {
            awaitIfPaused()
            a11y.swipeNormalized(calib.scrollStart, calib.scrollEnd, settings.scrollDurationMs)
            delay(450)
        }

        val before = captureFrameOrThrow()
        try {
            // Verifikasi teks pesawat terlihat di area layar jika user mengisi kata kunci spesifik
            val key = settings.selectedAircraft.ocrKeyword
            val cardArea = NormRect(
                (calib.aircraftCard.x - 0.35f).coerceAtLeast(0f),
                (calib.aircraftCard.y - 0.14f).coerceAtLeast(0f),
                (calib.aircraftCard.x + 0.35f).coerceAtMost(1f),
                (calib.aircraftCard.y + 0.14f).coerceAtMost(1f)
            )
            var matched = false
            repeat(settings.maxRetries) {
                val frame = captureFrameOrThrow()
                val text = try {
                    detector.readText(frame, cardArea)
                } finally {
                    frame.recycle()
                }
                if (detector.matchesAnyKeyword(text, key)) {
                    matched = true
                    return@repeat
                }
                delay(400)
            }
            if (!matched) {
                throw BotException("Jenis pesawat '${settings.selectedAircraft.name}' ($key) tidak ditemukan di area kalibrasi.")
            }

            if (!a11y.tapNormalized(calib.aircraftCard, settings.gestureDurationMs)) {
                throw BotException("Gagal mengetuk kartu pesawat.")
            }

            val changed = pollUntil(settings.pageWaitTimeoutMs) {
                val after = captureFrameOrThrow()
                try {
                    detector.regionDelta(before, after, calib.showcaseRect) > 0.10f
                } finally {
                    after.recycle()
                }
            }
            if (!changed) throw BotException("Halaman detail pesawat tidak terbuka.")
        } finally {
            before.recycle()
        }
    }

    private suspend fun scrollToQuantityStep(
        a11y: TasAccessibilityService,
        settings: BotSettings,
        calib: CalibrationConfig
    ) {
        repeat(settings.maxRetries + 1) { attempt ->
            awaitIfPaused()
            val frame = captureFrameOrThrow()
            val qty = try {
                detector.readUnitQuantity(frame, calib.qtyReadRect)
            } finally {
                frame.recycle()
            }
            if (qty != null) {
                updateState(AutomationState.SCROLLING_TO_QTY, "Bagian jumlah ditemukan ($qty unit)", qty)
                return
            }
            if (attempt < settings.maxRetries) {
                a11y.swipeNormalized(calib.scrollStart, calib.scrollEnd, settings.scrollDurationMs)
                delay(550)
            }
        }
        throw BotException("Bagian jumlah pembelian tidak terdeteksi setelah menggulir layar.")
    }

    private suspend fun adjustQuantityStep(
        a11y: TasAccessibilityService,
        settings: BotSettings,
        calib: CalibrationConfig,
        batchTarget: Int
    ) {
        var stagnantReads = 0
        var unreadableReads = 0
        var lastQty: Int? = null
        val maxTaps = batchTarget + 6

        repeat(maxTaps) {
            awaitIfPaused()
            verifyForegroundApp(settings)
            val frame = captureFrameOrThrow()
            val qty = try {
                detector.readUnitQuantity(frame, calib.qtyReadRect)
            } finally {
                frame.recycle()
            }

            if (qty == null) {
                unreadableReads++
                if (unreadableReads >= 4) {
                    throw BotException("Angka jumlah unit gagal terbaca OCR berulang kali. Klik (+) dihentikan.")
                }
                delay(280)
                return@repeat
            }

            unreadableReads = 0
            updateState(AutomationState.ADJUSTING_QTY, "Jumlah terbaca: $qty / $batchTarget unit", qty)

            when {
                qty > batchTarget -> throw BotException(
                    "Jumlah terbaca ($qty) melebihi target batch ($batchTarget)! Pembelian dibatalkan demi keamanan."
                )
                qty == batchTarget -> return
                else -> {
                    if (lastQty == qty) {
                        stagnantReads++
                        if (stagnantReads >= 3) {
                            throw BotException("Angka tidak berubah setelah menekan (+). Cek kalibrasi tombol (+).")
                        }
                    } else {
                        stagnantReads = 0
                    }
                    lastQty = qty
                    if (!a11y.tapNormalized(calib.plusBtn, settings.gestureDurationMs)) {
                        throw BotException("Gagal mengetuk tombol (+).")
                    }
                    delay(settings.tapDelayMs)
                }
            }
        }
        throw BotException("Batas ketukan (+) terlampaui sebelum mencapai $batchTarget unit.")
    }

    private suspend fun verifyExactQuantityOrThrow(calib: CalibrationConfig, expected: Int) {
        delay(260)
        repeat(2) { checkIndex ->
            val frame = captureFrameOrThrow()
            val qty = try {
                detector.readUnitQuantity(frame, calib.qtyReadRect)
            } finally {
                frame.recycle()
            }
            if (qty != expected) {
                throw BotException(
                    "Verifikasi #${checkIndex + 1} gagal: terbaca $qty, seharusnya tepat $expected unit. Tombol BUY tidak ditekan."
                )
            }
            delay(180)
        }
    }

    private suspend fun waitForTransactionConfirmation(
        beforeBuy: Bitmap,
        settings: BotSettings,
        calib: CalibrationConfig
    ): Boolean {
        return pollUntil(settings.txWaitTimeoutMs, intervalMs = 450) {
            val frame = captureFrameOrThrow()
            try {
                val txText = detector.readText(frame, calib.txConfirmRect)
                val keywordOk = detector.matchesAnyKeyword(txText, calib.txSuccessKeyword)
                val visualChanged = detector.regionDelta(beforeBuy, frame, calib.txConfirmRect) > 0.22f
                // Wajib kata kunci transaksi jika OCR mendeteksi teks, bukan asumsi perubahan kecil
                keywordOk || (txText.isBlank() && visualChanged)
            } finally {
                frame.recycle()
            }
        }
    }

    private suspend fun returnHomeStep(
        a11y: TasAccessibilityService,
        settings: BotSettings,
        calib: CalibrationConfig
    ) {
        repeat(3) {
            awaitIfPaused()
            if (settings.useSystemBackForHome) {
                a11y.pressSystemBack()
            } else {
                a11y.tapNormalized(calib.backOrHomeBtn, settings.gestureDurationMs)
            }
            val backHome = pollUntil(settings.pageWaitTimeoutMs / 2) {
                val frame = captureFrameOrThrow()
                try {
                    val hText = detector.readText(frame, calib.homeIndicatorRect)
                    detector.matchesAnyKeyword(hText, calib.homeKeyword)
                } finally {
                    frame.recycle()
                }
            }
            if (backHome) return
        }
        throw BotException("Tidak dapat mendeteksi kembalinya halaman menu awal game.")
    }

    private suspend fun waitForAircraftShowcase(settings: BotSettings, calib: CalibrationConfig) {
        val base = captureFrameOrThrow()
        try {
            val appeared = pollUntil(settings.showcaseTimeoutMs, intervalMs = 450) {
                val frame = captureFrameOrThrow()
                try {
                    val text = detector.readText(frame, calib.showcaseRect)
                    detector.matchesAnyKeyword(text, calib.showcaseKeyword) ||
                        detector.regionDelta(base, frame, calib.showcaseRect) > 0.16f
                } finally {
                    frame.recycle()
                }
            }
            if (!appeared) {
                throw BotException("Tampilan pesawat di menu awal tidak terdeteksi dalam batas waktu.")
            }
        } finally {
            base.recycle()
        }
    }

    private suspend fun closeAircraftShowcase(
        a11y: TasAccessibilityService,
        settings: BotSettings,
        calib: CalibrationConfig
    ) {
        val before = captureFrameOrThrow()
        try {
            a11y.tapNormalized(calib.closeShowcaseBtn, settings.gestureDurationMs)
            val closed = pollUntil(settings.pageWaitTimeoutMs) {
                val after = captureFrameOrThrow()
                try {
                    val hText = detector.readText(after, calib.homeIndicatorRect)
                    detector.matchesAnyKeyword(hText, calib.homeKeyword) ||
                        detector.regionDelta(before, after, calib.showcaseRect) > 0.12f
                } finally {
                    after.recycle()
                }
            }
            if (!closed) throw BotException("Tampilan pesawat gagal ditutup.")
        } finally {
            before.recycle()
        }
    }

    private suspend fun pollUntil(
        timeoutMs: Long,
        intervalMs: Long = 350L,
        condition: suspend () -> Boolean
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && currentCoroutineContext().isActive) {
            awaitIfPaused()
            if (condition()) return true
            delay(intervalMs)
        }
        return false
    }

    private fun logFailure(aircraftName: String, note: String) {
        val entry = PurchaseLogEntry(
            id = System.currentTimeMillis(),
            timestampMillis = System.currentTimeMillis(),
            aircraftName = aircraftName,
            quantity = 0,
            success = false,
            note = note,
            durationMs = 0L
        )
        val updated = listOf(entry) + _snapshot.value.history
        store.saveHistory(updated)
        _snapshot.update { it.copy(history = updated) }
    }

    private fun fail(message: String, notify: Boolean) {
        paused = false
        job?.cancel()
        job = null
        _snapshot.update {
            it.copy(
                isRunning = false,
                isPaused = false,
                state = AutomationState.ERROR,
                statusMessage = message,
                lastError = message
            )
        }
        if (notify) {
            NotificationHelper.postAlert(context, "TAS AUTO BUYER Dihentikan", message)
        }
    }

    private class BotException(message: String) : Exception(message)

    /** Diagnostik satu kali untuk tombol "Uji Baca OCR" di tab Kalibrasi */
    suspend fun runDiagnosticOcr(): String {
        val frame = ScreenCaptureService.captureLatestFrame()
            ?: return "Frame kosong. Aktifkan Screen Capture terlebih dahulu."
        val c = store.loadCalibration()
        return try {
            val home = detector.readText(frame, c.homeIndicatorRect)
            val mkt = detector.readText(frame, c.marketIndicatorRect)
            val qty = detector.readUnitQuantity(frame, c.qtyReadRect)
            val qtyRaw = detector.readText(frame, c.qtyReadRect)
            val tx = detector.readText(frame, c.txConfirmRect)
            val show = detector.readText(frame, c.showcaseRect)
            buildString {
                appendLine("Home OCR : ${home.ifBlank { "(kosong)" }}")
                appendLine("Market OCR: ${mkt.ifBlank { "(kosong)" }}")
                appendLine("Qty Raw  : ${qtyRaw.ifBlank { "(kosong)" }} -> Int: $qty")
                appendLine("TX OCR   : ${tx.ifBlank { "(kosong)" }}")
                appendLine("Showcase : ${show.ifBlank { "(kosong)" }}")
            }
        } finally {
            frame.recycle()
        }
    }
}
