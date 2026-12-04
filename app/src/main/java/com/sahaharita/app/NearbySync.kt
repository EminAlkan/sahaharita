package com.sahaharita.app

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Yan yana eşitleme: iki telefon Bluetooth / Wi-Fi Direct ile doğrudan bağlanır (Google Nearby Connections).
 * İnternet ve sunucu yok. Bağlantı şifrelidir; yalnızca aynı ekip kodunu kullanan telefonlar birbirini görür
 * ve her iki telefonda da görünen 4 haneli kod onaylanmadan veri gönderilmez.
 *
 * Akış: bağlan -> iki taraf kendi kayıtlarını gönderir -> her taraf karşıdakini birleştirir -> "ok" -> kapat.
 */
class NearbySync(private val act: MainActivity) {

    companion object {
        private const val SERVICE_ID = "com.sahaharita.app.sync"
        private const val TIMEOUT_MS = 90_000L

        fun permissions(): Array<String> {
            val list = mutableListOf<String>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                list += Manifest.permission.BLUETOOTH_SCAN
                list += Manifest.permission.BLUETOOTH_ADVERTISE
                list += Manifest.permission.BLUETOOTH_CONNECT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                list += Manifest.permission.NEARBY_WIFI_DEVICES
            } else {
                list += Manifest.permission.ACCESS_FINE_LOCATION
            }
            return list.toTypedArray()
        }
    }

    private val client = Nearby.getConnectionsClient(act)
    private val prefs = act.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val strategy = Strategy.P2P_POINT_TO_POINT

    private var active = false
    private var peer: String? = null
    private var mergedSelf = false
    private var peerOk = false
    private var summary: JSONObject? = null
    private var dialog: AlertDialog? = null
    private var statusShowing = false

    private val deviceId: String
        get() = prefs.getString("device", null)
            ?: UUID.randomUUID().toString().replace("-", "").take(10).also { prefs.edit().putString("device", it).apply() }

    private fun teamCode(): String = prefs.getString("code", "") ?: ""

    private fun teamTag(): String {
        val d = MessageDigest.getInstance("SHA-256").digest(("geodash:" + teamCode().trim().lowercase()).toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(12)
    }

    private fun prefix() = "GD|${teamTag()}|"
    private fun myName() = prefix() + deviceId

    fun syncDir(): File = File(act.filesDir, "sync").apply { mkdirs() }

    fun info(): String = JSONObject()
        .put("hasCode", teamCode().isNotBlank())
        .put("last", prefs.getLong("last", 0L))
        .toString()

    private fun refreshUi() {
        act.runOnUiThread { act.evalJs("window.AndroidApp && AndroidApp.refreshSync && AndroidApp.refreshSync()") }
    }

    /** Ekip kodu: iki telefonda da aynı olmalı. */
    fun askCode(onDone: (() -> Unit)? = null) {
        val input = EditText(act).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            setText(teamCode())
            hint = "örn. saha2026"
            setSelection(text.length)
        }
        val box = FrameLayout(act).apply {
            val p = (20 * act.resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
            addView(input)
        }
        AlertDialog.Builder(act)
            .setTitle("Ekip kodu")
            .setMessage("Eşitlenecek iki telefona da AYNI kodu yazın. Bu kodu bilmeyen telefonlar sizi göremez. En az 4 karakter.")
            .setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                val code = input.text.toString().trim()
                if (code.length < 4) {
                    act.toast("Ekip kodu en az 4 karakter olmalı")
                } else {
                    prefs.edit().putString("code", code).apply()
                    refreshUi()
                    onDone?.invoke()
                }
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    /** "Eşitle" düğmesi: kod yoksa sor, izinleri iste, sonra başlat. */
    fun start() {
        if (active) return
        if (teamCode().isBlank()) { askCode { start() }; return }
        act.requestSyncPermissions { granted ->
            if (granted) begin()
            else act.toast("Eşitleme için \"Yakındaki cihazlar\" izni gerekli")
        }
    }

    private fun begin() {
        active = true
        peer = null; mergedSelf = false; peerOk = false; summary = null
        syncDir().listFiles()?.forEach { it.delete() }
        status(
            "Diğer telefon aranıyor…\n\nDiğer telefonda da GeoDash → Ayarlar → Eşitle'ye dokunun.\n\n" +
                "Bluetooth ve Wi-Fi açık olsun (Wi-Fi'ın bir ağa bağlı olması gerekmez)."
        )
        val adv = AdvertisingOptions.Builder().setStrategy(strategy).build()
        val disc = DiscoveryOptions.Builder().setStrategy(strategy).build()
        client.startAdvertising(myName(), SERVICE_ID, lifecycle, adv)
            .addOnFailureListener { fail("Eşitleme başlatılamadı. Bluetooth ve Wi-Fi'ı açıp tekrar deneyin.\n(${it.message})") }
        client.startDiscovery(SERVICE_ID, discovery, disc)
            .addOnFailureListener { fail("Eşitleme başlatılamadı. Bluetooth ve Wi-Fi'ı açıp tekrar deneyin.\n(${it.message})") }
        handler.postDelayed(timeout, TIMEOUT_MS)
    }

    private val timeout = Runnable {
        if (active && peer == null) fail("Diğer telefon bulunamadı.\n\n• İki telefonda da aynı ekip kodu olmalı\n• İkisinde de Eşitle'ye basılmış olmalı\n• Bluetooth ve Wi-Fi açık olmalı")
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val other = info.endpointName
            // Yalnızca aynı ekip; çift istek olmasın diye bağlantıyı adı küçük olan taraf ister
            if (!active || peer != null || !other.startsWith(prefix())) return
            if (myName() < other) {
                client.requestConnection(myName(), endpointId, lifecycle)
                    .addOnFailureListener { /* karşı taraf da isteyebilir; zaman aşımı kontrol eder */ }
            }
        }

        override fun onEndpointLost(endpointId: String) {}
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (!active || !info.endpointName.startsWith(prefix())) {
                client.rejectConnection(endpointId); return
            }
            @Suppress("DEPRECATION")
            val code = info.authenticationToken
            dismiss()
            dialog = AlertDialog.Builder(act)
                .setTitle("Telefon bulundu")
                .setMessage("Bağlantı kodu:\n\n$code\n\nDiğer telefonda da aynı kod görünüyorsa iki telefonda da Onayla'ya dokunun.")
                .setCancelable(false)
                .setPositiveButton("Onayla") { _, _ ->
                    status("Onay bekleniyor…")
                    client.acceptConnection(endpointId, payloads)
                }
                .setNegativeButton("Vazgeç") { _, _ ->
                    client.rejectConnection(endpointId)
                    stop()
                }
                .show()
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (!active) return
            if (result.status.isSuccess) {
                peer = endpointId
                handler.removeCallbacks(timeout)
                client.stopAdvertising()
                client.stopDiscovery()
                status("Bağlandı. Kayıtlar aktarılıyor…")
                act.evalJs("AndroidApp.provideSnapshot()")
            } else {
                fail("Bağlantı onaylanmadı ya da kurulamadı.")
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (active && !(mergedSelf && peerOk)) fail("Bağlantı koptu. Telefonları yakın tutup tekrar deneyin.")
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.STREAM -> {
                    val stream = payload.asStream()?.asInputStream() ?: return
                    Thread {
                        try {
                            val bytes = GZIPInputStream(stream).use { it.readBytes() }
                            File(syncDir(), "peer.json").writeBytes(bytes)
                            act.runOnUiThread {
                                status("Kayıtlar birleştiriliyor…")
                                act.evalJs("AndroidApp.onPeerData()")
                            }
                        } catch (e: Exception) {
                            act.runOnUiThread { fail("Veri alınamadı: ${e.message}") }
                        }
                    }.start()
                }
                Payload.Type.BYTES -> {
                    if (String(payload.asBytes() ?: ByteArray(0)) == "ok") {
                        peerOk = true
                        act.runOnUiThread { maybeFinish() }
                    }
                }
                else -> {}
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    /** Sayfa kendi kayıtlarını verdi: sıkıştırıp karşıya gönder */
    fun sendSnapshot(json: String) {
        val p = peer ?: return
        try {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { it.write(json.toByteArray(Charsets.UTF_8)) }
            client.sendPayload(p, Payload.fromStream(ByteArrayInputStream(out.toByteArray())))
                .addOnFailureListener { act.runOnUiThread { fail("Veri gönderilemedi: ${it.message}") } }
        } catch (e: Exception) {
            fail("Veri hazırlanamadı: ${e.message}")
        }
    }

    /** Sayfa karşıdan gelen kayıtları birleştirdi */
    fun merged(resultJson: String) {
        val p = peer ?: return
        summary = try { JSONObject(resultJson) } catch (e: Exception) { null }
        mergedSelf = true
        File(syncDir(), "peer.json").delete()
        client.sendPayload(p, Payload.fromBytes("ok".toByteArray()))
        maybeFinish()
    }

    private fun maybeFinish() {
        if (!active || !mergedSelf || !peerOk) return
        active = false
        prefs.edit().putLong("last", System.currentTimeMillis()).apply()
        handler.postDelayed({ client.stopAllEndpoints() }, 800)
        dismiss()
        val s = summary
        val msg = if (s == null) "İki telefondaki kayıtlar birleştirildi." else
            "Bu telefona gelenler:\n\n• Yeni kayıt: ${s.optInt("added")}\n• Güncellenen kayıt: ${s.optInt("updated")}\n• Eklenen not: ${s.optInt("notes")}\n\nToplam kayıt: ${s.optInt("total")}"
        dialog = AlertDialog.Builder(act).setTitle("Eşitleme tamamlandı ✓").setMessage(msg).setPositiveButton("Tamam", null).show()
        refreshUi()
    }

    fun fail(message: String) {
        if (!active && dialog == null) return
        stopConnections()
        dismiss()
        dialog = AlertDialog.Builder(act).setTitle("Eşitlenemedi").setMessage(message).setPositiveButton("Tamam", null).show()
    }

    fun stop() {
        stopConnections()
        dismiss()
    }

    private fun stopConnections() {
        active = false
        handler.removeCallbacks(timeout)
        try {
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
        } catch (_: Exception) {}
    }

    private fun status(message: String) {
        val d = dialog
        if (d != null && d.isShowing && statusShowing) {
            d.setMessage(message); return
        }
        dismiss()
        statusShowing = true
        dialog = AlertDialog.Builder(act)
            .setTitle("Telefonlar arası eşitleme")
            .setMessage(message)
            .setCancelable(false)
            .setNegativeButton("Vazgeç") { _, _ -> stop() }
            .show()
    }

    private fun dismiss() {
        try { dialog?.dismiss() } catch (_: Exception) {}
        dialog = null
        statusShowing = false
    }
}
