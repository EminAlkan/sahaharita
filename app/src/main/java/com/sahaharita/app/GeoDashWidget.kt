package com.sahaharita.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ana ekran widget'ı: bugün alınan / hedef, takipler, bu ay. Veriyi uygulama gönderir. */
class GeoDashWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, build(context)) }
    }

    companion object {
        private const val PREFS = "geodash_widget"

        fun push(context: Context, json: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("data", json).apply()
            refresh(context)
        }

        fun refresh(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, GeoDashWidget::class.java))
            if (ids.isNotEmpty()) ids.forEach { mgr.updateAppWidget(it, build(context)) }
        }

        private fun nf(n: Double): String {
            return if (n >= 1_000_000) String.format(Locale("tr", "TR"), "%.2f mn", n / 1_000_000)
            else String.format(Locale("tr", "TR"), "%,.0f", n)
        }

        private fun build(context: Context): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_today)
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            v.setTextViewText(R.id.w_date, SimpleDateFormat("d MMM", Locale("tr", "TR")).format(Date()))
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("data", null)
            if (raw == null) {
                v.setTextViewText(R.id.w_big, "–")
                v.setTextViewText(R.id.w_big_sub, "")
                v.setTextViewText(R.id.w_foot, "Uygulamayı bir kez açın")
                v.setProgressBar(R.id.w_prog, 100, 0, false)
            } else {
                val j = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
                val sameDay = j.optString("day") == today
                val al = if (sameDay) j.optInt("alToday") else 0
                val goal = j.optInt("goalDay")
                v.setTextViewText(R.id.w_big, al.toString())
                v.setTextViewText(R.id.w_big_sub, if (goal > 0) "/ $goal bugün alındı" else "bugün alındı")
                v.setProgressBar(R.id.w_prog, 100, if (goal > 0) minOf(100, al * 100 / goal) else 0, false)
                val parts = mutableListOf<String>()
                if (sameDay) parts += "${j.optInt("fuToday")} takip"
                parts += "Bu ay ${j.optInt("alMonth")}" + (if (j.optInt("goalMonth") > 0) "/${j.optInt("goalMonth")}" else "")
                val kwh = j.optDouble("kwhMonth", 0.0)
                if (kwh > 0) parts += nf(kwh) + " kWh"
                parts += "Toplam ${j.optInt("done")}/${j.optInt("total")}"
                v.setTextViewText(R.id.w_foot, parts.joinToString(" · "))
            }
            val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(context, 7, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            return v
        }
    }
}
