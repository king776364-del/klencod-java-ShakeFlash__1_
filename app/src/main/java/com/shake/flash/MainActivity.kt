package com.shake.flash

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var toggle: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setPadding(40, 40, 40, 60)
        }
        toggle = Button(this).apply {
            textSize = 18f
            setOnClickListener { onToggleClicked() }
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(status)
            addView(toggle)
        }
        setContentView(layout)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        }
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    private fun onToggleClicked() {
        val intent = Intent(this, ShakeService::class.java)
        if (ShakeService.isRunning) {
            stopService(intent)
        } else if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        toggle.postDelayed({ updateUi() }, 300)
    }

    private fun updateUi() {
        if (ShakeService.isRunning) {
            status.text = "الخدمة تعمل في الخلفية\n\nهز الهاتف مرتين لتشغيل الفلاش\nوهزّه مرتين لإطفائه\n\nيمكنك إغلاق التطبيق"
            toggle.text = "إيقاف الخدمة"
        } else {
            status.text = "الخدمة متوقفة\n\nاضغط الزر لتشغيلها"
            toggle.text = "تشغيل الخدمة"
        }
    }
}
