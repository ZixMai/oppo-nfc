package dev.oppo.nfcswitch

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// Only wallet decisions and selected package names. No window text, card data or app history.
class Journal(context: Context, scope: CoroutineScope) {
    private val file = AtomicFile(context.noBackupFilesDir.resolve("switch.log"))
    val entries = MutableStateFlow<List<String>>(emptyList())
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val format = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")

    init {
        scope.launch(Dispatchers.IO) {
            entries.value = runCatching {
                file.readFully().decodeToString().lines().filter(String::isNotBlank).takeLast(120)
            }.getOrDefault(emptyList())
            for (event in queue) {
                if (event.isEmpty()) {
                    file.delete()
                    entries.value = emptyList()
                    continue
                }
                val lines = (entries.value + event).takeLast(120)
                entries.value = lines
                try {
                    val stream = file.startWrite()
                    try {
                        stream.write(lines.joinToString("\n").encodeToByteArray())
                        file.finishWrite(stream)
                    } catch (e: IOException) {
                        file.failWrite(stream)
                    }
                } catch (_: IOException) {
                    // Switching must still work when the diagnostic file cannot be saved.
                }
            }
        }
    }

    fun add(message: String) {
        queue.trySend(LocalDateTime.now().format(format) + "  " + message)
    }

    fun clear() { queue.trySend("") }
}
