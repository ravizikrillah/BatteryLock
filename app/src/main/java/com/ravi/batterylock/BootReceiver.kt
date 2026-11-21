package com.ravi.batterylock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (context.packageManager.isPackageSuspended) {
            BatteryLockState.clearCommitment(context)
            runCatching { context.sendBroadcast(BatteryLockState.buildClearSyncIntent()) }
            return
        }

        // After parent unblocks BatteryLock in Family Link, reset any old unfinished commitment
        // so the device only locks if current live battery conditions require it.
        if (intent.action == Intent.ACTION_MY_PACKAGE_UNSUSPENDED) {
            BatteryLockState.clearCommitment(context)
            runCatching { context.sendBroadcast(BatteryLockState.buildClearSyncIntent()) }
        }

        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_MY_PACKAGE_UNSUSPENDED,
            Intent.ACTION_BATTERY_LOW,
            BatteryLockState.ACTION_REQUEST_TARGET_SYNC,
            "com.ravi.batterylock.WAKE_CHECK" -> {
                if (Settings.canDrawOverlays(context)) {
                    runCatching {
                        val serviceIntent = Intent(context, BatteryMonitorService::class.java)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            context.startForegroundService(serviceIntent)
                        } else {
                            context.startService(serviceIntent)
                        }
                    }
                }
            }
        }
    }
}
