package com.kryptow.epub.reader

/**
 * Okuyucuda seçilen ve "Alıntı Olarak Kaydet" ile host uygulamaya iletilen metin.
 *
 * @property text       Seçilen metin (kırpılmış, satır sonları boşluğa çevrilmiş).
 * @property hostBookId Kitap açılırken [EpubReader.openFile] / [EpubReader.openUri] ile verilen
 *                      host kimliği; verilmediyse `null`.
 * @property bookTitle  Açılışta verilen başlık; yoksa EPUB'dan okunan başlık.
 * @property author     Açılışta verilen yazar; yoksa EPUB'dan okunan yazar.
 */
data class EpubQuote(
    val text: String,
    val hostBookId: String?,
    val bookTitle: String,
    val author: String,
)

/**
 * Host uygulamanın alıntıyı kaydetmesi için dinleyici — [EpubReader.setQuoteListener].
 * Kayıt bittiğinde [QuoteResultCallback.onResult] **bir kez** çağrılmalıdır (herhangi bir thread'den).
 * Okuyucu sonucu kısa bir Toast ile gösterir.
 */
fun interface QuoteListener {
    fun onSaveQuote(quote: EpubQuote, result: QuoteResultCallback)
}

fun interface QuoteResultCallback {
    /**
     * @param success Kayıt başarılı mı.
     * @param message Gösterilecek mesaj; `null` ise okuyucunun varsayılan
     *                "kaydedildi" / "kaydedilemedi" metni kullanılır.
     */
    fun onResult(success: Boolean, message: String?)
}
