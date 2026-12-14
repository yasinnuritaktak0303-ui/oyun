package com.apkatolyesi.core.store

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Basit bir gizlilik politikası sayfası üretir. */
object PrivacyPolicy {
    data class Info(
        val appName: String,
        val developerName: String,
        val contactEmail: String,
        val packageName: String,
        val usesInternet: Boolean,
        val date: Date = Date(),
    )

    fun html(info: Info): String {
        val date = SimpleDateFormat("d MMMM yyyy", Locale.forLanguageTag("tr-TR")).format(info.date)
        val app = escape(info.appName)
        val developer = escape(info.developerName.ifBlank { info.appName })
        val email = escape(info.contactEmail)
        val internetParagraph = if (info.usesInternet) {
            "<p>Uygulama, oyunun ya da sayfanın kendi içeriğini göstermek için internete bağlanabilir. Bu bağlantılar sırasında " +
                "kişisel verileriniz $developer tarafından toplanmaz, saklanmaz veya üçüncü kişilerle paylaşılmaz.</p>"
        } else {
            "<p>Uygulama çalışmak için internet bağlantısına ihtiyaç duymaz; tüm içerik cihazınızda yer alır.</p>"
        }
        return """
            |<!DOCTYPE html>
            |<html lang="tr">
            |<head>
            |<meta charset="utf-8">
            |<meta name="viewport" content="width=device-width, initial-scale=1">
            |<title>$app – Gizlilik Politikası</title>
            |<style>
            |body{font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;max-width:760px;margin:0 auto;padding:24px;line-height:1.6;color:#1b1b1f;background:#fff}
            |h1{font-size:1.6em}h2{font-size:1.2em;margin-top:1.6em}
            |@media (prefers-color-scheme: dark){body{background:#121212;color:#e6e6e6}a{color:#8ab4f8}}
            |</style>
            |</head>
            |<body>
            |<h1>$app Gizlilik Politikası</h1>
            |<p>Son güncelleme: $date</p>
            |<p>Bu gizlilik politikası, $developer tarafından geliştirilen <strong>$app</strong> (${escape(info.packageName)}) uygulaması için geçerlidir.</p>
            |<h2>Toplanan veriler</h2>
            |<p>$app hiçbir kişisel veri toplamaz. Uygulamada hesap oluşturma, reklam, analiz ya da takip hizmeti bulunmaz.</p>
            |<h2>Cihazda saklanan veriler</h2>
            |<p>Oyun ilerlemesi veya ayarlar gibi bilgiler yalnızca cihazınızda, uygulamanın kendi depolama alanında saklanır. Uygulamayı kaldırdığınızda bu bilgiler silinir.</p>
            |<h2>İnternet kullanımı</h2>
            |$internetParagraph
            |<h2>Çocukların gizliliği</h2>
            |<p>Uygulama, 13 yaşından küçük çocuklar dahil hiç kimseden bilerek kişisel veri toplamaz.</p>
            |<h2>Değişiklikler</h2>
            |<p>Bu politika güncellenebilir. Güncel sürüm her zaman bu sayfada yayımlanır.</p>
            |<h2>İletişim</h2>
            |<p>Sorularınız için: <a href="mailto:$email">$email</a></p>
            |</body>
            |</html>
            |""".trimMargin()
    }

    private fun escape(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
