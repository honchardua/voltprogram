package com.volt8.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.ConsumerIrManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.geometry.Offset
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import android.bluetooth.le.ScanResult as BleResult

// =====================================================================
//  Разрешения
// =====================================================================
@Composable
fun PermGate(perms: List<String>, why: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    fun allOk() = perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
    var granted by remember { mutableStateOf(allOk()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = allOk()
    }
    if (granted) content() else Lcd {
        T(why)
        Btn("Разрешить") { launcher.launch(perms.toTypedArray()) }
    }
}

// =====================================================================
//  NFC
// =====================================================================
data class TagInfo(val uid: String, val techs: List<String>, val records: List<String>, val size: String)

fun readTag(tag: Tag): TagInfo {
    val uid = tag.id.joinToString(":") { "%02X".format(it) }
    val techs = tag.techList.map { it.substringAfterLast('.') }
    val recs = mutableListOf<String>()
    var size = "—"
    try {
        Ndef.get(tag)?.let { n ->
            size = "${n.maxSize} байт"
            n.cachedNdefMessage?.records?.forEach { recs += decodeRecord(it) }
        }
    } catch (_: Exception) {}
    return TagInfo(uid, techs, recs, size)
}

fun decodeRecord(r: NdefRecord): String {
    if (r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_TEXT) && r.payload.isNotEmpty()) {
        val p = r.payload
        val status = p[0].toInt()
        val langLen = status and 0x3F
        val cs = if (status and 0x80 != 0) Charsets.UTF_16 else Charsets.UTF_8
        return "Текст: " + String(p, 1 + langLen, p.size - 1 - langLen, cs)
    }
    r.toUri()?.let { return "Ссылка: $it" }
    return "Данные: ${r.payload.size} байт"
}

fun writeTag(tag: Tag, text: String): String = try {
    val msg = NdefMessage(arrayOf(NdefRecord.createTextRecord("ru", text)))
    val ndef = Ndef.get(tag)
    if (ndef != null) {
        ndef.connect()
        if (!ndef.isWritable) { ndef.close(); "Эта метка только для чтения" }
        else { ndef.writeNdefMessage(msg); ndef.close(); "Записано!" }
    } else {
        val f = NdefFormatable.get(tag)
        if (f == null) "Эта метка не поддерживает запись"
        else { f.connect(); f.format(msg); f.close(); "Метка подготовлена и записана" }
    }
} catch (e: Exception) { "Ошибка записи: ${e.message ?: "держи метку ровно и дольше"}" }

@Composable
fun NfcScreen(act: MainActivity, back: () -> Unit) {
    val adapter = remember { NfcAdapter.getDefaultAdapter(act) }
    DisposableEffect(Unit) {
        act.nfcTag.value = null
        act.nfcStatus.value = ""
        act.startNfc()
        onDispose { act.stopNfc(); act.pendingWrite = null }
    }
    var text by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val saved = remember { mutableStateListOf<SavedTag>().apply { addAll(TagStore.load(act)) } }
    Page("NFC", back) {
        if (adapter == null) { Lcd { T("В этом телефоне нет NFC.") }; return@Page }
        if (!adapter.isEnabled) {
            Lcd {
                T("NFC выключен.")
                Btn("Открыть настройки") { act.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
            }
            Gap()
        }
        val info = act.nfcTag.value
        Lcd {
            if (info == null) {
                T("Приложи метку к задней крышке", 16, true)
                T("Обычно NFC-антенна в центре или у камеры.", 13)
            } else {
                T("UID: ${info.uid}", 15, true)
                T("Тип: ${info.techs.joinToString(", ")}", 13)
                T("Объём: ${info.size}", 13)
                if (info.records.isEmpty()) T("Записей нет", 13)
                info.records.forEach { T(it, 14) }
            }
            if (act.nfcStatus.value.isNotEmpty()) T(act.nfcStatus.value, 14, true, Coral)
        }
        Gap()
        if (info != null) {
            Lcd {
                T("Сохранить в «Мои метки»", 16, true)
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { T("имя, например «брелок»", 13, color = Ink.copy(alpha = 0.5f)) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink)
                )
                Btn("Сохранить метку", enabled = name.isNotBlank()) {
                    saved.add(0, SavedTag(name.trim(), info.uid, info.techs.joinToString(", "), info.records.joinToString(" | ")))
                    TagStore.save(act, saved)
                    act.nfcStatus.value = "Сохранено: ${name.trim()}"
                    name = ""
                }
            }
            Gap()
        }
        Lcd {
            T("Мои метки (${saved.size})", 16, true)
            if (saved.isEmpty()) T("Пока пусто. Приложи метку и сохрани её.", 13)
            saved.forEachIndexed { idx, t ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        T(t.name, 15, true)
                        T("UID: ${t.uid}", 12)
                        T(t.type, 12)
                        if (t.records.isNotBlank()) T(t.records, 12)
                    }
                    Btn("Удалить") { saved.removeAt(idx); TagStore.save(act, saved) }
                }
            }
        }
        Gap()
        Lcd {
            T("Записать текст на свою метку", 16, true)
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink)
            )
            Btn("Записать", enabled = text.isNotBlank()) {
                act.pendingWrite = text
                act.nfcStatus.value = "Приложи свою метку для записи…"
            }
        }
        Gap()
        T("«Мои метки» — это библиотека прочитанного (номер и запись). Телефон не превращается в карту и не открывает двери.", 13, color = Pale)
    }
}

