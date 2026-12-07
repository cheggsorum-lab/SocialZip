package com.example.socialzip

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Giriş yapılmış oturumla X'in web GraphQL API'sini kullanır (UserMedia).
 * Sorgu ID'leri X'in JS dosyalarından otomatik bulunur; eksik "features"
 * alanları hata mesajından okunup otomatik eklenir.
 * NOT: Resmi olmayan uç noktalar; X değiştirirse güncelleme gerekir.
 */
class XClient(private val cookies: String) {

    private val ct0 = cookieValue(cookies, "ct0")
    private val features = JSONObject(DEFAULT_FEATURES)

    private fun req(url: HttpUrl) = Request.Builder().url(url)
        .header("User-Agent", Http.UA)
        .header("Cookie", cookies)
        .header("Authorization", "Bearer $WEB_BEARER")
        .header("X-Csrf-Token", ct0)
        .header("X-Twitter-Auth-Type", "OAuth2Session")
        .header("X-Twitter-Active-User", "yes")
        .header("X-Twitter-Client-Language", "tr")
        .header("Referer", "https://x.com/")
        .build()

    private fun getText(url: String): String {
        val httpUrl = url.toHttpUrl()
        return Http.client.newCall(req(httpUrl)).execute().use { it.body?.string().orEmpty() }
    }

    private fun findQueryId(op: String): String {
        val home = getText("https://x.com/")
        val scripts = Regex("https://abs\\.twimg\\.com/responsive-web/client-web[^\"'\\s]*?\\.js")
            .findAll(home).map { it.value }.distinct().toList()
        val rx = Regex("queryId:\"([A-Za-z0-9_-]+)\",operationName:\"$op\"")
        for (s in scripts) {
            val js = getText(s)
            rx.find(js)?.let { return it.groupValues[1] }
        }
        throw IOException("X sorgu kimliği bulunamadı ($op). X arayüzünü değiştirmiş olabilir.")
    }

