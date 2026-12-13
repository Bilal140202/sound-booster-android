package com.ansaribilal.soundbooster

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Turns the boost back on after a reboot or an app update, if it was on when the phone went down. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val relevant = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!relevant) return
        if (BoostEngine.settings(context).enabled) {
            BoostService.start(context)
        }
    }
}
