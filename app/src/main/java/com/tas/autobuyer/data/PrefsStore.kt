package com.tas.autobuyer.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("tas_auto_buyer_prefs", Context.MODE_PRIVATE)

    fun saveSettings(s: BotSettings) {
        val obj = JSONObject().apply {
            put("pkg", s.targetPackageName)
            put("acId", s.selectedAircraft.id)
            put("acName", s.selectedAircraft.name)
            put("acKey", s.selectedAircraft.ocrKeyword)
            put("acScroll", s.selectedAircraft.listScrollCount)
            put("unitsPerTx", s.unitsPerTransaction.coerceIn(1, 30))
            put("targetTotal", s.targetTotal.coerceAtLeast(1))
            put("tapDelayMs", s.tapDelayMs.coerceAtLeast(60L))
            put("gestureDurationMs", s.gestureDurationMs.coerceIn(40L, 400L))
            put("scrollDurationMs", s.scrollDurationMs.coerceIn(200L, 1200L))
            put("pageWaitTimeoutMs", s.pageWaitTimeoutMs.coerceAtLeast(2000L))
            put("txWaitTimeoutMs", s.txWaitTimeoutMs.coerceAtLeast(3000L))
            put("showcaseTimeoutMs", s.showcaseTimeoutMs.coerceAtLeast(3000L))
            put("maxRetries", s.maxRetries.coerceIn(1, 8))
            put("useSystemBack", s.useSystemBackForHome)
        }
        prefs.edit().putString("settings", obj.toString()).apply()
    }

    fun loadSettings(): BotSettings {
        val raw = prefs.getString("settings", null) ?: return BotSettings()
        return runCatching {
            val o = JSONObject(raw)
            val ac = AircraftPreset(
                id = o.optString("acId", "a350_1000ulr"),
                name = o.optString("acName", "Airbus A350-1000ULR"),
                ocrKeyword = o.optString("acKey", "A350-1000ULR"),
                listScrollCount = o.optInt("acScroll", 0)
            )
            BotSettings(
                targetPackageName = o.optString("pkg", ""),
                selectedAircraft = ac,
                unitsPerTransaction = o.optInt("unitsPerTx", 30).coerceIn(1, 30),
                targetTotal = o.optInt("targetTotal", 90).coerceAtLeast(1),
                tapDelayMs = o.optLong("tapDelayMs", 160L),
                gestureDurationMs = o.optLong("gestureDurationMs", 70L),
                scrollDurationMs = o.optLong("scrollDurationMs", 420L),
                pageWaitTimeoutMs = o.optLong("pageWaitTimeoutMs", 8000L),
                txWaitTimeoutMs = o.optLong("txWaitTimeoutMs", 12000L),
                showcaseTimeoutMs = o.optLong("showcaseTimeoutMs", 10000L),
                maxRetries = o.optInt("maxRetries", 3),
                useSystemBackForHome = o.optBoolean("useSystemBack", false)
            )
        }.getOrDefault(BotSettings())
    }

    fun saveCustomPresets(list: List<AircraftPreset>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("name", it.name)
                put("key", it.ocrKeyword)
                put("scroll", it.listScrollCount)
            })
        }
        prefs.edit().putString("custom_presets", arr.toString()).apply()
    }

    fun loadAllPresets(): List<AircraftPreset> {
        val raw = prefs.getString("custom_presets", null) ?: return BotSettings.defaultPresets
        val custom = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                AircraftPreset(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    ocrKeyword = o.getString("key"),
                    listScrollCount = o.optInt("scroll", 0)
                )
            }
        }.getOrDefault(emptyList())
        return BotSettings.defaultPresets + custom
    }

    fun saveCalibration(c: CalibrationConfig) {
        fun pt(p: NormPoint) = JSONObject().put("x", p.x.toDouble()).put("y", p.y.toDouble())
        fun rc(r: NormRect) = JSONObject()
            .put("l", r.left.toDouble())
            .put("t", r.top.toDouble())
            .put("r", r.right.toDouble())
            .put("b", r.bottom.toDouble())

        val o = JSONObject().apply {
            put("marketBtn", pt(c.marketBtn))
            put("aircraftCard", pt(c.aircraftCard))
            put("plusBtn", pt(c.plusBtn))
            put("buyBtn", pt(c.buyBtn))
            put("backOrHomeBtn", pt(c.backOrHomeBtn))
            put("closeShowcaseBtn", pt(c.closeShowcaseBtn))
            put("scrollStart", pt(c.scrollStart))
            put("scrollEnd", pt(c.scrollEnd))

            put("homeIndicatorRect", rc(c.homeIndicatorRect))
            put("marketIndicatorRect", rc(c.marketIndicatorRect))
            put("qtyReadRect", rc(c.qtyReadRect))
            put("txConfirmRect", rc(c.txConfirmRect))
            put("showcaseRect", rc(c.showcaseRect))

            put("homeKeyword", c.homeKeyword)
            put("marketKeyword", c.marketKeyword)
            put("txSuccessKeyword", c.txSuccessKeyword)
            put("showcaseKeyword", c.showcaseKeyword)
            put("isCalibrated", c.isCalibrated)
        }
        prefs.edit().putString("calibration", o.toString()).apply()
    }

    fun loadCalibration(): CalibrationConfig {
        val raw = prefs.getString("calibration", null) ?: return CalibrationConfig()
        val d = CalibrationConfig()
        return runCatching {
            val o = JSONObject(raw)
            fun pt(key: String, def: NormPoint) = o.optJSONObject(key)?.let {
                NormPoint(it.getDouble("x").toFloat(), it.getDouble("y").toFloat())
            } ?: def
            fun rc(key: String, def: NormRect) = o.optJSONObject(key)?.let {
                NormRect(
                    it.getDouble("l").toFloat(),
                    it.getDouble("t").toFloat(),
                    it.getDouble("r").toFloat(),
                    it.getDouble("b").toFloat()
                )
            } ?: def

            CalibrationConfig(
                marketBtn = pt("marketBtn", d.marketBtn),
                aircraftCard = pt("aircraftCard", d.aircraftCard),
                plusBtn = pt("plusBtn", d.plusBtn),
                buyBtn = pt("buyBtn", d.buyBtn),
                backOrHomeBtn = pt("backOrHomeBtn", d.backOrHomeBtn),
                closeShowcaseBtn = pt("closeShowcaseBtn", d.closeShowcaseBtn),
                scrollStart = pt("scrollStart", d.scrollStart),
                scrollEnd = pt("scrollEnd", d.scrollEnd),
                homeIndicatorRect = rc("homeIndicatorRect", d.homeIndicatorRect),
                marketIndicatorRect = rc("marketIndicatorRect", d.marketIndicatorRect),
                qtyReadRect = rc("qtyReadRect", d.qtyReadRect),
                txConfirmRect = rc("txConfirmRect", d.txConfirmRect),
                showcaseRect = rc("showcaseRect", d.showcaseRect),
                homeKeyword = o.optString("homeKeyword", d.homeKeyword),
                marketKeyword = o.optString("marketKeyword", d.marketKeyword),
                txSuccessKeyword = o.optString("txSuccessKeyword", d.txSuccessKeyword),
                showcaseKeyword = o.optString("showcaseKeyword", d.showcaseKeyword),
                isCalibrated = o.optBoolean("isCalibrated", false)
            )
        }.getOrDefault(d)
    }

    fun saveSessionStats(totalBought: Int, successfulTx: Int) {
        prefs.edit()
            .putInt("total_bought", totalBought)
            .putInt("successful_tx", successfulTx)
            .apply()
    }

    fun loadTotalBought(): Int = prefs.getInt("total_bought", 0)
    fun loadSuccessfulTx(): Int = prefs.getInt("successful_tx", 0)

    fun saveHistory(list: List<PurchaseLogEntry>) {
        val arr = JSONArray()
        list.take(200).forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("ts", it.timestampMillis)
                put("ac", it.aircraftName)
                put("qty", it.quantity)
                put("ok", it.success)
                put("note", it.note)
                put("dur", it.durationMs)
            })
        }
        prefs.edit().putString("history", arr.toString()).apply()
    }

    fun loadHistory(): List<PurchaseLogEntry> {
        val raw = prefs.getString("history", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                PurchaseLogEntry(
                    id = o.getLong("id"),
                    timestampMillis = o.getLong("ts"),
                    aircraftName = o.getString("ac"),
                    quantity = o.getInt("qty"),
                    success = o.getBoolean("ok"),
                    note = o.getString("note"),
                    durationMs = o.optLong("dur", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }
}
