package com.tas.autobuyer.data

enum class AutomationState(val label: String) {
    IDLE("Siap"),
    OPENING_MARKET("Membuka Market"),
    SELECTING_AIRCRAFT("Memilih Pesawat"),
    SCROLLING_TO_QTY("Menggulir ke Jumlah"),
    ADJUSTING_QTY("Mengatur Jumlah (+)"),
    VERIFYING_QTY("Memverifikasi Jumlah"),
    PRESSING_BUY("Menekan BUY"),
    WAITING_TX_CONFIRM("Menunggu Konfirmasi Transaksi"),
    RETURNING_HOME("Kembali ke Menu Awal"),
    WAITING_AIRCRAFT_POPUP("Menunggu Tampilan Pesawat"),
    CLOSING_AIRCRAFT_POPUP("Menutup Tampilan Pesawat"),
    PAUSED("Dijeda"),
    COMPLETED("Target Tercapai"),
    ERROR("Berhenti karena Kesalahan")
}

data class NormPoint(
    val x: Float,
    val y: Float
)

data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0.02f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.02f)
    fun center(): NormPoint = NormPoint((left + right) / 2f, (top + bottom) / 2f)
}

data class AircraftPreset(
    val id: String,
    val name: String,
    val ocrKeyword: String,
    val listScrollCount: Int = 0
)

data class CalibrationConfig(
    // Titik ketuk (normalized 0f..1f)
    val marketBtn: NormPoint = NormPoint(0.50f, 0.90f),
    val aircraftCard: NormPoint = NormPoint(0.50f, 0.42f),
    val plusBtn: NormPoint = NormPoint(0.76f, 0.65f),
    val buyBtn: NormPoint = NormPoint(0.50f, 0.84f),
    val backOrHomeBtn: NormPoint = NormPoint(0.08f, 0.08f),
    val closeShowcaseBtn: NormPoint = NormPoint(0.50f, 0.85f),
    val scrollStart: NormPoint = NormPoint(0.50f, 0.72f),
    val scrollEnd: NormPoint = NormPoint(0.50f, 0.25f),

    // Area crop OCR & deteksi perubahan visual
    val homeIndicatorRect: NormRect = NormRect(0.20f, 0.84f, 0.80f, 0.96f),
    val marketIndicatorRect: NormRect = NormRect(0.10f, 0.04f, 0.90f, 0.16f),
    val qtyReadRect: NormRect = NormRect(0.40f, 0.60f, 0.62f, 0.70f),
    val txConfirmRect: NormRect = NormRect(0.12f, 0.30f, 0.88f, 0.72f),
    val showcaseRect: NormRect = NormRect(0.10f, 0.20f, 0.90f, 0.88f),

    // Kata kunci OCR (bisa dipisah koma untuk beberapa variasi teks)
    val homeKeyword: String = "market",
    val marketKeyword: String = "market,aircraft",
    val txSuccessKeyword: String = "success,purchased,complete,berhasil,congratulation",
    val showcaseKeyword: String = "delivered,new aircraft,close,ok,continue,pesawat",

    // Penanda apakah pengguna sudah mengkalibrasi manual minimal sekali
    val isCalibrated: Boolean = false
)

data class BotSettings(
    val targetPackageName: String = "",
    val selectedAircraft: AircraftPreset = defaultPresets.first(),
    val unitsPerTransaction: Int = 30,
    val targetTotal: Int = 90,
    val tapDelayMs: Long = 160L,
    val gestureDurationMs: Long = 70L,
    val scrollDurationMs: Long = 420L,
    val pageWaitTimeoutMs: Long = 8000L,
    val txWaitTimeoutMs: Long = 12000L,
    val showcaseTimeoutMs: Long = 10000L,
    val maxRetries: Int = 3,
    val useSystemBackForHome: Boolean = false
) {
    companion object {
        val defaultPresets = listOf(
            AircraftPreset("a350_1000ulr", "Airbus A350-1000ULR", "A350-1000ULR", 0),
            AircraftPreset("a350_1000", "Airbus A350-1000", "A350-1000", 0),
            AircraftPreset("b777_9", "Boeing 777-9", "777-9", 0),
            AircraftPreset("a380_800", "Airbus A380-800", "A380-800", 0),
            AircraftPreset("b787_9", "Boeing 787-9", "787-9", 0),
            AircraftPreset("a321neo", "Airbus A321neo", "A321neo", 0)
        )
    }
}

data class PurchaseLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val aircraftName: String,
    val quantity: Int,
    val success: Boolean,
    val note: String,
    val durationMs: Long
)

data class DashboardSnapshot(
    val state: AutomationState = AutomationState.IDLE,
    val targetTotal: Int = 90,
    val totalBought: Int = 0,
    val successfulTx: Int = 0,
    val statusMessage: String = "Menunggu dimulai",
    val lastError: String? = null,
    val lastDetectedQty: Int? = null,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val history: List<PurchaseLogEntry> = emptyList()
) {
    val remaining: Int get() = (targetTotal - totalBought).coerceAtLeast(0)
    val progress: Float
        get() = if (targetTotal <= 0) 0f else (totalBought.toFloat() / targetTotal).coerceIn(0f, 1f)
}
