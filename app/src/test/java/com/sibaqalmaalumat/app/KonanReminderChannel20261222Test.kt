package com.sibaqalmaalumat.app

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.domain.usecase.ReminderRules
import com.sibaqalmaalumat.app.work.ReminderWorker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationManager

/**
 * Konan defect at bc62a23af8 (v1.0.29): notificationsAllowed checked only
 * the POST_NOTIFICATIONS permission, so with the sibaq-reminders channel
 * blocked (or app notifications off) notify() was dropped silently yet
 * the reminded_<kind>_<today> marker was still written — the reminder
 * was lost for the whole day even if the user unblocked later.
 *
 * Fix: delivery requires permission + areNotificationsEnabled + channel
 * importance != NONE, and doWork bails out before any marker write.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanReminderChannel20261222Test {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun grantPermission() {
        Shadows.shadowOf(context as Application)
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun setChannelImportance(importance: Int) {
        // No delete first: deleting and recreating a channel restores
        // its previous (blocked) importance, on Android and in the
        // Robolectric shadow alike. Unblocking = importance raised.
        manager.createNotificationChannel(
            NotificationChannel(ReminderWorker.CHANNEL_ID, "تذكيرات", importance),
        )
    }

    @Test
    fun blockedChannelIsNotDeliverableDespitePermission() {
        grantPermission()
        setChannelImportance(NotificationManager.IMPORTANCE_NONE)
        assertFalse(ReminderWorker.notificationsAllowed(context))
    }

    @Test
    fun unblockingChannelSameDayMakesItDeliverableAgain() {
        grantPermission()
        setChannelImportance(NotificationManager.IMPORTANCE_NONE)
        assertFalse(ReminderWorker.notificationsAllowed(context))
        // Unblocking is a system-settings action by the user: the app
        // itself cannot raise a channel's importance via
        // createNotificationChannel (Android keeps the blocked level,
        // and so does the Robolectric shadow). Simulate the system
        // raising it by mutating the stored channel directly.
        val channel = manager.getNotificationChannel(ReminderWorker.CHANNEL_ID)
        val field = NotificationChannel::class.java.getDeclaredField("mImportance")
        field.isAccessible = true
        field.setInt(channel, NotificationManager.IMPORTANCE_DEFAULT)
        assertTrue(ReminderWorker.notificationsAllowed(context))
    }

    @Test
    fun appNotificationsOffIsNotDeliverableDespitePermissionAndChannel() {
        grantPermission()
        setChannelImportance(NotificationManager.IMPORTANCE_DEFAULT)
        val shadow = Shadows.shadowOf(manager) as ShadowNotificationManager
        shadow.setNotificationsEnabled(false)
        assertFalse(ReminderWorker.notificationsAllowed(context))
        shadow.setNotificationsEnabled(true)
        assertTrue(ReminderWorker.notificationsAllowed(context))
    }

    @Test
    fun missingChannelIsNotDeliverable() {
        grantPermission()
        manager.deleteNotificationChannel(ReminderWorker.CHANNEL_ID)
        assertFalse(ReminderWorker.notificationsAllowed(context))
        // doWork recreates the channel before the check.
        ReminderWorker.createChannel(context)
        assertTrue(ReminderWorker.notificationsAllowed(context))
    }

    @Test
    fun canDeliverRuleNeedsAllThree() {
        assertTrue(ReminderRules.canDeliverReminder(true, true, true))
        assertFalse(ReminderRules.canDeliverReminder(false, true, true))
        assertFalse(ReminderRules.canDeliverReminder(true, false, true))
        assertFalse(ReminderRules.canDeliverReminder(true, true, false))
    }
}
