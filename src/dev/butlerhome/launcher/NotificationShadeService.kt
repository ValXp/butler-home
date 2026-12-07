package dev.butlerhome.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

/** Solely expands the notification shade on a Home swipe-down; reads no window content. */
internal class NotificationShadeService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    enum class Result {
        OPENED,
        UNAVAILABLE,
        LOCKED,
        FAILED
    }

    companion object {
        @Volatile
        private var instance: NotificationShadeService? = null

        fun isRunning(): Boolean = instance != null

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, NotificationShadeService::class.java)
            val manager = context.getSystemService(AccessibilityManager::class.java)
            val enabled = manager?.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            )
            if (enabled != null) {
                for (info in enabled) {
                    val service = info.resolveInfo?.serviceInfo ?: continue
                    if (
                        service.packageName == expected.packageName &&
                        service.name == expected.className
                    ) {
                        return true
                    }
                }
            }
            val accessibilityOn = Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            ) == 1
            if (!accessibilityOn) return false
            val setting = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val flattened = expected.flattenToString()
            val shortFlattened = expected.flattenToShortString()
            return setting.split(':').any {
                it.equals(flattened, ignoreCase = true) ||
                    it.equals(shortFlattened, ignoreCase = true)
            }
        }

        fun openNotifications(context: Context): Result {
            val service = instance ?: return Result.UNAVAILABLE
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            if (keyguard != null && keyguard.isKeyguardLocked) return Result.LOCKED
            return try {
                if (service.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)) {
                    Result.OPENED
                } else {
                    Result.FAILED
                }
            } catch (e: RuntimeException) {
                Result.FAILED
            }
        }
    }
}
