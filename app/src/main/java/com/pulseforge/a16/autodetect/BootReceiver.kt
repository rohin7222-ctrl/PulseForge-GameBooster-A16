package com.pulseforge.a16.autodetect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Ensures PulseForge auto-detect configuration stays armed cleanly across
 * device reboots and app updates on One UI 9.0 / Android 17.
 * Note: Android automatically rebinds enabled AccessibilityServices after boot
 * as long as Battery is set to Unrestricted / Never Sleeping Apps.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            if (!AutoPrefs.isAutoEnabled(context)) {
                AutoPrefs.setAutoEnabled(context, true)
            }
        }
    }
}
