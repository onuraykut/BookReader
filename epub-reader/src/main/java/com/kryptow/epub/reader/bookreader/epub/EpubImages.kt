package com.kryptow.epub.reader.bookreader.epub

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * EPUB görsellerini WebView'e istek anında sunar.
 *
 * Bölüm HTML'i görselleri base64 olarak taşımaz; [urlFor] ile üretilen sanal adresleri
 * içerir. WebView bu adresi isteyince [intercept] yalnızca o görseli EPUB'dan okur.
 */
internal object EpubImages {

    /** `.invalid` hiçbir zaman çözümlenmez (RFC 2606) — gerçek ağ isteği oluşamaz. */
    private const val HOST = "epub-image.invalid"

    /** Tek görsel için bellek üst sınırı. */
    const val MAX_IMAGE_BYTES = 24L * 1024 * 1024

    // URL'de kitabın URI'si yerine anahtar taşınır: kitap içindeki script'ler
    // kayıtlı olmayan bir dosyayı okutamaz.
    private val books = ConcurrentHashMap<String, Uri>()

    private var openKey: String? = null
    private var openZip: ZipFile? = null

    /** Kitabı kaydeder ve [urlFor] için anahtarını döndürür. */
    fun register(book: Uri): String {
        val key = UUID.nameUUIDFromBytes(book.toString().toByteArray()).toString()
        books[key] = book
        return key
    }

    fun urlFor(bookKey: String, entryName: String): String =
        "https://$HOST/$bookKey/${Uri.encode(entryName)}"

    /** Görsel isteği değilse `null` döner; WebView varsayılan davranışını sürdürür. */
    fun intercept(context: Context, request: WebResourceRequest?): WebResourceResponse? {
        val url = request?.url ?: return null
        if (url.host != HOST) return null
        val segments = url.pathSegments
        val bytes = if (segments.size == 2) {
            runCatching { read(context.applicationContext, segments[0], segments[1]) }.getOrNull()
        } else {
            null
        }
        if (bytes == null) {
            return WebResourceResponse(
                "text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)),
            )
        }
        return WebResourceResponse(imageMimeType(segments[1]), null, ByteArrayInputStream(bytes))
    }

    @Synchronized
    private fun read(context: Context, key: String, entryName: String): ByteArray? {
        val zip = zipFor(context, key) ?: return null
        val entry = zip.getEntry(entryName) ?: return null
        if (entry.size > MAX_IMAGE_BYTES) return null
        return zip.getInputStream(entry).use { it.readBytes() }
    }

    /** Aynı anda tek kitap açık tutulur; content:// kitaplar rastgele erişim için cache'e kopyalanır. */
    private fun zipFor(context: Context, key: String): ZipFile? {
        if (openKey == key) return openZip
        val uri = books[key] ?: return null
        openZip?.close()
        openZip = null
        openKey = null

        val file = if (uri.scheme == "file") {
            File(uri.path ?: return null)
        } else {
            File(context.cacheDir, "epub_images.zip").also { copy ->
                // Açık/mmap'li eski dosyanın üzerine yazmamak için önce sil
                copy.delete()
                val input = context.contentResolver.openInputStream(uri) ?: return null
                input.use { source -> copy.outputStream().use { source.copyTo(it) } }
            }
        }
        return ZipFile(file).also {
            openZip = it
            openKey = key
        }
    }

    private fun imageMimeType(path: String): String = when (path.substringAfterLast('.').lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        else -> "image/jpeg"
    }
}
