package io.github.m51hero.covenant

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the installed Android app and platform APIs on an emulator or test device. */
@RunWith(AndroidJUnit4::class)
class GuardianRuntimeTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val prefs get() = context.getSharedPreferences(MainActivity.STATE_PREFS, Context.MODE_PRIVATE)
    private val displayPrefs get() = context.getSharedPreferences(MainActivity.DISPLAY_PREFS, Context.MODE_PRIVATE)
    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    @Before
    fun prepareAppState() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        stopServiceAndReset()
        assertTrue(displayPrefs.edit().clear().commit())
    }

    @After
    fun cleanUpAppState() {
        stopServiceAndReset()
        assertTrue(displayPrefs.edit().clear().commit())
    }

    @Test
    fun mainActivityLaunchesWithAnAttachedContext() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertTrue(activity.window.decorView.isAttachedToWindow)
                assertEquals(Lifecycle.State.RESUMED, activity.lifecycle.currentState)
                assertNotNull(activity.getSystemService(NotificationManager::class.java))
            }
            compose.onNodeWithText("العهد").assertIsDisplayed()
            compose.onNodeWithText("آخر نبضة: لم تصل نبضة بعد").assertIsDisplayed()
        }
    }

    @Test
    fun mainActivityRecreatesAndLoadsPersistedHeartbeat() {
        val heartbeat = System.currentTimeMillis()
        val heartbeatText = "آخر نبضة: " + DateFormat.getDateTimeInstance().format(Date(heartbeat))
        assertTrue(prefs.edit().putLong(MainActivity.KEY_HEARTBEAT, heartbeat).commit())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.onNodeWithText(heartbeatText).assertIsDisplayed()
            scenario.recreate()
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertEquals(Lifecycle.State.RESUMED, activity.lifecycle.currentState)
                assertEquals(heartbeat, prefs.getLong(MainActivity.KEY_HEARTBEAT, 0L))
            }
            compose.onNodeWithText(heartbeatText).assertIsDisplayed()
        }
    }

    @Test
    fun tabsAndDisplayPreferencesSurviveRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.onNodeWithTag("tab_guard").assertIsSelected()
            compose.onNodeWithTag("tab_plan").performClick().assertIsSelected()
            compose.onNodeWithText("خطة اليوم").assertIsDisplayed()
            compose.onNodeWithTag("tab_history").performClick().assertIsSelected()
            compose.onNodeWithText("أحداث الحراسة").assertIsDisplayed()
            compose.onNodeWithTag("tab_settings").performClick().assertIsSelected()
            compose.onNodeWithText("English").performScrollTo().performClick()
            compose.onNodeWithText("Dark").performScrollTo().performClick().assertIsSelected()
            scenario.recreate()
            compose.onNodeWithTag("tab_settings").assertIsSelected()
            compose.onNodeWithText("English").assertIsSelected()
            compose.onNodeWithText("Dark").performScrollTo().assertIsSelected()
            compose.onNodeWithTag("tab_guard").performClick()
            compose.onNodeWithText("The Covenant").assertIsDisplayed()
            assertEquals("ENGLISH", displayPrefs.getString("language", null))
            assertEquals("DARK", displayPrefs.getString("appearance", null))
        }
    }

    @Test
    fun cancelledPermissionResultDoesNotStartGuardian() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.onRequestPermissionsResult(
                    1001,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    intArrayOf(),
                )
                assertFalse(prefs.getBoolean(MainActivity.KEY_MONITOR_ENABLED, false))
                assertFalse(prefs.getBoolean(MainActivity.KEY_SERVICE_RUNNING, false))
                assertTrue(events().any { it.endsWith("notification_permission_denied_or_cancelled") })
            }
        }
    }

    @Test
    fun cancelledCameraPermissionDoesNotActivateVisiblePreview() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.onRequestPermissionsResult(
                    1002,
                    arrayOf(Manifest.permission.CAMERA),
                    intArrayOf(),
                )
                assertTrue(events().any { it.endsWith("camera_permission_denied_or_cancelled") })
            }
            compose.onNodeWithText("تشغيل الكاميرا المرئية").assertIsDisplayed()
            assertTrue(compose.onAllNodesWithText("إيقاف الكاميرا المرئية").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun guardianButtonsStartAndIntentionallyStopTheForegroundService() {
        if (Build.VERSION.SDK_INT >= 33) {
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS))
        }
        assertTrue("App notifications are disabled before starting the guardian", notifications.areNotificationsEnabled())

        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText("بدء الحراسة").performScrollTo().performClick()
            awaitCondition(
                "Guardian did not produce a fresh heartbeat, running state, and service notification",
                condition = {
                    val heartbeat = prefs.getLong(MainActivity.KEY_HEARTBEAT, 0L)
                    prefs.getBoolean(MainActivity.KEY_MONITOR_ENABLED, false) &&
                        prefs.getBoolean(MainActivity.KEY_SERVICE_RUNNING, false) &&
                        heartbeat > 0L &&
                        System.currentTimeMillis() - heartbeat < MainActivity.STALE_AFTER_MS &&
                        events().any { it == "service_started" } &&
                        notifications.activeNotifications.any { it.id == SERVICE_NOTIFICATION_ID }
                },
                failureDetails = {
                    val heartbeat = prefs.getLong(MainActivity.KEY_HEARTBEAT, 0L)
                    "monitor=" + prefs.getBoolean(MainActivity.KEY_MONITOR_ENABLED, false) +
                        ", running=" + prefs.getBoolean(MainActivity.KEY_SERVICE_RUNNING, false) +
                        ", heartbeat=" + heartbeat +
                        ", heartbeatAgeMs=" + (if (heartbeat > 0L) System.currentTimeMillis() - heartbeat else "unknown") +
                        ", serviceStarted=" + events().any { it == "service_started" } +
                        ", events=" + events().joinToString("|") +
                        ", postNotificationsPermission=" + (if (Build.VERSION.SDK_INT >= 33) {
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            "not-applicable"
                        }) +
                        ", notificationsEnabled=" + notifications.areNotificationsEnabled() +
                        ", serviceChannelExists=" + runCatching { notifications.getNotificationChannel("covenant_service") != null }.getOrDefault(false) +
                        ", serviceChannelImportance=" + runCatching { notifications.getNotificationChannel("covenant_service")?.importance }.getOrNull() +
                        ", activeNotifications=" + runCatching {
                            notifications.activeNotifications.map { notification ->
                                notification.id.toString() + "/" + notification.tag + "/" + notification.notification.channelId
                            }
                        }.getOrElse { error -> listOf("error:" + error.javaClass.simpleName) }
                },
            )

            compose.onNodeWithText("إيقاف الحراسة").performScrollTo().performClick()
            awaitCondition("Guardian did not stop and disable heartbeat monitoring", condition = {
                !prefs.getBoolean(MainActivity.KEY_MONITOR_ENABLED, true) &&
                    !prefs.getBoolean(MainActivity.KEY_SERVICE_RUNNING, true) &&
                    notifications.activeNotifications.none { it.id == SERVICE_NOTIFICATION_ID }
            })
            assertTrue(events().any { it.endsWith("service_stop_requested") })
            assertFalse(HeartbeatMonitorWorker.checkForStaleHeartbeat(context))
        }
    }

    @Test
    fun heartbeatNotificationStopsWithoutStartingCameraOrLeavingMonitoringEnabled() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText("بدء الحراسة").performScrollTo().performClick()
            awaitCondition("Missing guard stop action", condition = {
                notifications.activeNotifications.any { it.id == SERVICE_NOTIFICATION_ID && !it.notification.actions.isNullOrEmpty() }
            })
            assertEquals(CameraGuardState.OFF, HeartbeatService.cameraState.value)
            val notification = notifications.activeNotifications.single { it.id == SERVICE_NOTIFICATION_ID }.notification
            notification.actions.single().actionIntent.send()
            awaitCondition("Notification stop did not shut down the service", condition = {
                !prefs.getBoolean(MainActivity.KEY_SERVICE_RUNNING, true) &&
                    !prefs.getBoolean(MainActivity.KEY_MONITOR_ENABLED, true) &&
                    notifications.activeNotifications.none { it.id == SERVICE_NOTIFICATION_ID }
            })
            assertFalse(HeartbeatMonitorWorker.checkForStaleHeartbeat(context))
        }
    }

    @Test
    fun freshHeartbeatKeepsGuardianRunningWithoutAStaleAlert() {
        assertTrue(prefs.edit().putBoolean(MainActivity.KEY_MONITOR_ENABLED, true).commit())
        HeartbeatMonitorWorker.recordHeartbeat(context)

        assertFalse(HeartbeatMonitorWorker.checkForStaleHeartbeat(context))
        assertTrue(prefs.getBoolean(MainActivity.KEY_SERVICE_RUNNING, false))
        assertEquals(-1L, prefs.getLong(MainActivity.KEY_STALE_NOTIFIED, 0L))
        assertFalse(events().contains("stale_heartbeat_detected"))
        assertFalse(notifications.activeNotifications.any { it.id == STALE_NOTIFICATION_ID })
    }

    @Test
    fun staleHeartbeatMarksGuardianStoppedAndPostsAnAlert() {
        val heartbeat = seedStaleHeartbeat()

        assertTrue(HeartbeatMonitorWorker.checkForStaleHeartbeat(context))
        assertFalse(prefs.getBoolean(MainActivity.KEY_SERVICE_RUNNING, true))
        assertEquals(heartbeat, prefs.getLong(MainActivity.KEY_STALE_NOTIFIED, -1L))
        assertEquals(1, events().count { it == "stale_heartbeat_detected" })
        awaitStaleNotification()
    }

    @Test
    fun repeatedStaleChecksAreIdempotentForTheSameHeartbeat() {
        val heartbeat = seedStaleHeartbeat()
        assertTrue(HeartbeatMonitorWorker.checkForStaleHeartbeat(context))
        awaitStaleNotification()

        // Dismissing the alert must not cause every monitor pass to post it again.
        notifications.cancel(STALE_NOTIFICATION_ID)
        awaitNotificationPresence(expected = false)
        repeat(3) { assertTrue(HeartbeatMonitorWorker.checkForStaleHeartbeat(context)) }

        assertEquals(heartbeat, prefs.getLong(MainActivity.KEY_STALE_NOTIFIED, -1L))
        assertEquals(1, events().count { it == "stale_heartbeat_detected" })
        assertFalse(notifications.activeNotifications.any { it.id == STALE_NOTIFICATION_ID })
    }

    @Test
    fun disabledMonitorDoesNotReportAnIntentionallyStoppedService() {
        seedStaleHeartbeat()
        assertTrue(prefs.edit().putBoolean(MainActivity.KEY_MONITOR_ENABLED, false).commit())

        assertFalse(HeartbeatMonitorWorker.checkForStaleHeartbeat(context))
        assertTrue(events().isEmpty())
        assertFalse(notifications.activeNotifications.any { it.id == STALE_NOTIFICATION_ID })
    }

    private fun seedStaleHeartbeat(): Long {
        val heartbeat = System.currentTimeMillis() - MainActivity.STALE_AFTER_MS - 1_000L
        assertTrue(prefs.edit()
            .putBoolean(MainActivity.KEY_MONITOR_ENABLED, true)
            .putBoolean(MainActivity.KEY_SERVICE_RUNNING, true)
            .putLong(MainActivity.KEY_HEARTBEAT, heartbeat)
            .commit())
        return heartbeat
    }

    private fun events() = prefs.getString(MainActivity.KEY_EVENTS, "").orEmpty().lines().filter(String::isNotBlank)

    private fun awaitStaleNotification() = awaitNotificationPresence(expected = true)

    private fun awaitCondition(message: String, condition: () -> Boolean, failureDetails: () -> String = { "" }) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(25)
        }
        assertTrue(message + "; " + failureDetails(), condition())
    }

    private fun awaitNotificationPresence(expected: Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            if (notifications.activeNotifications.any { it.id == STALE_NOTIFICATION_ID } == expected) return
            Thread.sleep(25)
        }
        assertEquals("Unexpected stale-heartbeat notification visibility", expected,
            notifications.activeNotifications.any { it.id == STALE_NOTIFICATION_ID })
    }

    private fun stopServiceAndReset() {
        instrumentation.runOnMainSync { context.stopService(Intent(context, HeartbeatService::class.java)) }
        instrumentation.waitForIdleSync()
        WorkManager.getInstance(context).cancelUniqueWork(MainActivity.MONITOR_WORK).result.get(5, TimeUnit.SECONDS)
        notifications.cancelAll()
        awaitNotificationPresence(expected = false)
        assertTrue(prefs.edit().clear().commit())
    }

    companion object {
        private const val SERVICE_NOTIFICATION_ID = 10
        private const val STALE_NOTIFICATION_ID = 12
    }
}
