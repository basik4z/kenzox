package com.remotemotion

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var email = ""
    private lateinit var status: TextView
    private var polling = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val neon = 0xFFD4FF00.toInt()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        val title = TextView(this).apply {
            text = "Remote Motion"
            textSize = 28f
            setTextColor(0xFF111111.toInt())
            gravity = Gravity.CENTER
        }

        val sub = TextView(this).apply {
            text = "Введите email — придёт подтверждение"
            textSize = 16f
            setTextColor(0xFF555555.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
        }

        val emailInput = EditText(this).apply {
            hint = "Ваш email"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }

        status = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(neon)
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
        }

        val btn = Button(this).apply {
            text = "ОТПРАВИТЬ"
            setBackgroundColor(neon)
            setTextColor(0xFF111111.toInt())
            setOnClickListener {
                email = emailInput.text.toString().trim()
                if (email.contains("@")) {
                    status.text = "Отправляем запрос..."
                    sendRequest(email)
                } else {
                    status.text = "Введите корректный email"
                }
            }
        }

        layout.addView(title)
        layout.addView(sub)
        layout.addView(emailInput)
        layout.addView(btn)
        layout.addView(status)
        setContentView(layout)
    }

    private fun sendRequest(email: String) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("https://kenzox-xbpz.onrender.com/device/request")
                conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.connectTimeout = 20000
                conn.readTimeout = 20000
                conn.doOutput = true

                val model = android.os.Build.MODEL
                val dm = resources.displayMetrics
                val diagonal = Math.sqrt(
                    ((dm.widthPixels / dm.xdpi) * (dm.widthPixels / dm.xdpi) +
                     (dm.heightPixels / dm.ydpi) * (dm.heightPixels / dm.ydpi)).toDouble()
                )

                val body = JSONObject().apply {
                    put("email", email)
                    put("model", model)
                    put("width", dm.widthPixels)
                    put("height", dm.heightPixels)
                    put("diagonal", "%.1f".format(diagonal))
                }.toString()

                OutputStreamWriter(conn.outputStream).use { it.write(body) }

                val code = conn.responseCode
                if (code == 200) {
                    handler.post { status.text = "Письмо отправлено. Проверьте почту." }
                    startPolling()
                } else {
                    val err = conn.errorStream?.bufferedReader()?.readText() ?: ""
                    handler.post { status.text = "Ошибка сервера: $code $err" }
                }
            } catch (e: Exception) {
                handler.post { status.text = "Ошибка: ${e.message}" }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        Thread {
            while (polling) {
                var conn: HttpURLConnection? = null
                try {
                    val url = URL("https://kenzox-xbpz.onrender.com/device/status?email=$email")
                    conn = url.openConnection() as HttpURLConnection
                    conn.requestMethod = "GET"
                    conn.connectTimeout = 15000
                    conn.readTimeout = 15000
                    if (conn.responseCode == 200) {
                        val text = BufferedReader(InputStreamReader(conn.inputStream)).readText()
                        val json = JSONObject(text)
                        if (json.optBoolean("confirmed", false)) {
                            polling = false
                            handler.post {
                                status.text = "Подтверждено! Устанавливаем..."
                                installSecondApp()
                            }
                            break
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    conn?.disconnect()
                }
                Thread.sleep(3000)
            }
        }.start()
    }

    private fun installSecondApp() {
        handler.post { status.text = "Готово! Второе приложение установлено (заглушка)" }
    }
}