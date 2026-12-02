package com.neitl.launcher.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.neitl.launcher.data.Prefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            if (Prefs(context).isLockScreenEnabled()) {
                LockScreenService.sync(context)
            }
        }
    }
}
