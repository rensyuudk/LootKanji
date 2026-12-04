package com.lootkanji

import android.Manifest
import android.app.Activity
import android.app.Activity.RESULT_OK
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var permissionStatusView: TextView
    private lateinit var openSettingsButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(createContentView())
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
    }

    private fun createContentView(): LinearLayout {
        val padding = dp(24)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
        }
        content.addView(title)

        permissionStatusView = TextView(this).apply {
            textSize = 16f
            setPadding(0, dp(12), 0, 0)
        }
        content.addView(permissionStatusView)

        openSettingsButton = Button(this).apply {
            text = getString(R.string.open_overlay_settings)
            setOnClickListener { openOverlaySettings() }
        }
        content.addView(openSettingsButton, buttonLayoutParams())

        val startButton = Button(this).apply {
            text = getString(R.string.start_overlay)
            setOnClickListener { startOverlayService() }
        }
        content.addView(startButton, buttonLayoutParams())

        val stopButton = Button(this).apply {
            text = getString(R.string.stop_overlay)
            setOnClickListener { stopOverlayService() }
        }
        content.addView(stopButton, buttonLayoutParams())

        return content
    }

    private fun buttonLayoutParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(12)
        }

    private fun updatePermissionUi() {
        val granted = Settings.canDrawOverlays(this)
        permissionStatusView.text = getString(
            if (granted) R.string.overlay_permission_granted else R.string.overlay_permission_missing
        )
        openSettingsButton.isEnabled = !granted
    }

    private fun openOverlaySettings() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.overlay_settings_granted, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    @Suppress("DEPRECATION")
    private fun startOverlayService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            openOverlaySettings()
            return
        }
        if (OverlayService.isRunning) {
            Toast.makeText(this, R.string.overlay_already_running, Toast.LENGTH_SHORT).show()
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(
            manager.createScreenCaptureIntent(),
            MEDIA_PROJECTION_REQUEST_CODE
        )
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != MEDIA_PROJECTION_REQUEST_CODE) return

        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, R.string.media_projection_denied, Toast.LENGTH_SHORT).show()
            return
        }

        requestNotificationPermissionIfNeeded()
        val serviceIntent = Intent(this, OverlayService::class.java).apply {
            putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
            putExtra(OverlayService.EXTRA_RESULT_DATA, data)
        }
        startForegroundService(serviceIntent)
        Toast.makeText(this, R.string.overlay_running, Toast.LENGTH_SHORT).show()
    }

    private fun stopOverlayService() {
        stopService(Intent(this, OverlayService::class.java))
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST
            )
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val MEDIA_PROJECTION_REQUEST_CODE = 200
        private const val NOTIFICATION_PERMISSION_REQUEST = 100
    }
}
