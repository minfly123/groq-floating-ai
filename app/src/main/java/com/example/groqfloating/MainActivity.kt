package com.example.groqfloating

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private val overlayRequestCode = 1001
    private lateinit var apiKeyStore: ApiKeyStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        apiKeyStore = ApiKeyStore(this)

        val etApiKey = findViewById<EditText>(R.id.etApiKey)
        val btnSaveKey = findViewById<Button>(R.id.btnSaveKey)
        val btnGuideKey = findViewById<Button>(R.id.btnGuideKey)
        val btnStartBubble = findViewById<Button>(R.id.btnStartBubble)
        val tvGuideBox = findViewById<TextView>(R.id.tvGuideBox)

        etApiKey.setText(apiKeyStore.getApiKey() ?: "")

        btnSaveKey.setOnClickListener {
            val key = etApiKey.text.toString().trim()
            if (key.isEmpty()) {
                Toast.makeText(this, "API Key tidak boleh kosong", Toast.LENGTH_SHORT).show()
            } else {
                apiKeyStore.saveApiKey(key)
                Toast.makeText(this, "API Key berhasil disimpan", Toast.LENGTH_SHORT).show()
            }
        }

        btnGuideKey.setOnClickListener {
            tvGuideBox.visibility = if (tvGuideBox.visibility == View.VISIBLE) {
                View.GONE
            } else {
                View.VISIBLE
            }
        }

        btnStartBubble.setOnClickListener {
            checkOverlayAndStartService()
        }
    }

    private fun checkOverlayAndStartService() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, overlayRequestCode)
        } else {
            startFloatingBubbleService()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == overlayRequestCode) {
            if (Settings.canDrawOverlays(this)) {
                startFloatingBubbleService()
            } else {
                Toast.makeText(this, "Izin jendela mengambang diperlukan", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startFloatingBubbleService() {
        val intent = Intent(this, FloatingBubbleService::class.java)
        startForegroundService(intent)
        Toast.makeText(this, "Jendela mengambang diaktifkan", Toast.LENGTH_SHORT).show()
    }
}
