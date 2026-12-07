package com.example.socialzip

import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Giriş yapılmış oturumun çerezleriyle Instagram web API'sini kullanır.
 * NOT: Resmi olmayan uç noktalar; Instagram değiştirirse güncelleme gerekir.
 */
class InstagramClient(private val cookies: String) {

    private val csrf = cookieValue(cookies, "csrftoken")

    private fun base(url: String) = Request.Builder().url(url)
        .header("User-Agent", Http.UA)
        .header("Cookie", cookies)
        .header("X-IG-App-ID", "936619743392459")
        .header("X-CSRFToken", csrf)
        .header("X-Requested-With", "XMLHttpRequest")
        .header("Referer", "https://www.instagram.com/")

    private fun call(builder: Request.Builder): JSONObject {
        repeat(4) {
            Http.client.newCall(builder.build()).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (r.code == 429) {
                    Thread.sleep(60_000) // hız sınırı: bekle ve tekrar dene
                } else {
                    if (!r.isSuccessful) throw IOException("Instagram HTTP ${r.code}")
                    return JSONObject(text)
                }
            }
        }
        throw IOException("Instagram çok fazla istek sınırına takıldı, sonra tekrar dene")
    }

    fun downloadReels(
        username: String,
        onItem: (MediaItem) -> Unit,
        log: (String) -> Unit
    ): Int {
        log("Profil aranıyor: @$username")
        val profile = call(
            base("https://www.instagram.com/api/v1/users/web_profile_info/?username=$username").get()
        )
        val user = profile.getJSONObject("data").optJSONObject("user")
            ?: throw IOException("Hesap bulunamadı veya erişilemiyor")
        val userId = user.getString("id")

        var maxId = ""
        var total = 0
        do {
            val form = FormBody.Builder()
                .add("target_user_id", userId)
                .add("page_size", "12")
                .add("include_feed_video", "true")
            if (maxId.isNotEmpty()) form.add("max_id", maxId)

            val json = call(base("https://www.instagram.com/api/v1/clips/user/").post(form.build()))
            val items = json.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) {
                val media = items.getJSONObject(i).optJSONObject("media") ?: continue
                val versions = media.optJSONArray("video_versions") ?: continue
                if (versions.length() == 0) continue
                val url = versions.getJSONObject(0).getString("url")
                val code = media.optString("code", media.optString("pk", "x"))
                total++
                onItem(MediaItem("reel_${total}_$code.mp4", url))
            }

            val paging = json.optJSONObject("paging_info")
            maxId = if (paging?.optBoolean("more_available") == true) paging.optString("max_id") else ""
            log("$total reel işlendi…")
            Thread.sleep(1500) // nazik hız
        } while (maxId.isNotEmpty())
        return total
    }
}
