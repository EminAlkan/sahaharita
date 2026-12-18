package com.sahaharita.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.documentfile.provider.DocumentFile

/**
 * Yedek ve evrak dosyalarını yazar:
 *  - Kullanıcı klasör seçtiyse o klasöre (Android klasör seçicisi, kalıcı izin)
 *  - Seçmediyse İndirilenler/GeoDash'e
 * Klasör düzeni web sürümüyle aynıdır:
 *   GeoDash_Yedek_Son.json, Yedekler/GeoDash_Yedek_YYYY-AA-GG.json (son 14 gün), Evraklar/<kayıt>/evrak_....jpg
 */
object FileStore {
    private const val PREFS = "files"
    private const val KEY_TREE = "tree"
    private const val KEEP_BACKUPS = 14
    private val DAILY_BACKUP = Regex("^GeoDash_Yedek_\\d{4}-\\d{2}-\\d{2}\\.json$")

    fun treeUri(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TREE, null)?.let(Uri::parse)
            ?.takeIf { uri -> context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission } }

    fun setTree(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        // Eski klasörün iznini bırak
        context.contentResolver.persistedUriPermissions.filter { it.uri != uri }.forEach {
            try { context.contentResolver.releasePersistableUriPermission(it.uri, flags) } catch (_: Exception) {}
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TREE, uri.toString()).apply()
    }

    fun folderName(context: Context): String {
        val tree = treeUri(context) ?: return "İndirilenler/GeoDash"
        val doc = DocumentFile.fromTreeUri(context, tree)
        val path = tree.lastPathSegment?.substringAfter(':', "")?.takeIf { it.isNotBlank() }
        return path ?: doc?.name ?: "Seçilen klasör"
    }

    /** Dosya adına göre alt klasör: (klasörler, dosya adı) */
    private fun route(name: String): Pair<List<String>, String> {
        if (DAILY_BACKUP.matches(name)) return listOf("Yedekler") to name
        val i = name.lastIndexOf("_evrak_")
        if (i > 0) return listOf("Evraklar", name.substring(0, i)) to name.substring(i + 1)
        return emptyList<String>() to name
    }

    class Saved(val where: String, val uri: Uri)

    /** Yazar; kullanıcıya gösterilecek konumu ve dosyanın adresini döndürür. */
    fun save(context: Context, name: String, mime: String, bytes: ByteArray): Saved {
        val (dirs, file) = route(name)
        val tree = treeUri(context)
        if (tree != null) {
            val uri = writeTree(context, tree, dirs, file, mime, bytes)
            if (DAILY_BACKUP.matches(name)) {
                writeTree(context, tree, emptyList(), "GeoDash_Yedek_Son.json", mime, bytes)
                pruneTree(context, tree)
            }
            return Saved((listOf(folderName(context)) + dirs + file).joinToString("/"), uri)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = writeDownloads(context, dirs, file, mime, bytes)
            if (DAILY_BACKUP.matches(name)) {
                writeDownloads(context, emptyList(), "GeoDash_Yedek_Son.json", mime, bytes)
                pruneDownloads(context)
            }
            return Saved((listOf("İndirilenler/GeoDash") + dirs + file).joinToString("/"), uri)
        }
        throw IllegalStateException("Önce Ayarlar'dan bir yedek klasörü seçin")
    }

    /** Yedek yol: İndirilenler/GeoDash'e saat ekli yeni bir dosya olarak yazar. */
    fun saveFallback(context: Context, name: String, mime: String, bytes: ByteArray): Saved {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return saveFallbackQ(context, name, mime, bytes)
        throw IllegalStateException("Kaydedilemedi")
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveFallbackQ(context: Context, name: String, mime: String, bytes: ByteArray): Saved {
        val stamp = java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(java.util.Date())
        val dot = name.lastIndexOf('.')
        val alt = if (dot > 0) name.substring(0, dot) + "_" + stamp + name.substring(dot) else name + "_" + stamp
        val uri = writeDownloads(context, emptyList(), alt, mime, bytes)
        return Saved("İndirilenler/GeoDash/$alt", uri)
    }

    private fun writeTree(context: Context, tree: Uri, dirs: List<String>, file: String, mime: String, bytes: ByteArray): Uri {
        var dir = DocumentFile.fromTreeUri(context, tree) ?: throw IllegalStateException("Klasöre erişilemiyor")
        for (d in dirs) {
            dir = dir.findFile(d)?.takeIf { it.isDirectory } ?: dir.createDirectory(d)
                ?: throw IllegalStateException("Klasör oluşturulamadı: $d")
        }
        val target = dir.findFile(file) ?: dir.createFile(mime, file)
            ?: throw IllegalStateException("Dosya oluşturulamadı")
        context.contentResolver.openOutputStream(target.uri, "wt")?.use { it.write(bytes) }
            ?: throw IllegalStateException("Dosyaya yazılamadı")
        return target.uri
    }

    private fun pruneTree(context: Context, tree: Uri) {
        try {
            val dir = DocumentFile.fromTreeUri(context, tree)?.findFile("Yedekler") ?: return
            dir.listFiles().filter { DAILY_BACKUP.matches(it.name ?: "") }
                .sortedByDescending { it.name }
                .drop(KEEP_BACKUPS)
                .forEach { it.delete() }
        } catch (_: Exception) {}
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun relPath(dirs: List<String>) =
        (listOf(Environment.DIRECTORY_DOWNLOADS, "GeoDash") + dirs).joinToString("/") + "/"

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeDownloads(context: Context, dirs: List<String>, file: String, mime: String, bytes: ByteArray): Uri {
        val resolver = context.contentResolver
        val rel = relPath(dirs)
        // Aynı adlı dosya varsa üzerine yaz (aynı evrak/yedek tekrar kaydedilince kopya oluşmasın)
        val existing = resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(file, rel), null
        )?.use { c -> if (c.moveToFirst()) Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0).toString()) else null }

        if (existing != null) {
            try {
                resolver.openOutputStream(existing, "wt")?.use { it.write(bytes) } ?: throw IllegalStateException()
                return existing
            } catch (_: Exception) {
                // Eski dosya başka bir kurulumdan kalmış olabilir (üzerine yazma izni yok): yeni dosya oluştur
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, rel)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Dosya oluşturulamadı")
        resolver.openOutputStream(uri)?.use { it.write(bytes) }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun pruneDownloads(context: Context) {
        try {
            val resolver = context.contentResolver
            val rows = mutableListOf<Pair<Long, String>>()
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
                "${MediaStore.Downloads.RELATIVE_PATH}=?", arrayOf(relPath(listOf("Yedekler"))), null
            )?.use { c -> while (c.moveToNext()) rows += c.getLong(0) to (c.getString(1) ?: "") }
            rows.filter { DAILY_BACKUP.matches(it.second) }
                .sortedByDescending { it.second }
                .drop(KEEP_BACKUPS)
                .forEach { resolver.delete(Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, it.first.toString()), null, null) }
        } catch (_: Exception) {}
    }
}
