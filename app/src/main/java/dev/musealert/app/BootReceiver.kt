package dev.musealert.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 端末の再起動やアプリの更新の前に監視していたなら、監視を再開する。
 * 更新するとプロセスごと止められ、START_STICKY でも起き直さないため。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in RESTART_ACTIONS && Settings(context).monitoring) {
            UsageMonitorService.start(context)
        }
    }

    private companion object {
        val RESTART_ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