data class SavedTag(val name: String, val uid: String, val type: String, val records: String)

object TagStore {
    private const val KEY = "saved_tags"
    fun load(ctx: android.content.Context): List<SavedTag> = try {
        val arr = org.json.JSONArray(ctx.getSharedPreferences("volt8", android.content.Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until arr.length()).map { val o = arr.getJSONObject(it); SavedTag(o.optString("name"), o.optString("uid"), o.optString("type"), o.optString("records")) }
    } catch (_: Exception) { emptyList() }

    fun save(ctx: android.content.Context, list: List<SavedTag>) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(org.json.JSONObject().put("name", it.name).put("uid", it.uid).put("type", it.type).put("records", it.records)) }
        ctx.getSharedPreferences("volt8", android.content.Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}

// =====================================================================
//  ИК-пульт (нужен телефон с ИК-портом, например многие Xiaomi)
// =====================================================================
data class Brand(val name: String, val samsung: Boolean, val keys: List<Pair<String, Long>>)

val brands = listOf(
    Brand("LG", false, listOf(
        "Питание" to 0x20DF10EFL, "Звук +" to 0x20DF40BFL, "Звук −" to 0x20DFC03FL,
        "Канал +" to 0x20DF00FFL, "Канал −" to 0x20DF807FL, "Без звука" to 0x20DF906FL,
        "OK" to 0x20DF22DDL, "Вход" to 0x20DFD02FL)),
    Brand("Samsung", true, listOf(
        "Питание" to 0xE0E040BFL, "Звук +" to 0xE0E0E01FL, "Звук −" to 0xE0E0D02FL,
        "Канал +" to 0xE0E048B7L, "Канал −" to 0xE0E008F7L, "Без звука" to 0xE0E0F00FL,
        "Источник" to 0xE0E0807FL)),
)

// 32-битный код в импульсы (протокол NEC / Samsung), в микросекундах
fun irPattern(code: Long, samsung: Boolean): IntArray {
    val p = mutableListOf<Int>()
    if (samsung) { p += 4500; p += 4500 } else { p += 9000; p += 4500 }
    for (i in 31 downTo 0) { p += 560; p += if ((code shr i) and 1L == 1L) 1690 else 560 }
    p += 560
    return p.toIntArray()
}

val stickKey = mapOf(
    "Питание" to "power", "Звук +" to "vol+", "Звук −" to "vol-",
    "Канал +" to "ch+", "Канал −" to "ch-", "Без звука" to "mute",
)

@Composable
fun IrScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val ir = remember { ctx.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager }
    val phoneIr = ir?.hasIrEmitter() == true
    val viaStick = !phoneIr && Helper.ready.value
    var brand by remember { mutableStateOf(brands[0]) }
    var status by remember { mutableStateOf("") }
    Page("ИК-пульт", back) {
        if (!phoneIr && !viaStick) {
            Lcd {
                T("В этом телефоне нет ИК-порта.", 16, true)
                T("Подключи стик в «Помощник M5» — тогда ИК пойдёт через него.", 13)
            }
            return@Page
        }
        if (viaStick) { Lcd { T("ИК через стик-помощник ✓", 14, true) }; Gap(8) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            brands.forEach { b -> Btn(if (b == brand) "● ${b.name}" else b.name) { brand = b } }
        }
        Gap()
        val keys = if (viaStick) brand.keys.filter { it.first in stickKey } else brand.keys
        keys.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (name, code) ->
                    Btn(name, Modifier.weight(1f)) {
                        status = if (viaStick) {
                            Helper.send("ir ${brand.name.lowercase()} ${stickKey[name]}"); "Стик отправил: $name"
                        } else try {
                            ir?.transmit(38000, irPattern(code, brand.samsung)); "Отправлено: $name"
                        } catch (e: Exception) { "Ошибка: ${e.message}" }
                    }
                }
            }
        }
        Gap()
        Lcd {
            T(status.ifEmpty { if (viaStick) "Направь стик ИК-светодиодом (сверху) на телевизор." else "Направь телефон верхним краем на телевизор." }, 14)
            T("Коды подходят к большинству моделей, но не ко всем.", 12)
        }
    }
}

