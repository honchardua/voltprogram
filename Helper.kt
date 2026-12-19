package com.volt8.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import android.bluetooth.le.ScanResult as BleScanResult

// =====================================================================
//  Помощник: связь с M5Stick (VOLT-OS) по Bluetooth LE.
//  Живёт всё время, пока открыто приложение, на любом экране.
// =====================================================================
@SuppressLint("MissingPermission")
object Helper {
    private val SVC: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    private val TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    val status = mutableStateOf("не подключено")
    val ready = mutableStateOf(false)
    val info = mutableStateOf<JSONObject?>(null)
    val log = mutableStateListOf<String>()
    val alarm = mutableStateOf("")
    val leash = mutableStateOf(false)
    val guard = mutableStateOf(false)

    private lateinit var ctx: Context
    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private val queue = ArrayDeque<String>()
    private var busy = false
    private var connecting = false
    private var userClosed = false
    private val inBuf = ByteArrayOutputStream()
    private var torchOn = false
    private var ringtone: Ringtone? = null

    fun init(c: Context) { ctx = c.applicationContext }

    fun connect() {
        if (connecting || ready.value) return
        val ad = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        if (ad == null) { status.value = "в телефоне нет Bluetooth"; return }
        if (!ad.isEnabled) { status.value = "включи Bluetooth в шторке"; return }
        val sc = ad.bluetoothLeScanner ?: return
        connecting = true
        userClosed = false
        status.value = "ищу VOLT-OS…"
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: BleScanResult) {
                if (gatt != null) return
                try { sc.stopScan(this) } catch (_: Exception) {}
                status.value = "подключаюсь…"
                gatt = r.device.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
            }
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try { sc.startScan(listOf(filter), settings, cb) } catch (e: Exception) { connecting = false; status.value = "ошибка: ${e.message}"; return }
        main.postDelayed({
            if (gatt == null) {
                try { sc.stopScan(cb) } catch (_: Exception) {}
                connecting = false
                status.value = "VOLT-OS не найден. Стик включён и рядом?"
            }
        }, 10_000)
    }

    fun disconnect() {
        userClosed = true
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        rx = null
        ready.value = false
        connecting = false
        status.value = "не подключено"
    }

    fun send(cmd: String) {
        if (!ready.value) return
        queue.addLast(cmd)
        pump()
    }

    @Suppress("DEPRECATION")
    private fun pump() {
        if (busy) return
        val c = queue.removeFirstOrNull() ?: return
        val ch = rx ?: return
        busy = true
        ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        ch.value = (c + "\n").toByteArray(Charsets.UTF_8)
        if (gatt?.writeCharacteristic(ch) != true) { busy = false; main.postDelayed({ pump() }, 100) }
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, st: Int, newState: Int) {
            main.post {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    status.value = "настраиваю связь…"
                    g.requestMtu(185)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    val was = ready.value
                    ready.value = false
                    rx = null; busy = false; connecting = false
                    queue.clear()
                    g.close()
                    if (gatt == g) gatt = null
                    status.value = "не подключено"
                    if (was && !userClosed && leash.value) raiseAlarm("Стик далеко! Не забудь его")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, st: Int) { main.post { g.discoverServices() } }

        @Suppress("DEPRECATION")
        override fun onServicesDiscovered(g: BluetoothGatt, st: Int) {
            main.post {
                val s = g.getService(SVC)
                val r = s?.getCharacteristic(RX)
                val t = s?.getCharacteristic(TX)
                if (r == null || t == null) { status.value = "это не VOLT-OS 0.3"; return@post }
                rx = r
                g.setCharacteristicNotification(t, true)
                val d = t.getDescriptor(CCCD)
                if (d == null) { status.value = "ошибка уведомлений"; return@post }
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(d)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, st: Int) {
            main.post {
                ready.value = true
                connecting = false
                status.value = "подключено ✓"
                send("info")
                if (leash.value) send("leash on")
                if (guard.value) send("guard on")
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) {
            main.post { busy = false; pump() }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onBytes(value)
        }

        @Deprecated("Android 12 и старше")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) onBytes(c.value ?: return)
        }
    }

    private fun onBytes(b: ByteArray) {
        val copy = b.copyOf()
        main.post {
            for (x in copy) {
                if (x == 0x1E.toByte()) {
                    val msg = String(inBuf.toByteArray(), Charsets.UTF_8)
                    inBuf.reset()
                    handle(msg)
                } else inBuf.write(x.toInt())
            }
        }
    }

    private fun handle(msg: String) {
        when {
            msg.startsWith("EVT:") -> onEvent(msg.removePrefix("EVT:").trim())
            msg.startsWith("{\"os\"") -> info.value = try { JSONObject(msg) } catch (_: Exception) { null }
            else -> addLog(msg)
        }
    }

    private fun addLog(s: String) {
        log.add(0, s)
        while (log.size > 25) log.removeAt(log.lastIndex)
    }

    private fun onEvent(e: String) {
        when (e) {
            "findphone" -> raiseAlarm("Стик ищет телефон — я здесь!")
            "btnA" -> toggleTorch()
            "moved" -> raiseAlarm("ТРЕВОГА: стик сдвинули!")
        }
        addLog("⚡ событие: $e")
    }

    fun raiseAlarm(text: String) {
        alarm.value = text
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone?.stop()
            ringtone = RingtoneManager.getRingtone(ctx, uri)?.also { it.play() }
            main.postDelayed({ ringtone?.stop() }, 5000)
        } catch (_: Exception) {}
        try {
            ctx.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 600), -1))
        } catch (_: Exception) {}
    }

    fun stopAlarm() { ringtone?.stop(); alarm.value = "" }

    private fun toggleTorch() {
        try {
            val cam = ctx.getSystemService(CameraManager::class.java) ?: return
            val id = cam.cameraIdList.firstOrNull {
                cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            torchOn = !torchOn
            cam.setTorchMode(id, torchOn)
        } catch (_: Exception) {}
    }
}

