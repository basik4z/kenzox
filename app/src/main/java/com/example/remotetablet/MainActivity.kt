package com.remotemotion

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {
    private var confirmed = false
    private var email = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

        val status = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(0xFF38bdf8.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
        }

        val btn = Button(this).apply {
            text = "Отправить"
            setOnClickListener {
                email = emailInput.text.toString().trim()
                if (email.contains("@")) {
                    status.text = "Отправляем запрос..."
                    sendRequest(email, status)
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

    private fun sendRequest(email: String, status: TextView) {
        // Здесь должен быть POST на сервер /device/request
        // и опрос /device/status?email=...
        // Пока заглушка:
        status.text = "Запрос отправлен. Подтвердите на сайте."
    }

    private fun installSecondApp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                intent.data = Uri.parse("package:$packageName")
                startActivity(intent)
                return
            }
        }
        // Копируем APK из assets и запускаем установку
        val apkFile = File(filesDir, "second.apk")
        assets.open("second.apk").use { input ->
            FileOutputStream(apkFile).use { output -> input.copyTo(output) }
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.fromFile(apkFile), "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }
}