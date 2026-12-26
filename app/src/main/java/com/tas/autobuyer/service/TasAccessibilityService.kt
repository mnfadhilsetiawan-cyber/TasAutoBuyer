package com.tas.autobuyer.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.tas.autobuyer.data.NormPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class TasAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: TasAccessibilityService? = null

        private val _connected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _connected.asStateFlow()

        @Volatile
        var currentPackage: String = ""
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != packageName && pkg != "com.android.systemui") {
            currentPackage = pkg
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        _connected.value = false
        instance = null
        super.onDestroy()
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    suspend fun tapNormalized(point: NormPoint, durationMs: Long): Boolean {
        val (w, h) = screenSize()
        val px = (point.x.coerceIn(0.01f, 0.99f) * w)
        val py = (point.y.coerceIn(0.01f, 0.99f) * h)
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(30L, 400L))
        return dispatchAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun tapPixelRectCenter(rect: Rect, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(30L, 400L))
        return dispatchAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun swipeNormalized(start: NormPoint, end: NormPoint, durationMs: Long): Boolean {
        val (w, h) = screenSize()
        val path = Path().apply {
            moveTo(start.x.coerceIn(0.02f, 0.98f) * w, start.y.coerceIn(0.02f, 0.98f) * h)
            lineTo(end.x.coerceIn(0.02f, 0.98f) * w, end.y.coerceIn(0.02f, 0.98f) * h)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(180L, 1500L))
        return dispatchAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun pressSystemBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    /**
     * Pencarian node Accessibility opsional jika game mengekspos elemen native.
     */
    fun findNodeBoundsByText(text: String): Rect? {
        val root: AccessibilityNodeInfo = rootInActiveWindow ?: return null
        val nodes = root.findAccessibilityNodeInfosByText(text)
        val first = nodes?.firstOrNull { it.isVisibleToUser } ?: return null
        val rect = Rect()
        first.getBoundsInScreen(rect)
        return if (rect.isEmpty) null else rect
    }

    private suspend fun dispatchAwait(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val ok = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            }, null)
            if (!ok && cont.isActive) cont.resume(false)
        }
}
