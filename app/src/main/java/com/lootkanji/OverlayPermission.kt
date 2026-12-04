package com.lootkanji

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

object OverlayPermission {

    fun canDraw(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            context.packageManager.checkPermission(
                Manifest.permission.SYSTEM_ALERT_WINDOW,
                context.packageName
            ) == PackageManager.PERMISSION_GRANTED
        }
}
