package ar.nuezco.tripper.app

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import ar.nuezco.tripper.protocol.ManeuverParser

/**
 * Reads the turn-by-turn notification of navigation apps and forwards it to the pod.
 * Needs "Notification access" for Tripper Plus in Android settings.
 */
class NavListener : NotificationListenerService() {

    companion object {
        val NAV_APPS = mapOf(
            "com.google.android.apps.maps" to "Google Maps",
            "net.osmand" to "OsmAnd",
            "net.osmand.plus" to "OsmAnd+",
            "app.organicmaps" to "Organic Maps",
            "app.comaps.fdroid" to "CoMaps",
            "app.comaps" to "CoMaps",
            "com.waze" to "Waze",
        )
        /** Last raw texts received, shown in the app to help tune the parser. */
        @Volatile var lastRaw: String = ""
    }

    private val main = Handler(Looper.getMainLooper())
    private var lastKey: String? = null

    override fun onCreate() {
        super.onCreate()
        PodController.init(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = NAV_APPS[sbn.packageName] ?: return
        val n = sbn.notification ?: return
        // Navigation instructions come in an ongoing notification.
        if (n.flags and Notification.FLAG_ONGOING_EVENT == 0) return
        val e = n.extras ?: return
        fun s(key: String) = e.getCharSequence(key)?.toString()?.trim().orEmpty()
        val title = s(Notification.EXTRA_TITLE)
        val text = s(Notification.EXTRA_TEXT)
        val big = s(Notification.EXTRA_BIG_TEXT)
        val sub = s(Notification.EXTRA_SUB_TEXT)
        val info = s(Notification.EXTRA_INFO_TEXT)
        val summary = s(Notification.EXTRA_SUMMARY_TEXT)

        val raw = listOf(title, text, big, sub, info, summary).filter { it.isNotEmpty() }.joinToString(" | ")
        if (raw == lastKey) return
        lastKey = raw
        lastRaw = "$app: $raw"

        val parsed = ManeuverParser.parse(
            primary = listOf(title, text, big),
            secondary = listOf(sub, info, summary),
        )
        main.post {
            PodLog.add("$app: $raw")
            if (parsed != null) PodController.onNavigation(sbn.packageName, parsed)
            else PodLog.add("No se reconoció la maniobra")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName !in NAV_APPS) return
        if (sbn.notification?.flags?.and(Notification.FLAG_ONGOING_EVENT) == 0) return
        lastKey = null
        main.post { PodController.onNavigationEnded(sbn.packageName) }
    }
}
