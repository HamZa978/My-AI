package krd.kurdishai

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Notification access: keeps the latest notifications in memory (never on disk)
 * so the assistant can read them aloud and answer them.
 */
class NotifService : NotificationListenerService() {

    class Item(
        val key: String, val pkg: String, val app: String, val title: String, val text: String,
        val time: Long, val sbn: StatusBarNotification, val canReply: Boolean
    )

    companion object {
        @Volatile var instance: NotifService? = null
            private set
        private val list = ArrayList<Item>()

        fun items(): List<Item> = synchronized(list) { list.toList() }

        fun enabled(ctx: Context): Boolean {
            if (instance != null) return true
            return try {
                if (Build.VERSION.SDK_INT >= 27) {
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.isNotificationListenerAccessGranted(ComponentName(ctx, NotifService::class.java))
                } else {
                    Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")?.contains(ctx.packageName + "/") == true
                }
            } catch (e: Exception) {
                false
            }
        }

        fun replyAction(n: Notification): Notification.Action? =
            n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }

        fun reply(ctx: Context, item: Item, text: String): Boolean {
            val action = replyAction(item.sbn.notification) ?: return false
            val inputs = action.remoteInputs ?: return false
            val intent = Intent()
            val results = Bundle()
            for (ri in inputs) results.putCharSequence(ri.resultKey, text)
            RemoteInput.addResultsToIntent(inputs, intent, results)
            return try {
                action.actionIntent.send(ctx, 0, intent)
                true
            } catch (e: PendingIntent.CanceledException) {
                false
            } catch (e: Exception) {
                false
            }
        }

        fun open(ctx: Context, item: Item): Boolean {
            val pi = item.sbn.notification.contentIntent ?: return false
            return try {
                if (Build.VERSION.SDK_INT >= 34) {
                    @Suppress("DEPRECATION")
                    val opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                        .toBundle()
                    pi.send(ctx, 0, null, null, null, null, opts)
                } else {
                    pi.send()
                }
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        try {
            activeNotifications?.sortedBy { it.postTime }?.forEach { add(it) }
        } catch (e: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) add(sbn)
    }

    @Suppress("DEPRECATION")
    private fun add(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        val title = (ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: ex.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
        var text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val messages = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (messages != null && messages.isNotEmpty()) {
            val lines = messages.takeLast(5).mapNotNull { p ->
                val b = p as? Bundle ?: return@mapNotNull null
                val t = b.getCharSequence("text")?.toString() ?: return@mapNotNull null
                val who = b.getCharSequence("sender")?.toString()
                if (who.isNullOrBlank()) t else "$who: $t"
            }
            if (lines.isNotEmpty()) text = lines.joinToString("\n")
        } else {
            val lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            if (lines != null && lines.isNotEmpty()) text = lines.takeLast(5).joinToString("\n") { it.toString() }
        }
        if (title.isBlank() && text.isBlank()) return
        val item = Item(sbn.key, sbn.packageName, label(sbn.packageName), title, text, sbn.postTime, sbn, replyAction(n) != null)
        synchronized(list) {
            list.removeAll { it.key == item.key }
            list.add(0, item)
            while (list.size > 60) list.removeAt(list.size - 1)
        }
    }

    private fun label(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }
}
