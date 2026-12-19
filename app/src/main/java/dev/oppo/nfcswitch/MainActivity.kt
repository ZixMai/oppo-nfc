package dev.oppo.nfcswitch

import android.content.Intent
import android.nfc.NfcAdapter
import androidx.core.net.toUri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val controller by lazy { Controller.get(this) }
    private var nfcOn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val scheme = if (isSystemInDarkTheme()) darkColorScheme(
                primary = Mint, onPrimary = Ink, background = Color(0xFF101A20),
                surface = Color(0xFF1C292F), surfaceVariant = Color(0xFF2C3B41),
                onSurfaceVariant = Color(0xFFBAC9CA)
            ) else lightColorScheme(
                primary = Color(0xFF006957), onPrimary = Color.White,
                background = Color(0xFFF2F5F5), surface = Color.White,
                onSurface = Ink, onBackground = Ink, surfaceVariant = Color(0xFFE4ECEC),
                onSurfaceVariant = Color(0xFF56686F)
            )
            MaterialTheme(colorScheme = scheme) {
                val rules by controller.prefs.collectAsStateWithLifecycle(initialValue = null)
                var picker by rememberSaveable { mutableStateOf(false) }
                var diagnostics by rememberSaveable { mutableStateOf(false) }
                Surface(Modifier.fillMaxSize(), color = scheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        rules?.let { current ->
                            if (picker) {
                                BackHandler { picker = false }
                                AppPicker(current, controller) { picker = false }
                            } else if (diagnostics) {
                                BackHandler { diagnostics = false }
                                Diagnostics(controller) { diagnostics = false }
                            } else Dashboard(current, controller, nfcOn, { picker = true }, { diagnostics = true })
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        nfcOn = NfcAdapter.getDefaultAdapter(this)?.isEnabled == true
        controller.refresh()
    }
}

private val Ink = Color(0xFF102C38)
private val Mint = Color(0xFF95F2D1)
internal val panel = RoundedCornerShape(22.dp)

@Composable
private fun Dashboard(rules: Rules, control: Controller, nfcOn: Boolean,
                      openPicker: () -> Unit, openDiagnostics: () -> Unit) {
    val context = LocalContext.current
    val current by control.wallet.collectAsStateWithLifecycle()
    val connected by control.connected.collectAsStateWithLifecycle()
    val permitted by control.granted.collectAsStateWithLifecycle()
    val busy by control.busy.collectAsStateWithLifecycle()
    val error by control.message.collectAsStateWithLifecycle()
    val usage by control.usageAllowed.collectAsStateWithLifecycle()
    var manual by remember { mutableStateOf<Wallet?>(null) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val ready = connected && permitted && rules.apps.isNotEmpty() && current != Wallet.UNKNOWN
    val status = when {
        !permitted -> "Нужно разрешение через ADB"
        !connected -> "Включите службу NFC Switch"
        rules.apps.isEmpty() -> "Выберите приложения для запуска"
        current == Wallet.UNKNOWN -> "Проверьте кошелёк в настройках"
        rules.enabled -> "Возврат после выхода из приложения"
        else -> "На паузе"
    }
    // A return timer can still be active when this screen opens.
    LaunchedEffect(rules.session, rules.delayMs) {
        delay(rules.delayMs + 300L)
        control.refresh()
    }
    Column(
        Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("NFC Switch", Modifier.weight(1f), fontSize = 29.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }) {
                Text(if (nfcOn) "NFC включён" else "NFC выключен")
            }
        }
        WalletCard(current, busy, permitted) { manual = it }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        Surface(shape = panel) {
            Column {
                Option("Автопереключение", status, rules.enabled, !busy && (ready || rules.enabled)) {
                    control.configure { r -> r.copy(enabled = !r.enabled) }
                }
                DividerLine()
                MenuRow("Приложения", "Выбрано · ${rules.apps.size}", openPicker)
                DividerLine()
                MenuRow("Журнал переключений", "Открыть", openDiagnostics)
            }
        }
        Surface(shape = panel) {
            Column {
                Option("При блокировке", "Вернуть Access Card", rules.resetOnLock) {
                    control.configure { r -> r.copy(resetOnLock = !r.resetOnLock) }
                }
                DividerLine()
                Option("Вибрация", "После смены кошелька на Google Wallet", rules.vibrate) {
                    control.configure { r -> r.copy(vibrate = !r.vibrate) }
                }
                DividerLine()
                Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Text("Задержка возврата", fontWeight = FontWeight.Medium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(300, 800, 1500).forEach { ms ->
                            FilterChip(selected = rules.delayMs == ms, onClick = {
                                control.configure { it.copy(delayMs = ms) }
                            }, label = { Text("$ms мс") })
                        }
                    }
                }
            }
        }
        SectionTitle("Настройка")
        Surface(shape = panel) {
            Column {
                MenuRow("Право записи", if (permitted) "Выдано" else "Как выдать", { showHelp = true })
                DividerLine()
                MenuRow("Служба NFC Switch", if (connected) "Работает" else "Включить", {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                })
                DividerLine()
                MenuRow("Статистика использования", if (usage) "Доступ есть" else "Разрешить", {
                    val screen = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    runCatching { context.startActivity(screen.setData("package:${context.packageName}".toUri())) }
                        .onFailure { context.startActivity(screen.setData(null)) }
                })
                DividerLine()
                MenuRow("Кошелёк по умолчанию", "Система", {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NFC_PAYMENT_SETTINGS)) }
                        .onFailure { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
                })
            }
        }
        Text("Статистика нужна для резервной проверки активного приложения. " +
            "Содержимое окон не читается. NFC включается отдельно. Версия 0.1.2",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (showHelp) AlertDialog(
        onDismissRequest = { showHelp = false }, title = { Text("Право записи") },
        text = { SelectionContainerForCommand() },
        confirmButton = { TextButton({ showHelp = false }) { Text("Закрыть") } }
    )
    manual?.let { target ->
        AlertDialog(
            onDismissRequest = { manual = null },
            title = { Text("Выбрать ${target.title}?") },
            text = { Text("Кошелёк изменится для всей системы. Автопереключение будет поставлено на паузу.") },
            confirmButton = { TextButton({ control.manual(target); manual = null }) { Text("Выбрать") } },
            dismissButton = { TextButton({ manual = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun Diagnostics(control: Controller, back: () -> Unit) {
    val lines by control.journal.entries.collectAsStateWithLifecycle()
    Column(Modifier.widthIn(max = 600.dp).fillMaxSize().padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Журнал", Modifier.weight(1f), fontSize = 25.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { control.journal.clear() }) { Text("Очистить") }
            TextButton(back) { Text("Готово") }
        }
        Text("Последние 120 событий на этом телефоне. В журнале видны пакеты выбранных приложений. " +
            "Подтверждение кошелька не означает успешную оплату.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        Surface(shape = panel, modifier = Modifier.fillMaxWidth().weight(1f)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(if (lines.isEmpty()) "Событий пока нет" else lines.asReversed().joinToString("\n\n"),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SelectionContainerForCommand() {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text("Разрешение позволяет менять системные настройки. NFC Switch записывает только выбор " +
            "кошелька. Для выдачи выполните на компьютере с ADB\n\n" +
            "adb shell pm grant dev.oppo.nfcswitch android.permission.WRITE_SECURE_SETTINGS\n\n" +
            "Для отзыва замените grant на revoke.")
    }
}

@Composable
private fun WalletCard(wallet: Wallet, busy: Boolean, permitted: Boolean, choose: (Wallet) -> Unit) {
    Box(Modifier.fillMaxWidth().background(
        Brush.linearGradient(listOf(Ink, Color(0xFF155449))), RoundedCornerShape(28.dp))) {
        Canvas(Modifier.size(76.dp).align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp)) {
            for (i in 1..4) {
                val radius = size.width * (0.12f + i * 0.095f)
                drawArc(Mint, -42f, 84f, false, Offset(size.width * .28f - radius,
                    size.height / 2 - radius), Size(radius * 2, radius * 2),
                    style = Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
        }
        Column(Modifier.padding(20.dp)) {
            Text("КОШЕЛЁК ПО УМОЛЧАНИЮ", color = Mint, fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
            Text(if (busy) "Переключение…" else wallet.title,
                Modifier.padding(top = 6.dp, end = 36.dp, bottom = 22.dp),
                fontSize = 27.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Wallet.ACCESS, Wallet.GOOGLE).forEach { target ->
                    val active = target == wallet
                    Surface(Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                        color = if (active) Mint else Color.White.copy(alpha = .13f)) {
                        Box(Modifier.clickable(enabled = permitted && !busy && !active,
                            role = Role.Button) { choose(target) }.heightIn(min = 48.dp),
                            contentAlignment = Alignment.Center) {
                            Text(target.title, color = if (active) Ink else Color.White,
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionTitle(label: String) {
    Text(label, Modifier.padding(start = 4.dp), fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun DividerLine() {
    HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.surfaceVariant)
}

@Composable
private fun Option(title: String, description: String, checked: Boolean,
                   enabled: Boolean = true, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Switch, onClick = click)
        .padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun MenuRow(title: String, value: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Text("$value  ›", color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium)
    }
}
