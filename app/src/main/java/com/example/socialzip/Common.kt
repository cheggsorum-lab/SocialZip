package com.example.socialzip

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class MediaItem(val name: String, val url: String)

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    // WebView (giriş) ve istekler aynı User-Agent'ı kullanmalı.
    const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
}

fun cookieValue(cookies: String, key: String): String =
    cookies.split(";").map { it.trim() }
        .firstOrNull { it.startsWith("$key=") }
        ?.substringAfter("=") ?: ""

/**
 * Medyayı indirirken doğrudan Downloads klasöründeki "<kullanıcıadı>.zip"
 * dosyasına akıtır (bellekte biriktirmez).
 */
class ZipSink(context: Context, title: String) {
    private val resolver = context.contentResolver
    private val uri: Uri
    private val zip: ZipOutputStream
    private val usedNames = HashSet<String>()
    var count = 0
        private set

    init {
        val safeTitle = title.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$safeTitle.zip")
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("İndirilenler klasörüne dosya oluşturulamadı")
        val out = resolver.openOutputStream(uri)
            ?: throw IOException("ZIP dosyası açılamadı")
        zip = ZipOutputStream(BufferedOutputStream(out, 64 * 1024))
        zip.setLevel(Deflater.NO_COMPRESSION) // foto/video zaten sıkışık
    }

    /** Başarılıysa true döner. Hata olursa ZIP bozulmaz, öğe atlanır. */
    fun add(item: MediaItem): Boolean {
        val req = Request.Builder().url(item.url).header("User-Agent", Http.UA).build()
        Http.client.newCall(req).execute().use { resp ->
            val body = resp.body
            if (!resp.isSuccessful || body == null) return false
            var name = item.name
            var n = 1
            while (!usedNames.add(name)) {
                name = "${n++}_${item.name}"
            }
            zip.putNextEntry(ZipEntry(name))
            try {
                body.byteStream().copyTo(zip)
            } finally {
                zip.closeEntry()
            }
        }
        count++
        return true
    }

    fun close() {
        try { zip.close() } catch (_: IOException) {}
    }

    /** Hiç dosya inmediyse boş ZIP'i sil. */
    fun discard() {
        close()
        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
    }
}