// =====================================================================
//  Wi-Fi радар
// =====================================================================
fun band(f: Int) = when { f >= 5925 -> "6 ГГц"; f >= 4900 -> "5 ГГц"; else -> "2.4 ГГц" }
fun channel(f: Int) = when {
    f == 2484 -> 14
    f in 2412..2483 -> (f - 2407) / 5
    f in 4900..5900 -> (f - 5000) / 5
    f >= 5925 -> (f - 5950) / 5
    else -> 0
}
fun security(c: String) = when {
    "SAE" in c || "WPA3" in c -> "WPA3 (надёжно)"
    "RSN" in c || "WPA2" in c -> "WPA2"
    "WPA" in c -> "WPA (устарело)"
    "WEP" in c -> "WEP (очень старое)"
    else -> "открытая сеть"
}

@Composable
fun SignalBar(dbm: Int) {
    LinearProgressIndicator(
        progress = { ((dbm + 100) / 60f).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(), color = Ink, trackColor = Ink.copy(alpha = 0.15f)
    )
}

@Composable
fun WifiScreen(back: () -> Unit) {
    val perms = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    }
    Page("Wi-Fi радар", back) {
        PermGate(perms, "Чтобы видеть сети вокруг, Android просит разрешение на местоположение и устройства рядом.") {
            WifiList()
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
fun WifiList() {
    val ctx = LocalContext.current
    val wm = remember { ctx.applicationContext.getSystemService(WifiManager::class.java) }
    var list by remember { mutableStateOf<List<ScanResult>>(emptyList()) }
    var msg by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        list = try { wm.scanResults.sortedByDescending { it.level } } catch (_: Exception) { emptyList() }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                list = try { wm.scanResults.sortedByDescending { it.level } } catch (_: Exception) { emptyList() }
                msg = "Найдено сетей: ${list.size}"
            }
        }
        ContextCompat.registerReceiver(
            ctx, r, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED
        )
        onDispose { ctx.unregisterReceiver(r) }
    }
    @Suppress("DEPRECATION")
    Btn("Сканировать") {
        msg = if (wm.startScan()) "Сканирую…" else "Android разрешает сканировать не слишком часто, подожди минуту"
    }
    if (msg.isNotEmpty()) T(msg, 14, color = Color.White)
    if (list.isEmpty()) T("Сетей не видно. Проверь, что включены Wi-Fi и геолокация.", 13, color = Pale)
    // --- Анализатор каналов 2,4 ГГц ---
    val ch24 = list.filter { it.frequency in 2400..2500 }.groupBy { channel(it.frequency) }
    if (ch24.isNotEmpty()) {
        Gap(8)
        Lcd {
            T("Загрузка каналов 2,4 ГГц", 15, true)
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().aspectRatio(2.4f)) {
                val chans = 13
                val bw = size.width / chans
                val maxN = (ch24.values.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
                for (c in 1..chans) {
                    val cnt = ch24[c]?.size ?: 0
                    if (cnt > 0) {
                        val h = size.height * 0.8f * cnt / maxN
                        drawRect(if (cnt >= maxN) Coral else Ink, Offset((c - 1) * bw + 2, size.height - h - 14), androidx.compose.ui.geometry.Size(bw - 4, h))
                    }
                }
            }
            val free = (1..11).filter { (ch24[it]?.size ?: 0) == 0 }
            val best = listOf(1, 6, 11).minByOrNull { ch24[it]?.size ?: 0 } ?: 1
            T("Свободнее всего канал $best. Советуют 1, 6 или 11.", 13)
            if (free.isNotEmpty()) T("Пустые каналы: ${free.joinToString(", ")}", 12)
        }
    }
    Gap(8)
    list.forEach { r ->
        @Suppress("DEPRECATION") val name = r.SSID
        Lcd {
            T(name.ifBlank { "(скрытая сеть)" }, 16, true)
            T("${band(r.frequency)} · канал ${channel(r.frequency)} · ${r.level} дБм", 13)
            T(security(r.capabilities), 13)
            SignalBar(r.level)
        }
        Gap(8)
    }
}

