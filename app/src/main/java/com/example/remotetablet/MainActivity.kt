package com.remotemotion

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        val title = TextView(this).apply { text = "Remote Motion"; textSize = 24f }
        val status = TextView(this).apply { text = "Готово к захвату экрана"; textSize = 16f }
        val btn = Button(this).apply {
            text = "Начать захват"
            setOnClickListener { status.text = "Захват запущен" }
        }
        layout.addView(title)
        layout.addView(status)
        layout.addView(btn)
        setContentView(layout)
    }
}