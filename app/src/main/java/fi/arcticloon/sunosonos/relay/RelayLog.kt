package fi.arcticloon.sunosonos.relay

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Last requests the relay handled, shown in settings → relay, so playback failures can be traced. */
object RelayLog {
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    fun add(line: String) = _lines.update { (listOf("${fmt.format(Date())} $line") + it).take(30) }
    fun clear() = _lines.update { emptyList() }
}
