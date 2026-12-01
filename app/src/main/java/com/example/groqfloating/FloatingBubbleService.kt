package com.example.groqfloating

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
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
import java.io.IOException
import kotlin.math.abs

class FloatingBubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private var bubbleView: View? = null
    private var menuView: View? = null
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
            mainHandler.post {
                Toast.makeText(this, "Bubble AI terpasang!", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            mainHandler.post {
                Toast.makeText(
                    this,
                    "Error bubble: ${e.javaClass.simpleName} - ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
            stopSelf()
        }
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
            .setContentText("Bubble AI aktif di layar")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()

        startForeground(1, notification)
    }

    private fun showBubble() {
        if (bubbleView != null) return

        val themedContext = ContextThemeWrapper(this, androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        val sizePx = (60 * resources.displayMetrics.density).toInt()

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
            x = 40
            y = 400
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
                        windowManager.updateViewLayout(bubble, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isMove) {
                        toggleFloatingMenu()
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

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val etPrompt = view.findViewById<EditText>(R.id.etFloatingPrompt)
        val tvResult = view.findViewById<TextView>(R.id.tvFloatingResult)
        val btnAutoSolve = view.findViewById<Button>(R.id.btnAutoSolve)
        val btnSearchGoogle = view.findViewById<Button>(R.id.btnSearchGoogle)
        val btnClose = view.findViewById<Button>(R.id.btnCloseMenu)

        btnAutoSolve.setOnClickListener {
            val question = etPrompt.text.toString().trim()
            if (question.isEmpty()) {
                Toast.makeText(this, "Tulis soalnya dulu ya", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val apiKey = apiKeyStore.getApiKey()
            if (apiKey.isNullOrEmpty()) {
                tvResult.text = "API Key Groq belum diisi. Buka aplikasi utama lalu simpan API Key dulu."
                return@setOnClickListener
            }
            tvResult.text = "Memproses jawaban dari Groq..."
            askGroq(apiKey, question) { answer ->
                mainHandler.post {
                    tvResult.text = answer
                }
            }
        }

        btnSearchGoogle.setOnClickListener {
            val query = etPrompt.text.toString().trim()
            if (query.isEmpty()) {
                Toast.makeText(this, "Tulis kata kunci atau soal untuk dicari", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val url = "https://www.google.com/search?q=${Uri.encode(query)}"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }

        btnClose.setOnClickListener {
            removeMenu()
        }

        menuView = view
        windowManager.addView(menuView, params)
    }

    private fun askGroq(apiKey: String, question: String, onResult: (String) -> Unit) {
        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", "Kamu adalah asisten belajar yang menjawab soal secara tepat, jelas, dan ringkas dalam bahasa Indonesia.")
            })
            put(JSONObject().apply {
                put("role", "user")
                put("content", question)
            })
        }

        val bodyJson = JSONObject().apply {
            put("model", "llama-3.3-70b-versatile")
            put("messages", messages)
            put("temperature", 0.2)
        }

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

    private fun removeMenu() {
        menuView?.let {
            windowManager.removeView(it)
            menuView = null
        }
    }

    override fun onDestroy() {
        removeMenu()
        bubbleView?.let {
            windowManager.removeView(it)
            bubbleView = null
        }
        super.onDestroy()
    }
}
