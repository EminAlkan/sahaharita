package com.sahaharita.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Arayanı tanı: listedeki bir numara aradığında müşteri bilgileri bildirimle gösterilir.
 * Android'in "Arayan kimliği ve spam" (call screening) rolünü kullanır; arama kaydı ya da
 * telefon izni gerekmez. Android, bu servise yalnızca rehberde kayıtlı OLMAYAN numaraları iletir.
 */
object CallerId {
    private const val CHANNEL_ID = "arayan_tani"
    private const val FILE = "contacts.json"

    fun save(context: Context, json: String) {
        File(context.filesDir, FILE).writeText(json)
    }

    fun hasNumbers(json: String): Boolean = json.length > 2

    /** Numaranın son 10 hanesiyle listede arar (0532..., +90532..., 532... hepsi eşleşir). */
    fun find(context: Context, number: String): JSONObject? {
        val digits = number.filter { it.isDigit() }
        if (digits.length < 10) return null
        val key = digits.takeLast(10)
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return null
        return try {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val nums = o.optJSONArray("n") ?: continue
                for (j in 0 until nums.length()) if (nums.optString(j) == key) return o
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** Önizleme için listedeki ilk kayıt */
    fun first(context: Context): JSONObject? = try {
        val arr = JSONArray(File(context.filesDir, FILE).readText())
        if (arr.length() > 0) arr.getJSONObject(0) else null
    } catch (e: Exception) {
        null
    }

    /** "on", "off" ya da "unsupported" */
    fun state(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "unsupported"
        val rm = context.getSystemService(RoleManager::class.java) ?: return "unsupported"
        if (!rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return "unsupported"
        return if (rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) "on" else "off"
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Arayanı tanı", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Listedeki bir müşteri aradığında bilgilerini gösterir"
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    @SuppressLint("MissingPermission")
    fun notify(context: Context, o: JSONObject, number: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        createChannel(context)

        val uid = o.optString("u")
        val title = "📞 Arayan: " + o.optString("t").ifBlank { "Kayıtlı müşteri" }
        val line1 = listOf(
            o.optString("i").takeIf { it.isNotBlank() && it != "-" }?.let { "#$it" },
            o.optString("s").takeIf { it.isNotBlank() },
            o.optString("l").takeIf { it.isNotBlank() }
        ).filterNotNull().joinToString(" · ")
        val details = buildString {
            append(line1)
            o.optString("f").takeIf { it.isNotBlank() }?.let { append("\nTakip: ").append(it) }
            o.optString("o").takeIf { it.isNotBlank() }?.let { append("\nSon not: ").append(it) }
        }

        val open = PendingIntent.getActivity(
            context, ("call_" + uid).hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(Reminders.EXTRA_UID, uid)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pin)
            .setColor(0xFF2554E8.toInt())
            .setContentTitle(title)
            .setContentText(line1.ifBlank { number })
            .setStyle(NotificationCompat.BigTextStyle().bigText(details.ifBlank { number }))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, "Kaydı aç", open)
            .build()
        NotificationManagerCompat.from(context).notify(7001, n)
    }
}

class CallerIdService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        // Aramaya hiçbir şekilde karışmıyoruz: her zaman normal şekilde çalmasına izin ver
        respondToCall(callDetails, CallResponse.Builder().build())
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                callDetails.callDirection != Call.Details.DIRECTION_INCOMING
            ) return
            val number = callDetails.handle?.schemeSpecificPart ?: return
            val record = CallerId.find(this, number) ?: return
            CallerOverlay.show(this, record, number)
            CallerId.notify(this, record, number)
        } catch (e: Exception) {
            // Sessizce geç: arama asla etkilenmemeli
        }
    }
}
