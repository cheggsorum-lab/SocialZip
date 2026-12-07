package com.example.socialzip

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class MainActivity : Activity() {

    private enum class Platform { INSTAGRAM, X }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var urlInput: EditText
    private lateinit var status: TextView
    private lateinit var downloadBtn: Button
    private lateinit var progress: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "SocialZip"
            textSize = 28f
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Instagram profil linki → tüm reels\nX profil linki → tüm foto ve videolar\nSonuç: İndirilenler/<kullanıcıadı>.zip"
            setPadding(0, pad / 2, 0, pad)
        })

        urlInput = EditText(this).apply {
            hint = "https://instagram.com/kullanici  veya  https://x.com/kullanici"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        root.addView(urlInput)

        downloadBtn = Button(this).apply {
            text = "İNDİR"
            setOnClickListener { start() }
        }
        root.addView(downloadBtn)

        val loginRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        loginRow.addView(Button(this).apply {
            text = "Instagram girişi"
            setOnClickListener { openLogin("https://www.instagram.com/accounts/login/") }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        loginRow.addView(Button(this).apply {
            text = "X girişi"
            setOnClickListener { openLogin("https://x.com/i/flow/login") }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(loginRow)

        progress = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = android.view.View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        status = TextView(this).apply { setPadding(0, pad, 0, 0) }
        root.addView(ScrollView(this).apply { addView(status) })

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        // Tek tık kolaylığı: panoda profil linki varsa otomatik doldur.
        if (urlInput.text.isNullOrEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty().trim()
            if (parseTarget(clip) != null) urlInput.setText(clip)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun openLogin(url: String) {
        startActivity(Intent(this, LoginActivity::class.java).putExtra("url", url))
    }

    private fun parseTarget(text: String): Pair<Platform, String>? {
        Regex("""(?:https?://)?(?:www\.)?instagram\.com/([A-Za-z0-9._]+)""")
            .find(text)?.let { return Platform.INSTAGRAM to it.groupValues[1] }
        Regex("""(?:https?://)?(?:www\.|mobile\.)?(?:x|twitter)\.com/([A-Za-z0-9_]{1,15})""")
            .find(text)?.let { return Platform.X to it.groupValues[1] }
        return null
    }

    private fun setStatus(msg: String) = runOnUiThread { status.text = msg }

    private fun start() {
        val target = parseTarget(urlInput.text.toString().trim())
        if (target == null) {
            setStatus("Geçerli bir Instagram veya X profil linki gir.")
            return
        }
        val (platform, user) = target

        val cookies = CookieManager.getInstance().getCookie(
            if (platform == Platform.INSTAGRAM) "https://www.instagram.com" else "https://x.com"
        ).orEmpty()
        val needed = if (platform == Platform.INSTAGRAM) "sessionid" else "auth_token"
        if (cookieValue(cookies, needed).isEmpty()) {
            setStatus("Önce giriş yapmalısın. Aşağıdaki giriş düğmesini kullan.")
            return
        }

        downloadBtn.isEnabled = false
        progress.visibility = android.view.View.VISIBLE
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) { doDownload(platform, user, cookies) }
                setStatus(
                    if (count > 0) "Bitti ✔ $count dosya\nİndirilenler/$user.zip"
                    else "İndirilecek medya bulunamadı."
                )
            } catch (e: Exception) {
                setStatus("Hata: ${e.message}")
            } finally {
                downloadBtn.isEnabled = true
                progress.visibility = android.view.View.GONE
            }
        }
    }

    private fun doDownload(platform: Platform, user: String, cookies: String): Int {
        val sink = ZipSink(this, user)
        var failed = 0
        val onItem: (MediaItem) -> Unit = { item ->
            try {
                if (!sink.add(item)) failed++
            } catch (e: IOException) {
                failed++
            }
            setStatus("İndirilen: ${sink.count}  (başarısız: $failed)")
        }
        try {
            if (platform == Platform.INSTAGRAM) {
                InstagramClient(cookies).downloadReels(user, onItem) { setStatus(it) }
            } else {
                XClient(cookies).downloadMedia(user, onItem) { setStatus(it) }
            }
        } catch (e: Exception) {
            if (sink.count == 0) { sink.discard(); throw e }
            sink.close()
            throw IOException("${e.message} (o ana kadar ${sink.count} dosya ZIP'e yazıldı)")
        }
        val n = sink.count
        if (n == 0) sink.discard() else sink.close()
        return n
    }
}
