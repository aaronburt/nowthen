package uk.co.aaronburt.nowthen

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.work.Configuration
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule as JRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.co.aaronburt.nowthen.data.Backups
import uk.co.aaronburt.nowthen.model.*
import uk.co.aaronburt.nowthen.sources.WatchService
import uk.co.aaronburt.nowthen.ui.MainActivity
import java.io.File

/** The manifest starts WorkManager on a phone. Robolectric doesn't, so do it here. */
class TestApp : App() {
    override fun onCreate() {
        if (!WorkManager.isInitialized()) WorkManager.initialize(this, Configuration.Builder().build())
        super.onCreate()
    }
}

/** The real app, from launch to a saved rule, on the oldest and newest Android it supports. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [31, 36], qualifiers = "w390dp-h2000dp-xhdpi")
class StartTest {
    @get:JRule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun `opens, saves a starter and shows it`() {
        compose.onNodeWithText("Turned face down").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        val app = compose.activity.app
        assertEquals(Trigger.Flip(), app.store.rules.value.single().trigger)
        compose.onNodeWithText("History").performClick()
        compose.onNodeWithText("Setup").performClick()
        compose.onNodeWithText("What your rules need").assertExists()
    }

    @Test fun `the watching service starts with every kind of trigger`() {
        val app = compose.activity.app
        listOf(
            Trigger.Shake(), Trigger.Flip(), Trigger.Battery(), Trigger.Wifi(), Trigger.Light(),
        ).forEachIndexed { i, t -> app.store.save(Rule("$i", trigger = t, actions = listOf(Action.Notify("x")))) }
        // Android grants this one to the app itself when it's installed.
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val service = Robolectric.buildService(WatchService::class.java, Intent()).create().startCommand(0, 1)
        service.destroy()
    }

    @Test fun `a backup file restores`() = runBlocking {
        val app = compose.activity.app
        val file = File(app.cacheDir, "b.json")
        val rule = Rule("r", "Restored", actions = listOf(Action.Notify("x")))
        file.writeText(Backups.encode(listOf(rule), withSecrets = false))
        assertEquals(1 to 0, app.backups.restore(Uri.fromFile(file)).getOrThrow())
        assertEquals("Restored", app.store.rule("r")!!.name)
        file.writeBytes(ByteArray(5_000_001))
        assertTrue(app.backups.restore(Uri.fromFile(file)).isFailure)
    }
}
