package dev.oppo.nfcswitch

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Entry(val pkg: String, val label: String)

private fun loadApps(pm: PackageManager, self: String): List<Entry> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0).asSequence()
        .filter { it.activityInfo.packageName != self }
        .distinctBy { it.activityInfo.packageName }
        .map { Entry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .sortedBy { it.label.lowercase() }.toList()
}

@Composable
internal fun AppPicker(rules: Rules, control: Controller, back: () -> Unit) {
    val context = LocalContext.current
    val pm = context.packageManager
    var query by rememberSaveable { mutableStateOf("") }
    var selectedOnly by rememberSaveable { mutableStateOf(false) }
    val apps by produceState<List<Entry>?>(null) {
        value = withContext(Dispatchers.IO) { loadApps(pm, context.packageName) }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query, selectedOnly) { list.scrollToItem(0) }
    val matches = remember(apps, query, selectedOnly, rules.apps) {
        val installed = apps.orEmpty()
        val missing = rules.apps.minus(installed.map { it.pkg }.toSet())
            .map { Entry(it, "Приложение недоступно") }
        (missing + installed).filter {
            (!selectedOnly || it.pkg in rules.apps) &&
                (it.label.contains(query.trim(), true) || it.pkg.contains(query.trim(), true))
        }
    }

    Column(Modifier.widthIn(max = 600.dp).fillMaxSize().padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Приложения", Modifier.weight(1f), fontSize = 25.sp, fontWeight = FontWeight.Bold)
            TextButton(back) { Text("Готово") }
        }
        Text("При открытии выбранных приложений кошельком по умолчанию станет Google Wallet. " +
            "После выхода возвращается Access Card.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 12.dp),
            singleLine = true, placeholder = { Text("Название или пакет") }, shape = panel,
            trailingIcon = { if (query.isNotEmpty()) TextButton({ query = "" }) { Text("Очистить") } })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!selectedOnly, { selectedOnly = false }, { Text("Все") })
            FilterChip(selectedOnly, { selectedOnly = true }, { Text("Выбрано · ${rules.apps.size}") })
        }
        when {
            apps == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            matches.isEmpty() -> Text(if (selectedOnly && rules.apps.isEmpty())
                "Пока ничего не выбрано" else "Ничего не найдено", Modifier.padding(12.dp))
            else -> LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 16.dp), modifier = Modifier.weight(1f)) {
                items(matches, key = { it.pkg }) { entry ->
                    val selected = entry.pkg in rules.apps
                    val icon by produceState<ImageBitmap?>(null, entry.pkg) {
                        value = withContext(Dispatchers.IO) {
                            runCatching { pm.getApplicationIcon(entry.pkg)
                                .toBitmap(112, 112).asImageBitmap() }.getOrNull()
                        }
                    }
                    Surface(shape = panel) {
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) {
                            control.configure { r ->
                                r.copy(apps = if (entry.pkg in r.apps) r.apps - entry.pkg else r.apps + entry.pkg)
                            }
                        }.padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp)) {
                                icon?.let { Image(it, null, Modifier.fillMaxSize()) }
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(entry.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Medium)
                                Text(entry.pkg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(selected, null)
                        }
                    }
                }
            }
        }
    }
}
