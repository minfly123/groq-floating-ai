package com.example.groqfloating

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs

class FloatingBubbleService : Service() {

    companion object {
        const val ACTION_ANALYZE_IMAGE = "com.example.groqfloating.ACTION_ANALYZE_IMAGE"
        private const val MODEL_VISION = "qwen/qwen3.8-27b"
        private const val MODEL_FALLBACK = "openai/gpt-oss-120b"
    }

    private lateinit var windowManager: WindowManager
    private var bubbleView: View? = null
    private var menuView: View? = null
    private var menuParams: WindowManager.LayoutParams? = null
    private var isMenuHiddenInPlace = false

    private var googlePopupView: View? = null
    private lateinit var apiKeyStore: ApiKeyStore
    private val httpClient = OkHttpClient()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            apiKeyStore = ApiKeyStore(this)
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            startForegroundNotification()
            showBubble()
        } catch (e: Exception) {
            e.printStackTrace()
            mainHandler.post {
                Toast.makeText(this, "Error service: ${e.message}", Toast.LENGTH_LONG).show()
            }
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ANALYZE_IMAGE) {
            val imagePath = intent.getStringExtra(ScreenCropActivity.EXTRA_CROPPED_PATH)
            if (!imagePath.isNullOrEmpty()) {
                ensureMenuVisibleAtSameSpot()
                val tvResult = menuView?.findViewById<TextView>(R.id.tvFloatingResult)
                val apiKey = apiKeyStore.getApiKey()
                if (apiKey.isNullOrEmpty()) {
                    tvResult?.text = "API Key Groq belum diisi di aplikasi utama."
                } else {
                    tvResult?.text = "Membaca area soal dan memproses jawaban..."
                    analyzeCroppedImage(apiKey, imagePath) { answer ->
                        mainHandler.post {
                            tvResult?.text = answer
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "groq_floating_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Groq Floating AI Aktif",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Groq Floating AI")
            .setContentText("Bubble AI siap digunakan")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()

        startForeground(1, notification)
    }

    private fun showBubble() {
        if (bubbleView != null) return

        val themedContext = ContextThemeWrapper(this, androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        val sizePx = (58 * resources.displayMetrics.density).toInt()

        val bubble = TextView(themedContext).apply {
            text = "AI"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2563EB"))
            }
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 30
            y = 380
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isMove = false

        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isMove = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        isMove = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        safeUpdateViewLayout(bubble, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isMove) {
                        if (menuView != null && isMenuHiddenInPlace) {
                            ensureMenuVisibleAtSameSpot()
                        } else {
                            toggleFloatingMenu()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = bubble
        windowManager.addView(bubbleView, params)
    }

    private fun toggleFloatingMenu() {
        if (menuView != null) {
            removeMenu()
            return
        }

        val themedContext = ContextThemeWrapper(this, androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.layout_floating_menu, null)

        val params = menuParams ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            x = 0
            y = 0
        }
        menuParams = params

        val btnCropAsk = view.findViewById<Button>(R.id.btnCropAsk)
        val btnFloatingGoogle = view.findViewById<Button>(R.id.btnFloatingGoogle)
        val btnHideMenu = view.findViewById<Button>(R.id.btnHideMenu)
        val btnCloseMenu = view.findViewById<Button>(R.id.btnCloseMenu)

        btnCropAsk.setOnClickListener {
            hideMenuInPlace()
            mainHandler.postDelayed({
                val cropIntent = Intent(this, ScreenCropActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(cropIntent)
            }, 200)
        }

        btnFloatingGoogle.setOnClickListener {
            openFloatingGooglePopup("https://www.google.com")
        }

        btnHideMenu.setOnClickListener {
            hideMenuInPlace()
            Toast.makeText(
                this,
                "Menu disembunyikan di tempat (klik bubble AI untuk memunculkan lagi)",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnCloseMenu.setOnClickListener {
            removeMenu()
        }

        isMenuHiddenInPlace = false
        menuView = view
        windowManager.addView(menuView, params)
    }

    private fun hideMenuInPlace() {
        val currentView = menuView ?: return
        val params = menuParams ?: return
        isMenuHiddenInPlace = true
        params.alpha = 0f
        params.flags = params.flags or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        safeUpdateViewLayout(currentView, params)
    }

    private fun ensureMenuVisibleAtSameSpot() {
        if (menuView == null) {
            toggleFloatingMenu()
            return
        }
        val currentView = menuView ?: return
        val params = menuParams ?: return
        isMenuHiddenInPlace = false
        params.alpha = 1f
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        safeUpdateViewLayout(currentView, params)
    }

    private fun openFloatingGooglePopup(initialUrl: String) {
        removeGooglePopup()

        val themedContext = ContextThemeWrapper(this, androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        val density = resources.displayMetrics.density

        val container = LinearLayout(themedContext).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#18181B"))
            val pad = (10 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val header = LinearLayout(themedContext).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val title = TextView(themedContext).apply {
            text = "Google Floating"
            setTextColor(Color.WHITE)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnClosePopup = Button(themedContext).apply {
            text = "Tutup"
            textSize = 11f
            setOnClickListener { removeGooglePopup() }
        }

        header.addView(title)
        header.addView(btnClosePopup)

        val webView = WebView(themedContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    return false
                }
            }
            loadUrl(initialUrl)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (340 * density).toInt()
            )
        }

        container.addView(header)
        container.addView(webView)

        val popupParams = WindowManager.LayoutParams(
            (340 * density).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        googlePopupView = container
        windowManager.addView(googlePopupView, popupParams)
    }

    private fun analyzeCroppedImage(
        apiKey: String,
        imagePath: String,
        onResult: (String) -> Unit
    ) {
        val file = File(imagePath)
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        if (bitmap == null) {
            onResult("Gagal memuat gambar hasil crop.")
            return
        }

        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 78, baos)
        if (!bitmap.isRecycled) {
            bitmap.recycle()
        }
        file.delete()

        val base64Image = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        val dataUrl = "data:image/jpeg;base64,$base64Image"

        sendGroqVisionRequest(apiKey, dataUrl, MODEL_VISION) { firstResult ->
            if (firstResult.startsWith("Error API")) {
                sendGroqTextFallback(apiKey, MODEL_FALLBACK, onResult)
            } else {
                onResult(firstResult)
            }
        }
    }

    private fun sendGroqVisionRequest(
        apiKey: String,
        dataUrl: String,
        modelId: String,
        onResult: (String) -> Unit
    ) {
        val systemPrompt =
            "Kamu adalah asisten jawab soal. JANGAN pernah menulis ulang atau menyalin soalnya. " +
                "Langsung berikan jawaban akhir dan penjelasan singkat saja dalam bahasa Indonesia."

        val userContent = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "text")
                put("text", "Jawab soal pada gambar ini secara langsung dan ringkas tanpa menulis ulang soalnya.")
            })
            put(JSONObject().apply {
                put("type", "image_url")
                put("image_url", JSONObject().apply {
                    put("url", dataUrl)
                })
            })
        }

        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })
            put(JSONObject().apply {
                put("role", "user")
                put("content", userContent)
            })
        }

        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("messages", messages)
            put("temperature", 0.2)
        }

        executeGroqPost(apiKey, bodyJson, onResult)
    }

    private fun sendGroqTextFallback(
        apiKey: String,
        modelId: String,
        onResult: (String) -> Unit
    ) {
        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", "Jawab ringkas tanpa mengulang soal.")
            })
            put(JSONObject().apply {
                put("role", "user")
                put("content", "Model gambar sedang tidak tersedia atau kena limit. Beri tahu pengguna bahwa soal gambar belum bisa diproses saat ini.")
            })
        }

        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("messages", messages)
            put("temperature", 0.2)
        }

        executeGroqPost(apiKey, bodyJson, onResult)
    }

    private fun executeGroqPost(
        apiKey: String,
        bodyJson: JSONObject,
        onResult: (String) -> Unit
    ) {
        val requestBody = bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        val request = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(requestBody)
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onResult("Gagal terhubung ke Groq: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val responseText = it.body?.string().orEmpty()
                    if (!it.isSuccessful) {
                        onResult("Error API (${it.code}): $responseText")
                        return
                    }
                    try {
                        val json = JSONObject(responseText)
                        val choices = json.getJSONArray("choices")
                        val content = choices.getJSONObject(0)
                            .getJSONObject("message")
                            .getString("content")
                        onResult(content.trim())
                    } catch (e: Exception) {
                        onResult("Gagal membaca respons: ${e.message}")
                    }
                }
            }
        })
    }

    private fun safeRemoveView(view: View?) {
        if (view == null) return
        try {
            if (view.isAttachedToWindow) {
                windowManager.removeView(view)
            }
        } catch (_: Exception) {
        }
    }

    private fun safeUpdateViewLayout(view: View?, params: WindowManager.LayoutParams?) {
        if (view == null || params == null) return
        try {
            if (view.isAttachedToWindow) {
                windowManager.updateViewLayout(view, params)
            }
        } catch (_: Exception) {
        }
    }

    private fun removeGooglePopup() {
        safeRemoveView(googlePopupView)
        googlePopupView = null
    }

    private fun removeMenu() {
        safeRemoveView(menuView)
        menuView = null
        isMenuHiddenInPlace = false
    }

    override fun onDestroy() {
        removeGooglePopup()
        removeMenu()
        safeRemoveView(bubbleView)
        bubbleView = null
        super.onDestroy()
    }
}