    private fun graphql(qid: String, op: String, variables: JSONObject): JSONObject {
        repeat(5) {
            val url = HttpUrl.Builder().scheme("https").host("x.com")
                .addPathSegments("i/api/graphql/$qid/$op")
                .addQueryParameter("variables", variables.toString())
                .addQueryParameter("features", features.toString())
                .build()
            Http.client.newCall(req(url)).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (r.code == 429) {
                    Thread.sleep(65_000)
                } else if (r.code == 400 && text.contains("cannot be null")) {
                    // "The following features cannot be null: a, b, c"
                    val names = text.substringAfter("cannot be null:").substringBefore("\"")
                        .split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    if (names.isEmpty()) throw IOException("X HTTP 400")
                    names.forEach { features.put(it, false) }
                } else {
                    if (!r.isSuccessful) throw IOException("X HTTP ${r.code}")
                    return JSONObject(text)
                }
            }
        }
        throw IOException("X isteği başarısız oldu ($op)")
    }

    fun downloadMedia(
        username: String,
        onItem: (MediaItem) -> Unit,
        log: (String) -> Unit
    ): Int {
        log("Profil aranıyor: @$username")
        val userQid = findQueryId("UserByScreenName")
        val userJson = graphql(
            userQid, "UserByScreenName",
            JSONObject().put("screen_name", username).put("withSafetyModeUserFields", true)
        )
        val restId = userJson.optJSONObject("data")?.optJSONObject("user")
            ?.optJSONObject("result")?.optString("rest_id").orEmpty()
        if (restId.isEmpty()) throw IOException("Hesap bulunamadı veya erişilemiyor")

        val mediaQid = findQueryId("UserMedia")
        val seen = HashSet<String>()
        var cursor: String? = null
        var total = 0
        while (true) {
            val vars = JSONObject()
                .put("userId", restId)
                .put("count", 100)
                .put("includePromotedContent", false)
                .put("withClientEventToken", false)
                .put("withBirdwatchNotes", false)
                .put("withVoice", true)
            if (cursor != null) vars.put("cursor", cursor)

            val json = graphql(mediaQid, "UserMedia", vars)
            val found = ArrayList<MediaItem>()
            collect(json, found, seen)
            found.forEach { total++; onItem(it) }
            log("$total dosya işlendi…")

            val next = findCursor(json)
            if (found.isEmpty() || next == null || next == cursor) break
            cursor = next
            Thread.sleep(1500)
        }
        return total
    }

    private fun collect(node: Any?, out: MutableList<MediaItem>, seen: MutableSet<String>) {
        when (node) {
            is JSONObject -> {
                if (node.has("media_url_https") && node.has("type")) {
                    val id = node.optString("id_str", node.optString("media_url_https"))
                    if (seen.add(id)) {
                        when (node.getString("type")) {
                            "photo" -> out.add(
                                MediaItem("photo_$id.jpg", node.getString("media_url_https") + "?name=orig")
                            )
                            "video", "animated_gif" -> {
                                val variants = node.optJSONObject("video_info")?.optJSONArray("variants")
                                bestMp4(variants)?.let { out.add(MediaItem("video_$id.mp4", it)) }
                            }
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) collect(node.opt(keys.next()), out, seen)
            }
            is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i), out, seen)
        }
    }

    private fun bestMp4(variants: JSONArray?): String? {
        if (variants == null) return null
        var bestUrl: String? = null
        var bestRate = -1
        for (i in 0 until variants.length()) {
            val v = variants.getJSONObject(i)
            if (v.optString("content_type") != "video/mp4") continue
            val rate = v.optInt("bitrate", 0)
            if (rate > bestRate) { bestRate = rate; bestUrl = v.optString("url") }
        }
        return bestUrl
    }

    private fun findCursor(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                if (node.optString("cursorType") == "Bottom") return node.optString("value")
                val keys = node.keys()
                while (keys.hasNext()) findCursor(node.opt(keys.next()))?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findCursor(node.opt(i))?.let { return it }
        }
        return null
    }

    companion object {
        // X web istemcisinin herkese açık bearer token'ı
        private const val WEB_BEARER =
            "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"

        private const val DEFAULT_FEATURES = """{
"rweb_video_screen_enabled":false,
"profile_label_improvements_pcf_label_in_post_enabled":true,
"rweb_tipjar_consumption_enabled":true,
"verified_phone_label_enabled":false,
"creator_subscriptions_tweet_preview_api_enabled":true,
"responsive_web_graphql_timeline_navigation_enabled":true,
"responsive_web_graphql_skip_user_profile_image_extensions_enabled":false,
"premium_content_api_read_enabled":false,
"communities_web_enable_tweet_community_results_fetch":true,
"c9s_tweet_anatomy_moderator_badge_enabled":true,
"responsive_web_grok_analyze_button_fetch_trends_enabled":false,
"responsive_web_grok_analyze_post_followups_enabled":true,
"responsive_web_jetfuel_frame":false,
"responsive_web_grok_share_attachment_enabled":true,
"articles_preview_enabled":true,
"responsive_web_edit_tweet_api_enabled":true,
"graphql_is_translatable_rweb_tweet_is_translatable_enabled":true,
"view_counts_everywhere_api_enabled":true,
"longform_notetweets_consumption_enabled":true,
"responsive_web_twitter_article_tweet_consumption_enabled":true,
"tweet_awards_web_tipping_enabled":false,
"responsive_web_grok_show_grok_translated_post":false,
"responsive_web_grok_analysis_button_from_backend":true,
"creator_subscriptions_quote_tweet_preview_enabled":false,
"freedom_of_speech_not_reach_fetch_enabled":true,
"standardized_nudges_misinfo":true,
"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled":true,
"longform_notetweets_rich_text_read_enabled":true,
"longform_notetweets_inline_media_enabled":true,
"responsive_web_grok_image_annotation_enabled":true,
"responsive_web_enhance_cards_enabled":false
}"""
    }
}
