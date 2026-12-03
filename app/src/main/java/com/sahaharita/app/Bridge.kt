package com.sahaharita.app

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

/** Sayfadaki JavaScript'in çağırdığı Android işlemleri (android-bridge.js ile birlikte çalışır). */
class Bridge(private val activity: MainActivity) {

    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+"), "_").trim().ifEmpty { "dosya" }.take(120)

    private fun mimeOf(name: String, given: String): String {
        if (given.isNotBlank()) return given
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** Yedek, Excel, rapor ve evrakları İndirilenler/GeoDash klasörüne kaydeder. */
    @JavascriptInterface
    fun saveFile(name: String, mime: String, base64: String) {
        val fileName = safeName(name)
        val type = mimeOf(fileName, mime)
        try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = activity.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, type)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GeoDash")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Dosya oluşturulamadı")
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                if (!type.startsWith("image/")) {
                    activity.toast("Kaydedildi: İndirilenler/GeoDash/$fileName")
                }
            } else {
                // Android 9 ve öncesi: izin istemeden kaydetmek mümkün değil, paylaşım menüsü açılır
                val file = writeShareFile(fileName, bytes)
                startShare(listOf(file), listOf(type), fileName, "")
            }
        } catch (e: Exception) {
            activity.toast("Dosya kaydedilemedi: ${e.message}")
        }
    }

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
    fun requestCallerId() {
        activity.runOnUiThread { activity.requestCallerId() }
    }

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
