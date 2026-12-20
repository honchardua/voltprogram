package com.volt8.app

import android.content.Context
import android.hardware.ConsumerIrManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.BatteryManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Цвета VOLT-8 ----------
val Cobalt = Color(0xFF2747D6)
val Cobalt2 = Color(0xFF1A33A8)
val Mint = Color(0xFFCDEEDD)
val Ink = Color(0xFF0B2B22)
val Coral = Color(0xFFFF6A4D)
val Pale = Color(0xFFC9D3FF)
val Mono = FontFamily.Monospace

class MainActivity : ComponentActivity() {
    val nfcTag = mutableStateOf<TagInfo?>(null)
    val nfcStatus = mutableStateOf("")
    @Volatile var pendingWrite: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Helper.init(this)
        setContent { MaterialTheme { VoltApp(this) } }
    }

    // NFC работает в "режиме чтения", только пока открыт экран NFC
    fun startNfc() {
        val adapter = NfcAdapter.getDefaultAdapter(this) ?: return
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V
        adapter.enableReaderMode(this, { tag -> onTag(tag) }, flags, null)
    }

    fun stopNfc() {
        try { NfcAdapter.getDefaultAdapter(this)?.disableReaderMode(this) } catch (_: Exception) {}
    }

    private fun onTag(tag: Tag) {
        val text = pendingWrite
        val msg = if (text != null) { pendingWrite = null; writeTag(tag, text) } else "Метка прочитана"
        val info = readTag(tag)
        runOnUiThread { nfcTag.value = info; nfcStatus.value = msg }
    }
}

data class AppItem(val id: String, val name: String, val desc: String, val ok: Boolean = true)

@Composable
fun VoltApp(act: MainActivity) {
    val ctx = LocalContext.current
    var screen by rememberSaveable { mutableStateOf("menu") }
    val hasNfc = remember { NfcAdapter.getDefaultAdapter(ctx) != null }
    val hasIr = remember {
        (ctx.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager)?.hasIrEmitter() == true
    }
    val apps = listOf(
        AppItem("helper", "Помощник M5", "стик по Bluetooth: охрана, поиск, фонарик"),
        AppItem("m5", "VOLT-OS по Wi-Fi", "M5Stick: панель и терминал"),
        AppItem("nfc", "NFC", "читать и записывать свои метки", hasNfc),
        AppItem("ir", "ИК-пульт", if (hasIr) "телевизор LG / Samsung" else "через стик-помощник", hasIr || Helper.ready.value),
        AppItem("wifi", "Wi-Fi радар", "сети вокруг и их сигнал"),
        AppItem("bt", "Bluetooth радар", "устройства рядом"),
        AppItem("magnet", "Детектор магнитов", "найти магнит или металл"),
        AppItem("level", "Уровень", "проверить, ровно ли"),
        AppItem("light", "Люксметр", "сколько света вокруг"),
        AppItem("morse", "Морзе-фонарик", "передать текст светом"),
        AppItem("radio", "Радио", "интернет-станции со всего мира"),
        AppItem("scope", "Осциллограф", "форма звуковой волны"),
        AppItem("spectrum", "Спектр звука", "из каких частот звук"),
        AppItem("noise", "Шумомер", "громкость в дБ"),
        AppItem("siggen", "Генератор сигналов", "синус, квадрат, пила, свип"),
        AppItem("morserx", "Морзе-приём", "расшифровка на слух"),
        AppItem("emf", "ЭМ-поле", "искать провода и магниты"),
        AppItem("ref", "Справочник", "резисторы, Ом, антенна"),
        AppItem("snake", "Змейка", "мини-игра"),
        AppItem("info", "Об устройстве", "что есть в этом телефоне"),
    )
    val back = { screen = "menu" }
    when (screen) {
        "helper" -> HelperScreen(back)
        "m5" -> ModuleScreen(back)
        "nfc" -> NfcScreen(act, back)
        "ir" -> IrScreen(back)
        "wifi" -> WifiScreen(back)
        "bt" -> BtScreen(back)
        "magnet" -> MagnetScreen(back)
        "level" -> LevelScreen(back)
        "light" -> LightScreen(back)
        "morse" -> MorseScreen(back)
        "radio" -> RadioNetScreen(back)
        "scope" -> ScopeScreen(back)
        "spectrum" -> SpectrumScreen(back)
        "noise" -> NoiseScreen(back)
        "siggen" -> SigGenScreen(back)
        "morserx" -> MorseRxScreen(back)
        "emf" -> EmfScreen(back)
        "ref" -> RefScreen(back)
        "snake" -> SnakeScreen(back)
        "info" -> InfoScreen(back)
        else -> Menu(apps) { screen = it }
    }
}

@Composable
fun Menu(apps: List<AppItem>, open: (String) -> Unit) {
    Shell {
        StatusLine()
        Gap(16)
        Text("VOLT-8", color = Color.White, fontSize = 36.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
        Text("карманный мультитул", color = Pale, fontFamily = Mono)
        Gap(16)
        apps.forEach { a ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (a.ok) Mint else Mint.copy(alpha = 0.55f))
                    .clickable { open(a.id) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    T(a.name, 18, true)
                    T(if (a.ok) a.desc else "нет в этом телефоне", 13)
                }
                T("▶", 18, true, Coral)
            }
            Gap(8)
        }
    }
}

@Composable
fun StatusLine() {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(10_000) } }
    val bat = remember(now) {
        ctx.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
    }
    Row(Modifier.fillMaxWidth()) {
        T(SimpleDateFormat("HH:mm", Locale.getDefault()).format(now), 14, true, Color.White)
        Spacer(Modifier.weight(1f))
        T("BAT $bat%", 14, true, Color.White)
    }
}

// ---------- Общие детали интерфейса ----------
@Composable
fun Shell(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Cobalt, Cobalt2)))
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        content = content
    )
}

@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Shell {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "◀ Назад", color = Color.White, fontFamily = Mono, fontSize = 16.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onBack).padding(10.dp)
            )
            Spacer(Modifier.weight(1f))
            Text(title, color = Color.White, fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Gap(12)
        content()
    }
}

@Composable
fun Lcd(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Mint).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content
    )
}

@Composable
fun T(text: String, size: Int = 16, bold: Boolean = false, color: Color = Ink) {
    Text(
        text, color = color, fontSize = size.sp, fontFamily = Mono,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
    )
}

@Composable
fun Btn(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier, enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Coral, contentColor = Color.White)
    ) { Text(text, fontFamily = Mono, fontWeight = FontWeight.Bold) }
}

@Composable
fun Gap(h: Int = 12) = Spacer(Modifier.height(h.dp))
