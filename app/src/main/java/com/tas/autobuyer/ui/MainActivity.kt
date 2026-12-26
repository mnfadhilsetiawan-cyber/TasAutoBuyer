package com.tas.autobuyer.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tas.autobuyer.data.*
import com.tas.autobuyer.engine.AutomationEngine
import com.tas.autobuyer.service.FloatingOverlayService
import com.tas.autobuyer.service.ScreenCaptureService
import com.tas.autobuyer.service.TasAccessibilityService
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = AutomationEngine.getInstance(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF38BDF8))) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TasAutoBuyerApp(engine)
                }
            }
        }
    }
}

@Composable
private fun TasAutoBuyerApp(engine: AutomationEngine) {
    var tab by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(title = { Text("TAS AUTO BUYER", fontWeight = FontWeight.Bold) })
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Dashboard, null) },
                    label = { Text("Dashboard") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.Settings, null) },
                    label = { Text("Pengaturan") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.GpsFixed, null) },
                    label = { Text("Kalibrasi") }
                )
            }
        }
    ) { pad ->
        Box(modifier = Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> DashboardTab(engine)
                1 -> SettingsTab(engine)
                2 -> CalibrationTab(engine)
            }
        }
    }
}

@Composable
private fun DashboardTab(engine: AutomationEngine) {
    val ctx = LocalContext.current
    val snap by engine.snapshot.collectAsState()
    val a11yOk by TasAccessibilityService.isConnected.collectAsState()
    val captureOk by ScreenCaptureService.isReady.collectAsState()
    val overlayOk = Settings.canDrawOverlays(ctx)

    val projLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            val svc = Intent(ctx, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, res.resultCode)
                putExtra(ScreenCaptureService.EXTRA_DATA, res.data)
            }
            ContextCompat.startForegroundService(ctx, svc)
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale("id", "ID")) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Izin wajib
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Kesiapan Sistem", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (a11yOk) "Accessibility: AKTIF" else "Accessibility: NONAKTIF")
                        Button(onClick = {
                            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }) { Text("Buka") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (captureOk) "Screen Capture: AKTIF" else "Screen Capture: BELUM")
                        Button(onClick = {
                            if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED
                            ) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
                            projLauncher.launch(mpm.createScreenCaptureIntent())
                        }) { Text("Izinkan") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (overlayOk) "Overlay HUD: DIIZINKAN" else "Overlay HUD: BELUM")
                        Button(onClick = {
                            if (!Settings.canDrawOverlays(ctx)) {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                                )
                            } else {
                                ctx.startService(
                                    Intent(ctx, FloatingOverlayService::class.java).apply {
                                        action = FloatingOverlayService.ACTION_SHOW_HUD
                                    }
                                )
                            }
                        }) { Text(if (overlayOk) "Tampilkan HUD" else "Izinkan") }
                    }
                }
            }
        }

        // Status & Progress
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(snap.state.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(snap.statusMessage, style = MaterialTheme.typography.bodySmall)
                    if (snap.lastError != null) {
                        Text("Error: ${snap.lastError}", color = Color(0xFFF87171), style = MaterialTheme.typography.bodySmall)
                    }
                    LinearProgressIndicator(
                        progress = { snap.progress },
                        modifier = Modifier.fillMaxWidth().height(10.dp)
                    )
                    Text("${(snap.progress * 100).toInt()}% selesai  •  Pembacaan qty terakhir: ${snap.lastDetectedQty ?: "-"}")
                }
            }
        }

        // 4 Metrik Dashboard
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricBox("Target", "${snap.targetTotal}", Modifier.weight(1f))
                MetricBox("Berhasil", "${snap.totalBought}", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricBox("Transaksi", "${snap.successfulTx}", Modifier.weight(1f))
                MetricBox("Sisa Unit", "${snap.remaining}", Modifier.weight(1f))
            }
        }

        // Tombol Kontrol: START / PAUSE / RESUME / STOP
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { engine.start() },
                    enabled = !snap.isRunning,
                    modifier = Modifier.weight(1f)
                ) { Text("START") }
                Button(
                    onClick = { engine.pause() },
                    enabled = snap.isRunning && !snap.isPaused,
                    modifier = Modifier.weight(1f)
                ) { Text("PAUSE") }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { engine.resume() },
                    enabled = snap.isRunning && snap.isPaused,
                    modifier = Modifier.weight(1f)
                ) { Text("RESUME") }
                OutlinedButton(
                    onClick = { engine.stop() },
                    enabled = snap.isRunning,
                    modifier = Modifier.weight(1f)
                ) { Text("STOP") }
            }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = { engine.resetProgress() }, enabled = !snap.isRunning) {
                Text("Reset Counter Progres")
            }
        }

        // Riwayat Pembelian
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Riwayat Pembelian", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { engine.clearHistory() }) { Text("Bersihkan") }
            }
        }
        items(snap.history, key = { it.id }) { entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(12.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.aircraftName, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${timeFmt.format(Date(entry.timestampMillis))} • ${entry.note}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        if (entry.success) "+${entry.quantity}" else "GAGAL",
                        color = if (entry.success) Color(0xFF34D399) else Color(0xFFF87171),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SettingsTab(engine: AutomationEngine) {
    val ctx = LocalContext.current
    val store = engine.store
    var s by remember { mutableStateOf(store.loadSettings()) }
    var presets by remember { mutableStateOf(store.loadAllPresets()) }
    var showAcMenu by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var savedMsg by remember { mutableStateOf("") }

    var customName by remember { mutableStateOf("") }
    var customKey by remember { mutableStateOf("") }
    var customScroll by remember { mutableStateOf("0") }

    val apps = remember {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        ctx.packageManager.queryIntentActivities(intent, 0)
            .map { it.loadLabel(ctx.packageManager).toString() to it.activityInfo.packageName }
            .sortedBy { it.first.lowercase() }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Target Aplikasi Game", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = s.targetPackageName,
            onValueChange = { s = s.copy(targetPackageName = it.trim()) },
            label = { Text("Package Name The Airline Simulator") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(onClick = { showAppPicker = true }) { Text("Pilih dari Aplikasi Terinstal") }

        if (showAppPicker) {
            AlertDialog(
                onDismissRequest = { showAppPicker = false },
                title = { Text("Pilih Game") },
                text = {
                    LazyColumn(Modifier.height(300.dp)) {
                        items(apps) { (label, pkg) ->
                            TextButton(
                                onClick = {
                                    s = s.copy(targetPackageName = pkg)
                                    showAppPicker = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("$label\n$pkg") }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showAppPicker = false }) { Text("Tutup") } }
            )
        }

        HorizontalDivider()
        Text("Jenis Pesawat", style = MaterialTheme.typography.titleSmall)
        Box {
            OutlinedButton(onClick = { showAcMenu = true }, modifier = Modifier.fillMaxWidth()) {
                Text("${s.selectedAircraft.name} (OCR: ${s.selectedAircraft.ocrKeyword})")
            }
            DropdownMenu(expanded = showAcMenu, onDismissRequest = { showAcMenu = false }) {
                presets.forEach { ac ->
                    DropdownMenuItem(
                        text = { Text("${ac.name} [scroll: ${ac.listScrollCount}]") },
                        onClick = {
                            s = s.copy(selectedAircraft = ac)
                            showAcMenu = false
                        }
                    )
                }
            }
        }

        // Tambah preset pesawat kustom
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = customName, onValueChange = { customName = it },
                label = { Text("Nama Baru") }, modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = customKey, onValueChange = { customKey = it },
                label = { Text("OCR Key") }, modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = customScroll, onValueChange = { customScroll = it.filter(Char::isDigit) },
                label = { Text("Scroll") }, modifier = Modifier.width(68.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
        TextButton(onClick = {
            if (customName.isNotBlank() && customKey.isNotBlank()) {
                val added = AircraftPreset(
                    id = "custom_${System.currentTimeMillis()}",
                    name = customName.trim(),
                    ocrKeyword = customKey.trim(),
                    listScrollCount = customScroll.toIntOrNull() ?: 0
                )
                val updatedCustom = (presets.filter { it.id.startsWith("custom_") }) + added
                store.saveCustomPresets(updatedCustom)
                presets = store.loadAllPresets()
                s = s.copy(selectedAircraft = added)
                customName = ""; customKey = ""; customScroll = "0"
            }
        }) { Text("+ Tambah Pesawat Kustom") }

        HorizontalDivider()
        Text("Parameter Pembelian & Kecepatan", style = MaterialTheme.typography.titleSmall)
        NumericField("Unit per Transaksi (maks 30)", s.unitsPerTransaction.toString()) {
            s = s.copy(unitsPerTransaction = (it.toIntOrNull() ?: 1).coerceIn(1, 30))
        }
        NumericField("Target Total Pembelian", s.targetTotal.toString()) {
            s = s.copy(targetTotal = (it.toIntOrNull() ?: 1).coerceAtLeast(1))
        }
        NumericField("Jeda antar ketuk (+) (ms)", s.tapDelayMs.toString()) {
            s = s.copy(tapDelayMs = (it.toLongOrNull() ?: 160L).coerceAtLeast(60L))
        }
        NumericField("Durasi ketuk gestur (ms)", s.gestureDurationMs.toString()) {
            s = s.copy(gestureDurationMs = (it.toLongOrNull() ?: 70L).coerceIn(40L, 400L))
        }
        NumericField("Durasi gulir scroll (ms)", s.scrollDurationMs.toString()) {
            s = s.copy(scrollDurationMs = (it.toLongOrNull() ?: 420L).coerceIn(200L, 1200L))
        }
        NumericField("Timeout transaksi selesai (ms)", s.txWaitTimeoutMs.toString()) {
            s = s.copy(txWaitTimeoutMs = (it.toLongOrNull() ?: 12000L).coerceAtLeast(3000L))
        }
        NumericField("Timeout tampilan pesawat (ms)", s.showcaseTimeoutMs.toString()) {
            s = s.copy(showcaseTimeoutMs = (it.toLongOrNull() ?: 10000L).coerceAtLeast(3000L))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = s.useSystemBackForHome,
                onCheckedChange = { s = s.copy(useSystemBackForHome = it) }
            )
            Text("Gunakan tombol Back sistem untuk kembali ke menu awal")
        }

        Button(
            onClick = {
                store.saveSettings(s)
                engine.refreshTargetFromSettings()
                savedMsg = "Pengaturan tersimpan."
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Simpan Pengaturan") }
        if (savedMsg.isNotBlank()) Text(savedMsg, color = Color(0xFF34D399))
    }
}

@Composable
private fun NumericField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit)) },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun CalibrationTab(engine: AutomationEngine) {
    val ctx = LocalContext.current
    val store = engine.store
    val scope = rememberCoroutineScope()
    var calib by remember { mutableStateOf(store.loadCalibration()) }
    var diagResult by remember { mutableStateOf("Tekan Uji Baca OCR saat game terbuka untuk memeriksa pembacaan area.") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            if (calib.isCalibrated) "Status: SUDAH DIKALIBRASI" else "Status: BELUM DIKALIBRASI",
            color = if (calib.isCalibrated) Color(0xFF34D399) else Color(0xFFFBBF24),
            fontWeight = FontWeight.Bold
        )
        Text(
            "Buka game The Airline Simulator, lalu tekan tombol di bawah untuk menggeser pin tombol & kotak OCR langsung di atas layar game.",
            style = MaterialTheme.typography.bodySmall
        )
        Button(
            onClick = {
                if (!Settings.canDrawOverlays(ctx)) {
                    ctx.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                    )
                } else {
                    ctx.startService(
                        Intent(ctx, FloatingOverlayService::class.java).apply {
                            action = FloatingOverlayService.ACTION_SHOW_CALIB
                        }
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Buka Overlay Kalibrasi di Atas Layar") }

        OutlinedButton(onClick = { calib = store.loadCalibration() }) {
            Text("Muat Ulang Nilai Tersimpan")
        }

        HorizontalDivider()
        Text("Kata Kunci Deteksi OCR (pisahkan dengan koma)", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = calib.homeKeyword, onValueChange = { calib = calib.copy(homeKeyword = it) },
            label = { Text("Kata kunci tombol Market (Menu Awal)") }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = calib.marketKeyword, onValueChange = { calib = calib.copy(marketKeyword = it) },
            label = { Text("Kata kunci halaman Market") }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = calib.txSuccessKeyword, onValueChange = { calib = calib.copy(txSuccessKeyword = it) },
            label = { Text("Kata kunci transaksi berhasil") }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = calib.showcaseKeyword, onValueChange = { calib = calib.copy(showcaseKeyword = it) },
            label = { Text("Kata kunci tampilan pesawat") }, modifier = Modifier.fillMaxWidth()
        )
        Button(onClick = { store.saveCalibration(calib) }, modifier = Modifier.fillMaxWidth()) {
            Text("Simpan Kata Kunci OCR")
        }

        HorizontalDivider()
        Text("Ringkasan Koordinat", style = MaterialTheme.typography.titleSmall)
        Text("Market: ${fmt(calib.marketBtn)} | Pesawat: ${fmt(calib.aircraftCard)}")
        Text("Plus (+): ${fmt(calib.plusBtn)} | BUY: ${fmt(calib.buyBtn)}")
        Text("Home: ${fmt(calib.backOrHomeBtn)} | Tutup: ${fmt(calib.closeShowcaseBtn)}")
        Text("Scroll: ${fmt(calib.scrollStart)} → ${fmt(calib.scrollEnd)}")

        Button(
            onClick = {
                scope.launch { diagResult = engine.runDiagnosticOcr() }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Uji Baca OCR Sekarang") }
        Card(Modifier.fillMaxWidth()) {
            Text(diagResult, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun fmt(p: NormPoint) = "(${"%.2f".format(p.x)}, ${"%.2f".format(p.y)})"