// =====================================================================
//  Экран «Помощник»
// =====================================================================
@Composable
fun HelperScreen(back: () -> Unit) {
    val perms = if (Build.VERSION.SDK_INT >= 31)
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    Page("Помощник M5", back) {
        PermGate(perms, "Чтобы найти стик по Bluetooth, нужно разрешение «Устройства поблизости».") { HelperBody() }
    }
}

@Composable
fun HelperBody() {
    val ready = Helper.ready.value
    if (Helper.alarm.value.isNotEmpty()) {
        Lcd {
            T("🚨 " + Helper.alarm.value, 18, true, Coral)
            Btn("Стоп тревога") { Helper.stopAlarm() }
        }
        Gap()
    }
    Lcd {
        T("Связь: ${Helper.status.value}", 16, true)
        if (!ready) Btn("Подключить стик") { Helper.connect() }
        else Btn("Отключить") { Helper.disconnect() }
    }
    if (!ready) {
        Gap()
        T("Стик должен быть прошит VOLT-OS 0.3 и включён. Телефон остаётся в своём интернете — связь идёт по Bluetooth.", 13, color = Pale)
        return
    }
    Gap()
    val i = Helper.info.value
    Lcd {
        T("${i?.optString("os") ?: "VOLT-OS"} · ${i?.optString("board") ?: ""}", 15, true)
        T("Батарея стика: ${i?.optInt("battery") ?: 0}%", 14)
        T("Шаги: ${i?.optInt("steps") ?: 0} · VOLTcoin: ${i?.optInt("coins") ?: 0}", 14)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Обновить") { Helper.send("info") }
            Btn("Сброс шагов") { Helper.send("steps reset"); Helper.send("info") }
        }
    }
    Gap()
    Lcd {
        Btn("🔊 Найти стик", Modifier.fillMaxWidth()) { Helper.send("find") }
        ToggleRow("🚨 Охрана (тревога, если сдвинут)", Helper.guard.value) {
            Helper.guard.value = it; Helper.send(if (it) "guard on" else "guard off")
        }
        ToggleRow("🧲 Поводок (если отойдёшь далеко)", Helper.leash.value) {
            Helper.leash.value = it; Helper.send(if (it) "leash on" else "leash off")
        }
        Btn("⛏ Майнить блок", Modifier.fillMaxWidth()) { Helper.send("mine 4") }
    }
    Gap()
    Lcd {
        T("Кнопки на стике", 16, true)
        T("A коротко — фонарик телефона", 13)
        T("A держать — телефон звонит (найти телефон)", 13)
        T("B — светодиод на стике", 13)
    }
    Gap()
    Lcd {
        T("Журнал", 16, true)
        if (Helper.log.isEmpty()) T("пока пусто", 13)
        Helper.log.forEach { T(it, 13) }
    }
}

@Composable
fun ToggleRow(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { T(text, 14) }
        Switch(
            checked = on, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Coral)
        )
    }
}