// =====================================================================
//  Bluetooth радар
// =====================================================================
fun distance(rssi: Int) = when { rssi > -60 -> "совсем рядом"; rssi > -75 -> "в этой комнате"; else -> "далеко" }

@Composable
fun BtScreen(back: () -> Unit) {
    val perms = if (Build.VERSION.SDK_INT >= 31)
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    Page("Bluetooth радар", back) {
        PermGate(perms, "Нужно разрешение на поиск устройств рядом.") { BtList() }
    }
}

@SuppressLint("MissingPermission")
@Composable
fun BtList() {
    val ctx = LocalContext.current
    val adapter = remember { ctx.getSystemService(BluetoothManager::class.java)?.adapter }
    if (adapter == null) { Lcd { T("Bluetooth не найден.") }; return }
    if (!adapter.isEnabled) { Lcd { T("Bluetooth выключен. Включи его в шторке и открой экран снова.") }; return }
    val found = remember { mutableStateMapOf<String, Pair<String, Int>>() }
    var scanning by remember { mutableStateOf(false) }
    val cb = remember {
        object : ScanCallback() {
            override fun onScanResult(type: Int, r: BleResult) {
                val n = r.device.name ?: r.scanRecord?.deviceName ?: "без имени"
                found[r.device.address] = n to r.rssi
            }
        }
    }
    LaunchedEffect(scanning) {
        if (scanning) {
            val s = adapter.bluetoothLeScanner
            try { s?.startScan(cb) } catch (_: Exception) {}
            delay(10_000)
            try { s?.stopScan(cb) } catch (_: Exception) {}
            scanning = false
        }
    }
    DisposableEffect(Unit) {
        onDispose { try { adapter.bluetoothLeScanner?.stopScan(cb) } catch (_: Exception) {} }
    }
    Btn(if (scanning) "Ищу… (10 сек)" else "Искать устройства", enabled = !scanning) {
        found.clear(); scanning = true
    }
    T("Найдено: ${found.size}", 14, color = Color.White)
    Gap(8)
    found.entries.sortedByDescending { it.value.second }.forEach { (addr, v) ->
        Lcd {
            T(v.first, 16, true)
            T("$addr · ${v.second} дБм", 13)
            T(distance(v.second), 13)
            SignalBar(v.second)
        }
        Gap(8)
    }
}

