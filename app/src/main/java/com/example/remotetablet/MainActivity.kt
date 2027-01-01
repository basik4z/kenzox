package com.example.remotetablet

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var ws: WebSocket? = null

    private lateinit var urlField: EditText
    private lateinit var statusView: TextView
    private lateinit var fpsView: TextView
    private lateinit var captureBtn: Button
    private lateinit var stopBtn: Button

    private var frames = 0
    private var lastFpsTime = System.currentTimeMillis()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(40, 60, 40, 40)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "REMOTE TABLET"
            textSize = 24f
            setTextColor(Color.parseColor("#00FF88"))
            gravity = Gravity.CENTER
        }

        urlField = EditText(this).apply {
            hint = "wss://kenzox-xbpz.onrender.com/ws?token=...&device=my-tablet"
            setHintTextColor(Color.parseColor("#666666"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#111111"))
            setPadding(20, 20, 20, 20)
        }

        val connectBtn = Button(this).apply {
            text = "CONNECT"
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.parseColor("#00FF88"))
        }

        statusView = TextView(this).apply {
            text = "● OFFLINE"
            setTextColor(Color.parseColor("#FF4444"))
            textSize = 16f
            gravity = Gravity.CENTER
        }

        fpsView = TextView(this).apply {
            text = "FPS: 0"
            setTextColor(Color.parseColor("#FFFF00"))
            textSize = 14f
            gravity = Gravity.CENTER
        }

        captureBtn = Button(this).apply {
            text = "START CAPTURE"
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.parseColor("#FFFF00"))
            isEnabled = false
        }

        stopBtn = Button(this).apply {
            text = "STOP"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#333333"))
            isEnabled = false
        }

        val accessibilityBtn = Button(this).apply {
            text = "ACCESSIBILITY SETTINGS"
            setTextColor(Color.parseColor("#00FF88"))
            setBackgroundColor(Color.parseColor("#111111"))
        }

        root.addView(title)
        root.addView(urlField)
        root.addView(connectBtn)
        root.addView(statusView)
        root.addView(fpsView)
        root.addView(captureBtn)
        root.addView(stopBtn)
        root.addView(accessibilityBtn)

        setContentView(root)

        connectBtn.setOnClickListener {
            val url = urlField.text.toString().trim()
            if (url.isEmpty()) {
                statusView.text = "● URL EMPTY"
                statusView.setTextColor(Color.parseColor("#FF4444"))
            } else {
                connectWs(url)
            }
        }

        captureBtn.setOnClickListener {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mgr.createScreenCaptureIntent(), 1001)
        }

        stopBtn.setOnClickListener {
            stopCapture()
        }

        accessibilityBtn.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001 && resultCode == RESULT_OK && data != null) {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = mgr.getMediaProjection(resultCode, data)
            startCapture()
        }
    }

    private fun connectWs(url: String) {
        val client = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()

        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                runOnUiThread {
                    statusView.text = "● CONNECTED"
                    statusView.setTextColor(Color.parseColor("#00FF88"))
                    captureBtn.isEnabled = true
                    stopBtn.isEnabled = true
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                runOnUiThread {
                    statusView.text = "● ERROR: ${t.message}"
                    statusView.setTextColor(Color.parseColor("#FF4444"))
                    captureBtn.isEnabled = false
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                runOnUiThread {
                    statusView.text = "● CLOSED"
                    statusView.setTextColor(Color.parseColor("#FF4444"))
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val j = JSONObject(text)
                if (j.optString("type") == "tap") {
                    val x = (j.optDouble("x") * resources.displayMetrics.widthPixels).toFloat()
                    val y = (j.optDouble("y") * resources.displayMetrics.heightPixels).toFloat()
                    TapService.instance?.tap(x, y)
                }
            }
        })
    }

    private fun startCapture() {
        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels

        reader = ImageReader.newInstance(w, h, 0x1, 2)
        display = projection?.createVirtualDisplay(
            "cap", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface, null, null
        )

        Thread {
            while (true) {
                val image = reader?.acquireLatestImage()
                if (image != null) {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val bitmap = Bitmap.createBitmap(
                        plane.rowStride / plane.pixelStride,
                        image.height,
                        Bitmap.Config.ARGB_8888
                    )
                    bitmap.copyPixelsFromBuffer(buffer)

                    val baos = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 60, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

                    ws?.send("{\"type\":\"frame\",\"data\":\"$b64\"}")

                    frames++
                    val now = System.currentTimeMillis()
                    if (now - lastFpsTime >= 1000) {
                        val fps = frames
                        frames = 0
                        lastFpsTime = now
                        runOnUiThread { fpsView.text = "FPS: $fps" }
                    }
                    image.close()
                }
                Thread.sleep(1000)
            }
        }.start()
    }

    private fun stopCapture() {
        display?.release()
        display = null
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
        ws?.close(1000, "stop")
        ws = null
        runOnUiThread {
            statusView.text = "● OFFLINE"
            statusView.setTextColor(Color.parseColor("#FF4444"))
            captureBtn.isEnabled = false
            stopBtn.isEnabled = false
        }
    }
}