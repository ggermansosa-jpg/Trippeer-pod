package ar.nuezco.tripper.protocol

import java.text.Normalizer
import kotlin.math.roundToInt

/** A turn-by-turn instruction extracted from a navigation app's notification. */
data class NavInstruction(
    val icon: Int,
    val distanceMeters: Int?,
    val remainingMeters: Int?,
    val remainingMinutes: Int?,
    val arrival: Pair<Int, Int>?,
)

/**
 * Turns the text of a navigation notification (Google Maps, OsmAnd, Waze, Organic Maps) into pod icons and numbers.
 * Understands Spanish (Latin America / Argentina) and English.
 */
object ManeuverParser {

    private val ORDINALS = listOf(
        "primera" to 1, "segunda" to 2, "tercera" to 3, "cuarta" to 4, "quinta" to 5,
        "sexta" to 6, "septima" to 7, "octava" to 8, "novena" to 9,
        "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5,
        "sixth" to 6, "seventh" to 7, "eighth" to 8, "ninth" to 9,
    )

    private val EXIT_NUMBER = Regex("""(?<!\d)(\d)(?:\.\s*[aª]|ª|º|°|(?:st|nd|rd|th)\b)""")
    private val EXIT_NUMBER_AFTER = Regex("""(?:salida|exit)\s*(\d)""")
    private val DIST = Regex("""(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft)\b""")
    private val CLOCK = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)\b""")
    private val HOURS_MIN = Regex("""(\d+)\s*h(?:oras?|r|rs)?\s*(\d+)?\s*(?:min)?""")
    private val MINUTES = Regex("""(\d+)\s*min""")

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Maneuver icon from instruction text, or null if nothing recognisable. */
    fun iconFor(text: String, rightHandTraffic: Boolean = true): Int? {
        val t = normalize(text)
        val left = Regex("""\bizquierda\b|\bleft\b""").containsMatchIn(t)
        val right = Regex("""\bderecha\b|\bright\b""").containsMatchIn(t)
        fun side(l: Int, r: Int): Int? = when {
            left -> l
            right -> r
            else -> null
        }

        return when {
            "recalcul" in t || "rerout" in t || "cambiando la ruta" in t || "re-rout" in t -> Icons.REROUTING
            "rotonda" in t || "roundabout" in t || "glorieta" in t || "redondel" in t ->
                roundaboutExit(t)?.let { Icons.roundabout(it, rightHandTraffic) } ?: Icons.ROUNDABOUT_CCW
            Regex("""\ben u\b""").containsMatchIn(t) || "u-turn" in t || "u turn" in t || "retorno" in t || "media vuelta" in t -> Icons.UTURN
            "llegaste" in t || "has llegado" in t || "destino" in t || "arrived" in t || "destination" in t ||
                "arrive" in t -> Icons.DESTINATION
            "brusc" in t || "pronunciad" in t || "cerrad" in t || "sharp" in t ->
                side(Icons.SHARP_LEFT, Icons.SHARP_RIGHT)
            "leve" in t || "ligeramente" in t || "levemente" in t || "slight" in t || "suave" in t ->
                side(Icons.SLIGHT_LEFT, Icons.SLIGHT_RIGHT)
            "bifurca" in t || "fork" in t -> side(Icons.FORK_LEFT, Icons.FORK_RIGHT)
            "salida" in t || "exit" in t || "rampa" in t || "ramp" in t || "sal " in t || t.startsWith("sal") ->
                side(Icons.EXIT_LEFT, Icons.EXIT_RIGHT) ?: Icons.EXIT_RIGHT
            "mantente" in t || "mantenete" in t || "mantenerse" in t || "mantengase" in t || "keep" in t ||
                "carril" in t -> side(Icons.KEEP_LEFT, Icons.KEEP_RIGHT)
            "incorpora" in t || "merge" in t -> Icons.MERGE
            "ferry" in t || "balsa" in t -> Icons.FERRY
            left || right -> side(Icons.TURN_LEFT, Icons.TURN_RIGHT)
            "derecho" in t || "recto" in t || "continua" in t || "segui" in t || "sigue" in t ||
                "straight" in t || "continue" in t || "head " in t || "dirigite" in t || "dirigete" in t ||
                "toma " in t || "tomar" in t || "direccion" in t || "hacia" in t || "toward" in t ||
                "en direction" in t -> Icons.STRAIGHT
            else -> null
        }
    }

    fun roundaboutExit(normalized: String): Int? {
        EXIT_NUMBER.find(normalized)?.let { return it.groupValues[1].toInt() }
        EXIT_NUMBER_AFTER.find(normalized)?.let { return it.groupValues[1].toInt() }
        return ORDINALS.firstOrNull { (w, _) -> Regex("""\b$w\b""").containsMatchIn(normalized) }?.second
    }

    /** First distance in the text, in meters. */
    fun distanceMeters(text: String): Int? {
        val m = DIST.find(normalize(text)) ?: return null
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        return when (m.groupValues[2]) {
            "km" -> (v * 1000).roundToInt()
            "m" -> v.toInt()
            "mi" -> (v * 1609.34).toInt()
            "ft" -> (v * 0.3048).toInt()
            else -> null
        }
    }

    /**
     * Parse a whole notification. [primary] usually holds distance and/or instruction (title + text);
     * [secondary] usually holds ETA / remaining distance (sub text).
     */
    fun parse(primary: List<String>, secondary: List<String>, rightHandTraffic: Boolean = true): NavInstruction? {
        val main = primary.filter { it.isNotBlank() }
        val parsedIcon = main.asSequence().mapNotNull { iconFor(it, rightHandTraffic) }.firstOrNull()
        val dist = main.asSequence().mapNotNull { distanceMeters(it) }.firstOrNull()

        val sec = normalize(secondary.joinToString(" · "))
        // A navigation notification with a distance or an ETA but wording we don't know: show "straight on"
        // rather than nothing, so the distance still reaches the pod.
        val icon = parsedIcon
            ?: if (dist != null || CLOCK.containsMatchIn(sec) || MINUTES.containsMatchIn(sec)) Icons.STRAIGHT
            else return null
        val remaining = sec.split('·', '•', '-', '|').asSequence().mapNotNull { distanceMeters(it) }.firstOrNull()
        val arrival = CLOCK.find(sec)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val minutes = HOURS_MIN.find(sec)?.let { m ->
            m.groupValues[1].toInt() * 60 + (m.groupValues[2].toIntOrNull() ?: 0)
        } ?: MINUTES.find(sec)?.groupValues?.get(1)?.toIntOrNull()

        return NavInstruction(icon, dist, remaining, minutes, arrival)
    }
}
