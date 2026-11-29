package ar.nuezco.tripper.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small in-memory log shown in the app, to see what goes to and from the pod. */
object PodLog {
    private const val MAX = 200
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized fun add(line: String) {
        lines.addLast("${fmt.format(Date())}  $line")
        while (lines.size > MAX) lines.removeFirst()
    }

    @Synchronized fun text(): String = lines.reversed().joinToString("\n")

    @Synchronized fun clear() = lines.clear()
}
