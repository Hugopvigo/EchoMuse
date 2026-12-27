package io.echomuse.app.kiosk

import android.app.admin.DeviceAdminReceiver

/**
 * Device admin receiver used when EchoMuse is provisioned as Device Owner
 * (`adb shell dpm set-device-owner io.echomuse.app/.kiosk.KioskAdminReceiver`).
 */
class KioskAdminReceiver : DeviceAdminReceiver()
