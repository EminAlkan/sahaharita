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
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Her gün belirlenen saatte "gün sonu özeti" bildirimi. Veri, widget için kaydedilen özetten okunur. */
object DaySummary {
    const val CHANNEL = "gun_sonu"
    const val EXTRA = "daysum"
    private const val PREFS = "geodash_daysum"

    fun set(context: Context, on: Boolean, time: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).putString("time", time).apply()
        schedule(context)
    }

    fun schedule(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(context, 9101, Intent(context, DaySummaryReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        if (!p.getBoolean("on", false)) return
        val parts = (p.getString("time", "18:00") ?: "18:00").split(":")
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, parts.getOrNull(0)?.toIntOrNull() ?: 18)
            set(Calendar.MINUTE, parts.getOrNull(1)?.toIntOrNull() ?: 0)
            set(Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 30_000) add(Calendar.DAY_OF_YEAR, 1)
        }
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, c.timeInMillis, AlarmManager.INTERVAL_DAY, pi)
    }

    fun channel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL, "Gün sonu özeti", NotificationManager.IMPORTANCE_DEFAULT)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }
}

class DaySummaryReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        DaySummary.channel(context)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val raw = context.getSharedPreferences("geodash_widget", Context.MODE_PRIVATE).getString("data", null)
        val j = try { JSONObject(raw ?: "{}") } catch (_: Exception) { JSONObject() }
        val same = j.optString("day") == today
        val text = if (same) "Bugün ${j.optInt("alToday")} alındı · ${j.optInt("fuToday")} takip · bu ay ${j.optInt("alMonth")}. Dokunun, özeti paylaşın."
                   else "Bugün henüz işlem kaydedilmedi. Dokunun, özeti görün."
        val open = PendingIntent.getActivity(context, 9102,
            Intent(context, MainActivity::class.java).putExtra(DaySummary.EXTRA, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, DaySummary.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pin)
            .setColor(0xFF2554E8.toInt())
            .setContentTitle("Gün sonu özeti")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(context).notify(9103, n)
    }
}
