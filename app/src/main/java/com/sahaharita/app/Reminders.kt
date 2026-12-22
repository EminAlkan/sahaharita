package com.sahaharita.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * Takip hatırlatmaları: sayfa (android-bridge.js) listeyi gönderir, burada telefonun
 * alarm servisine kurulur. Uygulama kapalıyken ve telefon yeniden başlasa da çalışır.
 */
object Reminders {
    const val CHANNEL_ID = "takip_hatirlatma"
    const val EXTRA_UID = "uid"
    private const val PREFS = "reminders"
    private const val KEY_LIST = "list"

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Takip hatırlatmaları", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Arama ve ziyaret saati geldiğinde uyarır"
                enableVibration(true)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    /** Eski hatırlatmaları iptal eder, yenilerini kurar. */
    fun replaceAll(context: Context, json: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        parse(prefs.getString(KEY_LIST, "[]")).forEach { cancel(context, it.optString("key")) }
        prefs.edit().putString(KEY_LIST, json).apply()
        scheduleAll(context, parse(json))
    }

    /** Telefon yeniden başladığında ya da uygulama güncellendiğinde kayıtlı listeyi tekrar kurar. */
    fun restore(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        scheduleAll(context, parse(prefs.getString(KEY_LIST, "[]")))
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    private fun scheduleAll(context: Context, items: List<JSONObject>) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val exact = canScheduleExact(context)
        items.filter { it.optLong("at") > now }.forEach { item ->
            val pi = pending(context, item, create = true) ?: return@forEach
            val at = item.optLong("at")
            try {
                if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }
    }

    private fun cancel(context: Context, key: String) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context, key.hashCode(), Intent(context, ReminderReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun pending(context: Context, item: JSONObject, create: Boolean): PendingIntent? {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra("key", item.optString("key"))
            putExtra("title", item.optString("title"))
            putExtra("text", item.optString("text"))
            putExtra(EXTRA_UID, item.optString("uid"))
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(context, item.optString("key").hashCode(), intent, flags)
    }

    private fun parse(json: String?): List<JSONObject> = try {
        val arr = JSONArray(json ?: "[]")
        (0 until arr.length()).map { arr.getJSONObject(it) }
    } catch (e: Exception) {
        emptyList()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        Reminders.createChannel(context)
        val key = intent.getStringExtra("key").orEmpty()
        val uid = intent.getStringExtra(Reminders.EXTRA_UID).orEmpty()
        val title = intent.getStringExtra("title").orEmpty()
        val text = intent.getStringExtra("text").orEmpty()

        // Bildirime dokununca uygulama açılır; takip kaydıysa doğrudan o kaydın detayı gelir
        val open = PendingIntent.getActivity(
            context, key.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(Reminders.EXTRA_UID, uid)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, Reminders.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pin)
            .setColor(0xFF2554E8.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(context).notify(key.hashCode(), n)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try { DaySummary.schedule(context) } catch (_: Exception) {}
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> Reminders.restore(context)
        }
    }
}
