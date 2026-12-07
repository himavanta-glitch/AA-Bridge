package dev.caraalink.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import android.widget.TextView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * A YouTube-only browser drawn on the car screen. The picture is covered unless
 * GPS says the car is standing still; sound keeps playing.
 */
class CarYoutubeOverlay(private val context: Context) {

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    val view = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        isClickable = true // keep touches away from Android Auto underneath
    }
    /** Round icon sized and placed by the presentation, to sit in Android Auto's bottom bar. */
    val openButton = TextView(context).apply {
        text = "\u25B6"
        contentDescription = "YouTube"
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(Color.DKGRAY)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        setOnClickListener { open() }
    }

    private var web: WebView? = null
    private var cover: TextView? = null
    private var keyboard: View? = null
    private val prefs = context.getSharedPreferences("car_youtube", Context.MODE_PRIVATE)
    private var fullscreen: View? = null

    private val main = Handler(Looper.getMainLooper())
    private val location = context.getSystemService(LocationManager::class.java)
    private var speed = Float.MAX_VALUE
    private var fixAt = 0L

    private val listener = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            if (!fix.hasSpeed()) return
            speed = fix.speed
            fixAt = SystemClock.elapsedRealtime()
            updateCover()
        }
        // Android 10 has no default implementations for these.
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val tick = object : Runnable {
        override fun run() {
            updateCover()
            main.postDelayed(this, 1000)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "MissingPermission")
    private fun open() {
        if (web != null) {
            // Playing in the background: bring the same page back, so nothing restarts.
            view.layoutParams = FrameLayout.LayoutParams(match, match)
            openButton.visibility = View.GONE
            return
        }
        val page = WebView(context)
        page.settings.javaScriptEnabled = true
        page.settings.domStorageEnabled = true
        val adBlock = context.assets.open("yt-adblock.js").bufferedReader().use { it.readText() }
        // Must run before YouTube's own scripts; older WebViews fall back to page start.
        val early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (early) WebViewCompat.addDocumentStartJavaScript(page, adBlock, setOf("https://*.youtube.com"))
        page.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                if (!early && isYoutube(Uri.parse(url))) v.evaluateJavascript(adBlock, null)
            }
            // Returning true blocks the page: only YouTube may load.
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest) =
                request.isForMainFrame && !isYoutube(request.url)
        }
        val holder = FrameLayout(context)
        page.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(v: View, callback: CustomViewCallback) {
                fullscreen = v
                holder.addView(v, FrameLayout.LayoutParams(match, match))
            }
            override fun onHideCustomView() {
                fullscreen?.let { holder.removeView(it) }
                fullscreen = null
            }
        }
        holder.addView(page, FrameLayout.LayoutParams(match, match))
        val keys = buildKeyboard()
        keys.visibility = View.GONE
        holder.addView(keys, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))
        val saved = ScrollView(context).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        holder.addView(saved, FrameLayout.LayoutParams(match, match))
        val blocked = TextView(context).apply {
            setBackgroundColor(Color.BLACK)
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            isClickable = true
        }
        holder.addView(blocked, FrameLayout.LayoutParams(match, match))

        val bar = LinearLayout(context)
        bar.addView(button("Android Auto") { minimize() })
        bar.addView(button("Video") { page.loadUrl("https://m.youtube.com/") })
        bar.addView(button("Musik") { page.loadUrl("https://music.youtube.com/") })
        bar.addView(button("Saluran") {
            if (saved.visibility == View.VISIBLE) {
                saved.visibility = View.GONE
            } else {
                fillFavorites(saved, page)
                saved.visibility = View.VISIBLE
                keys.visibility = View.GONE
            }
        })
        val saveButton = button("Simpan") {}
        saveButton.setOnClickListener {
            val done = saveCurrent(page)
            saveButton.text = if (done) "Tersimpan" else "Bukan YouTube"
            main.postDelayed({ saveButton.text = "Simpan" }, 1500)
        }
        bar.addView(saveButton)
        bar.addView(button("Cari") { keys.visibility = if (keys.visibility == View.GONE) View.VISIBLE else View.GONE })
        bar.addView(button("Kembali") { if (page.canGoBack()) page.goBack() })

        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(bar, LinearLayout.LayoutParams(match, wrap))
        column.addView(holder, LinearLayout.LayoutParams(match, 0, 1f))
        view.addView(column, FrameLayout.LayoutParams(match, match))

        web = page
        cover = blocked
        keyboard = keys
        view.visibility = View.VISIBLE
        openButton.visibility = View.GONE
        speed = Float.MAX_VALUE
        fixAt = 0L
        // No permission or no GPS leaves the picture covered.
        runCatching { location.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper()) }
        tick.run()
        page.loadUrl("https://m.youtube.com/")
    }

    /**
     * Back to Android Auto while YouTube keeps playing. The page shrinks to one pixel instead of
     * being destroyed or hidden: a hidden WebView makes YouTube pause, a visible one does not.
     */
    private fun minimize() {
        view.layoutParams = FrameLayout.LayoutParams(1, 1)
        openButton.visibility = View.VISIBLE
    }

    /** Ends everything, including the sound. Used when the car session ends. */
    fun close() {
        main.removeCallbacks(tick)
        runCatching { location.removeUpdates(listener) }
        view.removeAllViews()
        view.visibility = View.GONE
        openButton.visibility = View.VISIBLE
        web?.destroy()
        web = null
        cover = null
        keyboard = null
        fullscreen = null
    }

    private fun updateCover() {
        val blocked = cover ?: return
        val fresh = fixAt != 0L && SystemClock.elapsedRealtime() - fixAt < FIX_MAX_AGE_MS
        val parked = fresh && speed < PARKED_MAX_MPS
        blocked.text = if (fresh) "Video disembunyikan saat mobil bergerak" else "Menunggu sinyal GPS..."
        blocked.visibility = if (parked) View.GONE else View.VISIBLE
        if (!parked) keyboard?.visibility = View.GONE
    }

    /** The car display gets no system keyboard, so search has its own. */
    private fun buildKeyboard(): LinearLayout {
        val board = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.DKGRAY)
        }
        val typed = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            hint = "Ketik pencarian"
            setHintTextColor(Color.LTGRAY)
        }
        board.addView(typed)
        fun row(vararg keys: Button) {
            val line = LinearLayout(context)
            keys.forEach { line.addView(it, LinearLayout.LayoutParams(0, wrap, 1f)) }
            board.addView(line, LinearLayout.LayoutParams(match, wrap))
        }
        for (letters in listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm")) {
            row(*letters.map { c -> button(c.toString()) { typed.append(c.toString()) } }.toTypedArray())
        }
        row(
            button("Spasi") { typed.append(" ") },
            button("Hapus") { typed.text = typed.text.dropLast(1) },
            button("Saluran") {
                // YouTube's channel-only filter.
                web?.loadUrl("https://m.youtube.com/results?search_query=" + Uri.encode(typed.text.toString()) + "&sp=" + Uri.encode("EgIQAg=="))
                typed.text = ""
                board.visibility = View.GONE
            },
            button("OK") {
                val music = web?.url?.startsWith("https://music.youtube.com") == true
                val search = if (music) "https://music.youtube.com/search?q=" else "https://m.youtube.com/results?search_query="
                web?.loadUrl(search + Uri.encode(typed.text.toString()))
                typed.text = ""
                board.visibility = View.GONE
            },
        )
        return board
    }

    private fun favorites(): MutableList<Pair<String, String>> = runCatching {
        val array = JSONArray(prefs.getString("favorites", "[]"))
        MutableList(array.length()) { array.getJSONObject(it).let { o -> o.getString("t") to o.getString("u") } }
    }.getOrDefault(mutableListOf())

    private fun storeFavorites(list: List<Pair<String, String>>) {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("t", it.first).put("u", it.second)) }
        prefs.edit().putString("favorites", array.toString()).apply()
    }

    /** Saves the page on screen (a channel, a video or a Music page). False if it is not YouTube. */
    private fun saveCurrent(page: WebView): Boolean {
        val url = page.url ?: return false
        if (!isYoutube(Uri.parse(url))) return false
        val title = (page.title ?: url).removeSuffix(" - YouTube").removeSuffix(" - YouTube Music").trim().ifEmpty { url }
        val list = favorites()
        if (list.none { it.second == url }) storeFavorites(list + (title to url))
        return true
    }

    private fun fillFavorites(panel: ScrollView, page: WebView) {
        panel.removeAllViews()
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val list = favorites()
        if (list.isEmpty()) {
            column.addView(TextView(context).apply {
                text = "Belum ada saluran tersimpan.\nBuka channel atau halaman musik, lalu tekan Simpan."
                setTextColor(Color.WHITE)
                textSize = 18f
                setPadding(24, 24, 24, 24)
            })
        }
        list.forEach { (title, url) ->
            val row = LinearLayout(context)
            row.addView(button(title) {
                panel.visibility = View.GONE
                page.loadUrl(url)
            }, LinearLayout.LayoutParams(0, wrap, 1f))
            row.addView(button("\u2715") {
                storeFavorites(favorites().filter { it.second != url })
                fillFavorites(panel, page)
            })
            column.addView(row, LinearLayout.LayoutParams(match, wrap))
        }
        panel.addView(column)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        setOnClickListener { onClick() }
    }

    private fun isYoutube(url: Uri): Boolean {
        val host = url.host ?: return false
        return url.scheme == "https" && (host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be")
    }

    private companion object {
        const val PARKED_MAX_MPS = 1.4f // about 5 km/h
        const val FIX_MAX_AGE_MS = 5000L
    }
}
