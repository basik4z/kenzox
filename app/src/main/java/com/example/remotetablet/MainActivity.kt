package com.example.remotetablet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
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
    private var capturing = false

    private val green = Color.parseColor("#00FF88")
    private val yellow = Color.parseColor("#FFFF00")
    private val black = Color.parseColor("#000000")
    private val dark = Color.parseColor("#0A0A0A")
    private val gray = Color.parseColor("#222222")

    private fun roundBg(color: Int, radius: Float = 24f): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 42)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(black)
            setPadding(48, 72, 48, 48)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "REMOTE TABLET"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(green)
            gravity = Gravity.CENTER
            letterSpacing = 0.15f
        }

        val subtitle = TextView(this).apply {
            text = "NEON CONTROL PANEL"
            textSize = 12f
            setTextColor(Color.parseColor("#666666"))
            gravity = Gravity.CENTER
            letterSpacing = 0.25f
            setPadding(0, 4, 0, 32)
        }

        urlField = EditText(this).apply {
            hint = "wss://kenzox-xbpz.onrender.com/ws?user=...&pass=...&device=my-tablet"
            setHintTextColor(Color.parseColor("#555555"))
            setTextColor(Color.WHITE)
            textSize = 13f
            background = roundBg(dark)
            setPadding(28, 28, 28, 28)
            minHeight = 96
        }

        val connectBtn = Button(this).apply {
            text = "CONNECT"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(black)
            background = roundBg(green)
            letterSpacing = 0.15f
            setPadding(0, 24, 0, 24)
        }

        statusView = TextView(this).apply {
            text = "● OFFLINE"
            setTextColor(Color.parseColor("#FF4444"))
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 28, 0, 8)
        }

        fpsView = TextView(this).apply {
            text = "FPS: 0"
            setTextColor(yellow)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            letterSpacing = 0.1f
        }

        captureBtn = Button(this).apply {
            text = "START CAPTURE"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(black)
            background = roundBg(yellow)
            isEnabled = false
            alpha = 0.4f
            setPadding(0, 24, 0, 24)
        }

        stopBtn = Button(this).apply {
            text = "STOP"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = roundBg(gray)
            isEnabled = false
            alpha = 0.4f
            setPadding(0, 24, 0, 24)
        }

        val accessibilityBtn = Button(this).apply {
            text = "ACCESSIBILITY SETTINGS"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(green)
            background = roundBg(dark)
            setPadding(0, 24, 0, 24)
        }

        fun lp(): LinearLayout.LayoutParams =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 10, 0, 10) }

        root.addView(title)
        root.addView(subtitle, lp())
        root.addView(urlField, lp())
        root.addView(connectBtn, lp())
        root.addView(statusView, lp())
        root.addView(fpsView, lp())
        root.addView(captureBtn, lp())
        root.addView(stopBtn, lp())
        root.addView(accessibilityBtn, lp())

        setContentView(root)

        connectBtn.setOnClickListener {
            val url = urlField.text.toString().trim()
            if (url.isEmpty()) {
                statusView.text = "● URL EMPTY"
                statusView.setTextColor(Color.parseColor("#FF4444"))
            } else {
                statusView.text = "● CONNECTING..."
                statusView.setTextColor(yellow)
                connectWs(url)
            }
        }

        captureBtn.setOnClickListener {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mgr.createScreenCaptureIntent(), 1001)
        }

        stopBtn.setOnClickListener { stopCapture() }

        accessibilityBtn.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001 && resultCode == RESULT_OK && data != null) {
            try {
                val svcIntent = Intent(this, CaptureService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent)
                else startService(svcIntent)

                Handler(Looper.getMainLooper()).postDelayed({
                    try {
                        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        projection = mgr.getMediaProjection(resultCode, data)

                        val cb = object : MediaProjection.Callback() {
                            override fun onStop() {
                                runOnUiThread {
                                    statusView.text = "● CAPTURE STOPPED"
                                    statusView.setTextColor(Color.parseColor("#FF4444"))
                                }
                            }
                        }
                        projection?.registerCallback(cb, Handler(Looper.getMainLooper()))

                        startCapture()
                    } catch (e: Throwable) {
                        statusView.text = "● CAPTURE ERR: ${e.message}"
                        statusView.setTextColor(Color.parseColor("#FF4444"))
                    }
                }, 500)
            } catch (e: Throwable) {
                statusView.text = "● SERVICE ERR: ${e.message}"
                statusView.setTextColor(Color.parseColor("#FF4444"))
            }
        }
    }

    private fun connectWs(url: String) {
        ws?.cancel()

        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()

        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                runOnUiThread {
                    statusView.text = "● CONNECTED"
                    statusView.setTextColor(green)
                    captureBtn.isEnabled = true
                    captureBtn.alpha = 1f
                    stopBtn.isEnabled = true
                    stopBtn.alpha = 1f
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                runOnUiThread {
                    statusView.text = "● ERROR: ${t.javaClass.simpleName} ${t.message ?: ""}"
                    statusView.setTextColor(Color.parseColor("#FF4444"))
                    captureBtn.isEnabled = false
                    captureBtn.alpha = 0.4f
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                runOnUiThread {
                    statusView.text = "● CLOSED: $code $reason"
                    statusView.setTextColor(Color.parseColor("#FF4444"))
                    captureBtn.isEnabled = false
                    captureBtn.alpha = 0.4f
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val j = JSONObject(text)
                    if (j.optString("type") == "tap") {
                        val x = (j.optDouble("x") * resources.displayMetrics.widthPixels).toFloat()
                        val y = (j.optDouble("y") * resources.displayMetrics.heightPixels).toFloat()
                        TapService.instance?.tap(x, y)
                    }
                } catch (_: Throwable) {}
            }
        })
    }

    private fun startCapture() {
        if (capturing) return
        capturing = true

        try {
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
                while (capturing) {
                    val image = reader?.acquireLatestImage()
                    if (image != null) {
                        try {
                            val plane = image.planes[0]
                            val buffer = plane.buffer
                            val bitmap = Bitmap.createBitmap(
                                plane.rowStride / plane.pixelStride,
                                image.height,
                                Bitmap.Config.ARGB_8888
                            )
                            bitmap.copyPixelsFromBuffer(buffer)

                            val baos = ByteArrayOutputStream()
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 30, baos)
                            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

                            if (baos.size() < 200_000) {
                                val ok = ws?.send("{\"type\":\"frame\",\"data\":\"$b64\"}") ?: false
                                if (!ok) {
                                    runOnUiThread {
                                        statusView.text = "● WS CLOSED"
                                        statusView.setTextColor(Color.parseColor("#FF4444"))
                                    }
                                }
                            }

                            frames++
                            val now = System.currentTimeMillis()
                            if (now - lastFpsTime >= 1000) {
                                val fps = frames
                                frames = 0
                                lastFpsTime = now
                                runOnUiThread { fpsView.text = "FPS: $fps" }
                            }
                        } catch (_: Throwable) {
                        } finally {
                            image.close()
                        }
                    }
                    Thread.sleep(2000)
                }
            }.start()
        } catch (e: Throwable) {
            capturing = false
            statusView.text = "● START ERR: ${e.message}"
            statusView.setTextColor(Color.parseColor("#FF4444"))
        }
    }

    private fun stopCapture() {
        capturing = false
        try { display?.release() } catch (_: Throwable) {}
        display = null
        try { reader?.close() } catch (_: Throwable) {}
        reader = null
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        ws?.close(1000, "stop")
        ws = null
        runOnUiThread {
            statusView.text = "● OFFLINE"
            statusView.setTextColor(Color.parseColor("#FF4444"))
            captureBtn.isEnabled = false
            captureBtn.alpha = 0.4f
            stopBtn.isEnabled = false
            stopBtn.alpha = 0.4f
        }
    }
}

class CaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channelId = "capture"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(channelId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(channelId, "Capture", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val notif: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("RemoteTablet")
            .setContentText("Захват экрана активен")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notif)
        }
        return START_STICKY
    }
}