package com.sahaharita.app

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

/** Sayfadaki JavaScript'in çağırdığı Android işlemleri (android-bridge.js ile birlikte çalışır). */
class Bridge(private val activity: MainActivity) {
    @JavascriptInterface
    fun startSpeech() = activity.startSpeech()

    @JavascriptInterface
    fun scanBarcode() = activity.scanBarcode()

    @JavascriptInterface
    fun setDaySummary(on: Boolean, time: String) {
        DaySummary.set(activity.applicationContext, on, time)
        if (on) activity.runOnUiThread { activity.ensureReminderPermissions() }
    }

    @JavascriptInterface
    fun updateWidget(json: String) = GeoDashWidget.push(activity.applicationContext, json)

    @JavascriptInterface
    fun printHtml(html: String, title: String) = activity.printHtml(html, title)

    @JavascriptInterface
    fun bioAvailable(): Boolean = activity.bioAvailable()

    @JavascriptInterface
    fun bioAuth() = activity.bioAuth()

    @JavascriptInterface
    fun setSecure(on: Boolean) = activity.setSecure(on)

    @JavascriptInterface
    fun setDarkBars(dark: Boolean) = activity.setDarkBars(dark)


    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+"), "_").trim().ifEmpty { "dosya" }.take(120)

    private fun mimeOf(name: String, given: String): String {
        if (given.isNotBlank() && given != "application/octet-stream") return given
        return when (val ext = name.substringAfterLast('.', "").lowercase()) {
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "xls" -> "application/vnd.ms-excel"
            "pdf" -> "application/pdf"
            "json" -> "application/json"
            "txt" -> "text/plain"
            "jpg", "jpeg" -> "image/jpeg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    /** Yedek, Excel, rapor ve evrakları seçilen klasöre (yoksa İndirilenler/GeoDash) kaydeder. */
    @JavascriptInterface
    fun saveFile(name: String, mime: String, base64: String) {
        val fileName = safeName(name)
        val type = mimeOf(fileName, mime)
        try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val saved = FileStore.save(activity, fileName, type, bytes)
            when {
                type.startsWith("image/") -> {}
                fileName.startsWith("GeoDash_Yedek", ignoreCase = true) -> activity.toast("Kaydedildi: ${saved.where}")
                // Excel, rapor, PDF: nereye kaydedildiğini göster, açma / paylaşma imkânı ver
                else -> activity.runOnUiThread { activity.showSavedFile(saved.where, saved.uri, type) }
            }
        } catch (e: Exception) {
            // 1) Seçilen klasöre yazılamadıysa İndirilenler/GeoDash'e yeni adla yaz
            try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                val saved = FileStore.saveFallback(activity, fileName, type, bytes)
                if (type.startsWith("image/") || fileName.startsWith("GeoDash_Yedek", ignoreCase = true)) activity.toast("Kaydedildi: ${saved.where}")
                else activity.runOnUiThread { activity.showSavedFile(saved.where, saved.uri, type) }
                return
            } catch (_: Exception) {}
            // 2) O da olmazsa paylaşım menüsü (Drive, WhatsApp, Dosyalar'a kaydet...)
            try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                startShare(listOf(writeShareFile(fileName, bytes)), listOf(type), fileName, "")
                activity.toast("Klasöre kaydedilemedi, paylaşım menüsünden kaydedebilirsiniz")
                return
            } catch (_: Exception) {}
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && FileStore.treeUri(activity) == null) {
                // Android 9 ve öncesi, klasör seçilmemiş: paylaşım menüsüyle kaydet
                try {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    startShare(listOf(writeShareFile(fileName, bytes)), listOf(type), fileName, "")
                    return
                } catch (_: Exception) {}
            }
            activity.toast("Dosya kaydedilemedi: ${e.message}")
        }
    }

    @JavascriptInterface
    fun pickFolder() {
        activity.runOnUiThread { activity.pickFolder() }
    }

    @JavascriptInterface
    fun folderName(): String = FileStore.folderName(activity)

    @JavascriptInterface
    fun hasFolder(): Boolean = FileStore.treeUri(activity) != null

    /** navigator.share: PDF, evrak ve raporları WhatsApp, e-posta vb. ile paylaşır. */
    @JavascriptInterface
    fun share(json: String) {
        try {
            val o = JSONObject(json)
            val title = o.optString("title")
            val text = listOf(o.optString("text"), o.optString("url")).filter { it.isNotBlank() }.joinToString("\n")
            val arr = o.optJSONArray("files")
            val dir = File(activity.cacheDir, "shared").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val files = mutableListOf<File>()
            val types = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val f = arr.getJSONObject(i)
                    val name = safeName(f.optString("name", "dosya"))
                    files += writeShareFile(name, Base64.decode(f.optString("b64"), Base64.DEFAULT))
                    types += mimeOf(name, f.optString("mime"))
                }
            }
            startShare(files, types, title, text)
        } catch (e: Exception) {
            activity.toast("Paylaşılamadı: ${e.message}")
        }
    }

    /** Takip hatırlatmalarını kurar (liste android-bridge.js'te hazırlanır). */
    @JavascriptInterface
    fun setReminders(json: String) {
        Reminders.replaceAll(activity, json)
        if (json.length > 2) activity.runOnUiThread { activity.ensureReminderPermissions() }
    }

    /** Arayanı tanı için numara listesi (yalnızca uygulamanın kendi klasöründe saklanır). */
    @JavascriptInterface
    fun setContacts(json: String) {
        CallerId.save(activity, json)
        if (CallerId.hasNumbers(json) && CallerId.state(activity) == "off") {
            activity.runOnUiThread { activity.offerCallerIdOnce() }
        }
    }

    @JavascriptInterface
    fun callerIdState(): String = CallerId.state(activity)

    @JavascriptInterface
    fun overlayState(): String = if (CallerOverlay.canShow(activity)) "on" else "off"

    @JavascriptInterface
    fun requestOverlay() {
        activity.runOnUiThread { activity.requestOverlay() }
    }

    /** Ayarlar'daki "Dene": listedeki ilk kaydı kart olarak gösterir */
    @JavascriptInterface
    fun previewCallerId() {
        activity.runOnUiThread {
            if (!CallerOverlay.canShow(activity)) { activity.requestOverlay(); return@runOnUiThread }
            val o = CallerId.first(activity)
            if (o == null) activity.toast("Önizleme için listede telefon numarası olan bir kayıt gerekli")
            else {
                activity.moveTaskToBack(true)
                CallerOverlay.show(activity, o, "05XX XXX XX XX", preview = true)
            }
        }
    }

    @JavascriptInterface
    fun requestCallerId() {
        activity.runOnUiThread { activity.requestCallerId() }
    }

    // ----- Telefonlar arası eşitleme -----
    @JavascriptInterface
    fun syncInfo(): String = activity.sync.info()

    @JavascriptInterface
    fun startSync() = activity.runOnUiThread { activity.sync.start() }

    @JavascriptInterface
    fun changeSyncCode() = activity.runOnUiThread { activity.sync.askCode() }

    @JavascriptInterface
    fun syncSnapshot(json: String) = activity.sync.sendSnapshot(json)

    @JavascriptInterface
    fun syncMerged(resultJson: String) = activity.runOnUiThread { activity.sync.merged(resultJson) }

    @JavascriptInterface
    fun syncFailed(message: String) = activity.runOnUiThread { activity.sync.fail("Kayıtlar birleştirilemedi: $message") }

    @JavascriptInterface
    fun openExternal(url: String) {
        activity.runOnUiThread { activity.openExternal(url) }
    }

    @JavascriptInterface
    fun toast(msg: String) = activity.toast(msg)

    private fun writeShareFile(name: String, bytes: ByteArray): File {
        val dir = File(activity.cacheDir, "shared").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(bytes) }
    }

    private fun startShare(files: List<File>, types: List<String>, title: String, text: String) {
        val authority = "${activity.packageName}.files"
        val uris: List<Uri> = files.map { FileProvider.getUriForFile(activity, authority, it) }
        val commonType = when {
            types.isEmpty() -> "text/plain"
            types.distinct().size == 1 -> types.first()
            types.all { it.startsWith("image/") } -> "image/*"
            else -> "*/*"
        }
        val intent = when {
            uris.size > 1 -> Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
            uris.size == 1 -> Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_STREAM, uris[0]) }
            else -> Intent(Intent.ACTION_SEND)
        }.apply {
            type = commonType
            if (text.isNotBlank()) putExtra(Intent.EXTRA_TEXT, text)
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
            if (uris.isNotEmpty()) {
                clipData = ClipData.newRawUri("", uris[0]).also { cd -> uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        activity.runOnUiThread {
            activity.startActivity(Intent.createChooser(intent, title.ifBlank { "Paylaş" }))
        }
    }
}
