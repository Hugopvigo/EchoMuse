package io.echomuse.app.kiosk

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Safe wrapper around [DevicePolicyManager] for optional Device Owner kiosk mode.
 * Every DPM call is guarded so callers never crash when EchoMuse is not Device Owner.
 */
object KioskController {
    private const val PREFS_NAME = "kiosk_prefs"
    private const val KEY_ENABLED = "kiosk_enabled"

    private fun dpm(context: Context): DevicePolicyManager? =
        runCatching {
            context.applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        }.getOrNull()

    private fun adminComponent(context: Context): ComponentName =
        ComponentName(context.applicationContext, KioskAdminReceiver::class.java)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDeviceOwner(context: Context): Boolean =
        runCatching {
            dpm(context)?.isDeviceOwnerApp(context.applicationContext.packageName) == true
        }.getOrDefault(false)

    fun isEnabled(context: Context): Boolean =
        runCatching {
            prefs(context).getBoolean(KEY_ENABLED, false)
        }.getOrDefault(false)

    fun setEnabled(context: Context, enabled: Boolean) {
        runCatching {
            prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }

    fun applyPolicies(context: Context) {
        if (!isDeviceOwner(context)) return
        val manager = dpm(context) ?: return
        val admin = adminComponent(context)
        val pkg = context.applicationContext.packageName
        if (isEnabled(context)) {
            runCatching { manager.setLockTaskPackages(admin, arrayOf(pkg)) }
            runCatching { manager.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE) }
            runCatching { manager.setStatusBarDisabled(admin, true) }
            runCatching { manager.setKeyguardDisabled(admin, true) }
        } else {
            runCatching { manager.setStatusBarDisabled(admin, false) }
            runCatching { manager.setKeyguardDisabled(admin, false) }
            runCatching { manager.setLockTaskPackages(admin, emptyArray()) }
        }
    }

    fun enter(activity: Activity) {
        if (!isEnabled(activity) || !isDeviceOwner(activity)) return
        applyPolicies(activity)
        val am = runCatching {
            activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        val alreadyLocked = runCatching {
            am?.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        }.getOrDefault(false)
        if (!alreadyLocked) {
            runCatching { activity.startLockTask() }
        }
    }

    fun turnOn(context: Context): Boolean {
        setEnabled(context, true)
        applyPolicies(context)
        if (context is Activity) {
            enter(context)
        }
        return isDeviceOwner(context)
    }

    fun turnOff(context: Context) {
        setEnabled(context, false)
        if (context is Activity) {
            runCatching { context.stopLockTask() }
        }
        applyPolicies(context)
    }

    fun removeOwner(context: Context): Boolean {
        if (!isDeviceOwner(context)) return false
        turnOff(context)
        val manager = dpm(context) ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            manager.clearDeviceOwnerApp(context.applicationContext.packageName)
            true
        }.getOrDefault(false)
    }

    fun openSystemSettings(context: Context) {
        if (context is Activity) {
            runCatching { context.stopLockTask() }
        }
        runCatching {
            val intent = Intent(Settings.ACTION_SETTINGS).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }
    }
}
