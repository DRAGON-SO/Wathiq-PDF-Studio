package com.wathiq.pdfstudio.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives [PackageInstaller] session status callbacks for the update
 * install. Must be declared in the manifest (not exported; the
 * [android.app.PendingIntent] that targets it is created by this app, so
 * the system delivers it with this app's identity).
 *
 * [PackageInstaller.STATUS_PENDING_USER_ACTION] carries the system
 * confirmation intent, which is launched here so the user always confirms
 * the install explicitly. Terminal statuses are forwarded to
 * [UpdateManager] through [UpdateInstallBridge].
 */
class UpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE
        )
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = extractConfirmationIntent(intent)
                if (confirmation == null) {
                    UpdateInstallBridge.dispatchAndClear(
                        PackageInstaller.STATUS_FAILURE
                    )
                    return
                }
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(confirmation)
                } catch (e: Exception) {
                    UpdateInstallBridge.dispatchAndClear(
                        PackageInstaller.STATUS_FAILURE
                    )
                }
                // Non-terminal: stay in Installing until the user decides.
            }
            else -> UpdateInstallBridge.dispatchAndClear(status)
        }
    }

    private fun extractConfirmationIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
        }

    companion object {
        const val ACTION = "com.wathiq.pdfstudio.UPDATE_INSTALL_STATUS"
    }
}

/**
 * Static, thread-safe bridge from [UpdateInstallReceiver] (instantiated by
 * the system) back to the singleton [UpdateManager]. Holds at most one
 * handler, registered before the install session is committed and cleared
 * on the first terminal status. If the process died mid-install the handler
 * is gone and terminal statuses are dropped; the pending-user-action
 * confirmation is still launched by the receiver itself.
 */
internal object UpdateInstallBridge {

    @Volatile
    private var handler: ((Int) -> Unit)? = null

    fun register(handler: (Int) -> Unit) {
        synchronized(this) { this.handler = handler }
    }

    fun clear() {
        synchronized(this) { handler = null }
    }

    /**
     * Delivers a terminal [status] to the registered handler, clearing it
     * first and atomically: the handler runs outside the lock, so a retry
     * it triggers (registering a fresh handler) can never be wiped by a
     * late clear from this delivery.
     */
    fun dispatchAndClear(status: Int) {
        val current = synchronized(this) {
            val registered = handler
            handler = null
            registered
        }
        current?.invoke(status)
    }
}
