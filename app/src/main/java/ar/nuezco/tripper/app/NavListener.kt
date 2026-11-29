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
        /** True while Android has the listener bound (notification access granted and active). */
        @Volatile var bound = false
        /** Diagnostics: how many notifications each app sent while the listener was active. */
        val seen = java.util.concurrent.ConcurrentHashMap<String, Int>()
    }

    private val main = Handler(Looper.getMainLooper())
    private var lastKey: String? = null

    override fun onCreate() {
        super.onCreate()
        PodController.init(this)
    }

    override fun onListenerConnected() {
        bound = true
        main.post { PodLog.add("Lector de notificaciones activo") }
        // Navigation may already be running: read what is on screen now.
        runCatching { activeNotifications }.getOrNull()?.forEach { handle(it) }
    }

    override fun onListenerDisconnected() {
        bound = false
        main.post { PodLog.add("Lector de notificaciones desactivado por Android") }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn)

    private fun handle(sbn: StatusBarNotification) {
        seen.merge(sbn.packageName, 1, Int::plus)
        if (sbn.notification?.category == Notification.CATEGORY_CALL) {
            // Android 12+ call notifications say whether the call is ringing (1) or already answered (2).
            val type = sbn.notification.extras?.getInt("android.callType", 1) ?: 1
            val ringing = type == 1
            val title = sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            // A saved contact shows its name: look up its number in the phone book (needs contacts permission).
            val caller = if ((title?.count { it.isDigit() } ?: 0) >= 3) title else numberForName(title) ?: title
            main.post { PodController.onCall(ringing, caller) }
            return
        }
        val app = NAV_APPS[sbn.packageName] ?: return
        val n = sbn.notification ?: return
        val e = n.extras
        fun s(key: String) = e?.getCharSequence(key)?.toString()?.trim().orEmpty()
        val title = s(Notification.EXTRA_TITLE)
        val text = s(Notification.EXTRA_TEXT)
        val big = s(Notification.EXTRA_BIG_TEXT)
        val sub = s(Notification.EXTRA_SUB_TEXT)
        val info = s(Notification.EXTRA_INFO_TEXT)
        val summary = s(Notification.EXTRA_SUMMARY_TEXT)
        val ticker = n.tickerText?.toString()?.trim().orEmpty()

        val raw = listOf(title, text, big, sub, info, summary, ticker).filter { it.isNotEmpty() }.joinToString(" | ")
        val key = "${sbn.packageName}|$raw"
        if (key == lastKey) return
        lastKey = key
        lastRaw = "$app: ${raw.ifEmpty { "(sin texto: la app usa un diseño propio)" }}"

        val parsed = ManeuverParser.parse(
            primary = listOf(title, text, big, ticker),
            secondary = listOf(sub, info, summary),
        )
        main.post {
            PodLog.add(lastRaw)
            if (parsed != null) PodController.onNavigation(sbn.packageName, parsed)
            else PodLog.add("No se reconoció la maniobra")
        }
    }

    private fun numberForName(name: String?): String? {
        if (name.isNullOrBlank()) return null
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            contentResolver.query(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?",
                arrayOf(name), null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification?.category == Notification.CATEGORY_CALL) {
            main.post { PodController.onCall(false) }
            return
        }
        if (sbn.packageName !in NAV_APPS) return
        lastKey = null
        main.post { PodController.onNavigationEnded(sbn.packageName) }
    }
}
