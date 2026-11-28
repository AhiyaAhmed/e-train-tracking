package com.etrain.tracking.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Diagnostic screen shown when the app crashes on launch.
 * The default uncaught-exception handler in MainActivity starts this activity
 * with the stack trace, so the user can screenshot it and send it to Muse.
 * Plain Android Views on purpose — no Compose, so a Compose crash cannot
 * take this screen down too. Remove once the launch crash is fixed.
 */
class CrashReportActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val trace = intent.getStringExtra(EXTRA_TRACE) ?: "No trace available."

        val title = TextView(this).apply {
            text = "E-Train Tracking বন্ধ হয়ে গেছে"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(24, 32, 24, 8)
        }
        val hint = TextView(this).apply {
            text = "এই পাতার স্ক্রিনশট WhatsApp-এ পাঠাও — এতে আসল এররটা লেখা আছে।"
            textSize = 15f
            setTextColor(Color.parseColor("#F1F5F9"))
            setPadding(24, 0, 24, 16)
        }
        val traceView = TextView(this).apply {
            text = trace
            textSize = 12f
            setTextColor(Color.parseColor("#F97316"))
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(24, 16, 24, 32)
        }
        val scroll = ScrollView(this).apply {
            addView(traceView)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A1020"))
            gravity = Gravity.TOP
            addView(title)
            addView(hint)
            addView(scroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            ))
        }
        setContentView(root)
    }

    companion object {
        const val EXTRA_TRACE = "trace"
    }
}
