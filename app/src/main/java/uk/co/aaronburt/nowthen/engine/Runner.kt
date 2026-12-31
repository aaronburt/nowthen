package uk.co.aaronburt.nowthen.engine

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import uk.co.aaronburt.nowthen.App
import uk.co.aaronburt.nowthen.R
import uk.co.aaronburt.nowthen.app
import uk.co.aaronburt.nowthen.data.AppJson
import uk.co.aaronburt.nowthen.data.Store
import uk.co.aaronburt.nowthen.model.Action
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Run
import uk.co.aaronburt.nowthen.model.StepResult
import uk.co.aaronburt.nowthen.model.Stream
import uk.co.aaronburt.nowthen.model.describe
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/** Runs a rule's actions in order and writes down what happened. */
class Runner(private val context: Context, private val store: Store, private val phone: Phone) {
    private val lastRun = ConcurrentHashMap<String, Long>()
    private val notificationId = AtomicInteger(1000)

    /**
     * Called when a rule's trigger fires. [extra] adds values for `{{name}}`. Nothing in it can
     * choose the actions: those only ever come from the saved rule.
     */
    suspend fun fire(rule: Rule, reason: String, extra: Map<String, String> = emptyMap()) {
        val now = SystemClock.elapsedRealtime()
        // One step, so two messages arriving together can't both get past the wait.
        var tooSoon = false
        lastRun.compute(rule.id) { _, last ->
            tooSoon = last != null && now - last < rule.waitSeconds * 1000L
            if (tooSoon) last else now
        }
        if (tooSoon) return
        val blocker = rule.conditions.blocker(phone.state())
        if (blocker != null) {
            lastRun.remove(rule.id)
            store.log(run(rule, reason, Run.Status.SKIPPED, listOf(StepResult("Didn’t run. Needs: $blocker"))))
            return
        }
        perform(rule, reason, extra)
    }

    /** Runs the actions now, whatever the trigger, wait or conditions say. */
    suspend fun test(rule: Rule): Run = perform(rule, "Test: ${rule.trigger.describe()}", emptyMap())

    fun skip(rule: Rule, reason: String, why: String) =
        store.log(run(rule, reason, Run.Status.SKIPPED, listOf(StepResult(why))))

    private fun run(rule: Rule, reason: String, status: Run.Status, steps: List<StepResult>) = Run(
        ruleId = rule.id, ruleName = rule.name.ifBlank { rule.trigger.describe() },
        at = System.currentTimeMillis(), reason = reason, status = status, steps = steps,
    )

    private suspend fun perform(rule: Rule, reason: String, extra: Map<String, String>): Run {
        val lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NowThen:run")
        lock.acquire(TimeUnit.MINUTES.toMillis(5))
        try {
            val texts = rule.actions.flatMap { a ->
                when (a) {
                    is Action.Webhook -> listOf(a.url, a.body) + a.headers.map { it.value }
                    is Action.Notify -> listOf(a.text)
                    else -> emptyList()
                }
            }
            val values = phone.values(namesIn(*texts.toTypedArray())) +
                mapOf("rule" to rule.name, "trigger" to rule.trigger.describe()) + extra
            val draft = run(rule, reason, Run.Status.OK, emptyList())
            var retrying = false
            val steps = rule.actions.mapIndexed { i, action ->
                try {
                    if (action is Action.Webhook) {
                        val call = action.prepare(values)
                        val result = Http.send(call)
                        if (result.retry) {
                            retrying = true
                            Retry.enqueue(context, draft.id, i, 1, call)
                            result.step.copy(text = result.step.text + ". Trying again, 1 of $MAX_RETRIES")
                        } else result.step
                    } else act(rule, action, values)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    StepResult("${action.describe()}: ${e.message ?: "didn’t work"}", ok = false)
                }
            }
            val done = draft.copy(
                steps = steps,
                status = when {
                    retrying -> Run.Status.RETRYING
                    steps.all { it.ok } -> Run.Status.OK
                    else -> Run.Status.FAILED
                },
            )
            store.log(done)
            return done
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private fun act(rule: Rule, action: Action, values: Map<String, String>): StepResult = when (action) {
        is Action.Webhook -> error("Webhooks are sent by Http")
        is Action.Notify -> {
            val text = fill(action.text, values).ifBlank { rule.name }
            if (notify(rule.name.ifBlank { "NowThen" }, text)) StepResult("Notification shown")
            else StepResult("Notifications aren’t allowed. Turn them on in Setup", false)
        }
        is Action.OpenApp -> openApp(action)
        is Action.Volume -> {
            val audio = context.getSystemService(AudioManager::class.java)
            val stream = when (action.stream) {
                Stream.RING -> AudioManager.STREAM_RING
                Stream.MEDIA -> AudioManager.STREAM_MUSIC
                Stream.ALARM -> AudioManager.STREAM_ALARM
            }
            val low = audio.getStreamMinVolume(stream)
            val high = audio.getStreamMaxVolume(stream)
            try {
                audio.setStreamVolume(stream, low + ((high - low) * action.percent / 100f).roundToInt(), 0)
                StepResult("${action.describe()}: done")
            } catch (e: SecurityException) {
                StepResult("Changing the volume now needs Do Not Disturb access. Allow it in Setup", false)
            }
        }
        is Action.Dnd -> {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!manager.isNotificationPolicyAccessGranted) StepResult("Do Not Disturb access isn’t allowed. Turn it on in Setup", false)
            else {
                manager.setInterruptionFilter(
                    if (action.on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL,
                )
                StepResult(if (action.on) "Do Not Disturb turned on" else "Do Not Disturb turned off")
            }
        }
        is Action.Sound -> {
            Sounds.play(context, action, rule.name.ifBlank { "NowThen" })
            StepResult("Sound played")
        }
    }

    private fun openApp(action: Action.OpenApp): StepResult {
        val intent = context.packageManager.getLaunchIntentForPackage(action.packageName)
            ?: return StepResult("${action.label} isn’t installed", false)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Settings.canDrawOverlays(context)) {
            context.startActivity(intent)
            return StepResult("Opened ${action.label}")
        }
        val tap = PendingIntent.getActivity(
            context, action.packageName.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return if (notify("Open ${action.label}", "Tap to open it", tap)) StepResult("Notification shown to open ${action.label}")
        else StepResult("Couldn’t open ${action.label}. Allow opening apps in Setup", false)
    }

    fun notify(title: String, text: String, tap: PendingIntent? = null, channel: String = App.CHANNEL_RULES): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        manager.notify(
            notificationId.incrementAndGet(),
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(context.getColor(R.color.navy))
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(tap ?: openNowThen(context))
                .setAutoCancel(true)
                .build(),
        )
        return true
    }
}

fun openNowThen(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, Intent(context, uk.co.aaronburt.nowthen.ui.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
)

/** Sends a failed webhook again. The filled-in call waits in a private file, since it can hold a token. */
class Retry(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val runId = inputData.getString("run") ?: return Result.failure()
        val step = inputData.getInt("step", 0)
        val attempt = inputData.getInt("attempt", 1)
        val app = applicationContext.app
        val file = file(applicationContext, runId, step)
        val run = app.store.runs.value.find { it.id == runId }
        val deleted = run == null || (app.store.rule(run.ruleId) == null)
        if (deleted || !file.exists()) {
            file.delete()
            return Result.success()
        }
        val call = AppJson.decodeFromString(Call.serializer(), file.readText())
        val sent = Http.send(call)
        val again = sent.retry && attempt < MAX_RETRIES
        val result = when {
            again -> sent.step.copy(text = "${sent.step.text}. Trying again, ${attempt + 1} of $MAX_RETRIES")
            sent.retry -> sent.step.copy(text = "${sent.step.text}. Gave up after $MAX_RETRIES more tries")
            else -> sent.step
        }
        if (again) enqueue(applicationContext, runId, step, attempt + 1, call) else file.delete()
        val latest = app.store.runs.value.find { it.id == runId } ?: return Result.success()
        val steps = latest.steps.mapIndexed { i, s -> if (i == step) result else s }
        val waiting = steps.indices.any { file(applicationContext, runId, it).exists() }
        app.store.log(
            latest.copy(
                steps = steps,
                status = if (waiting) Run.Status.RETRYING else if (steps.all { it.ok }) Run.Status.OK else Run.Status.FAILED,
            ),
        )
        if (!again && !result.ok) app.runner.notify("${latest.ruleName} couldn’t be sent", result.text, channel = App.CHANNEL_PROBLEMS)
        return Result.success()
    }

    companion object {
        private fun file(context: Context, runId: String, step: Int) = File(File(context.filesDir, "retries"), "$runId-$step.json")

        fun enqueue(context: Context, runId: String, step: Int, attempt: Int, call: Call) {
            file(context, runId, step).apply { parentFile?.mkdirs() }.writeText(AppJson.encodeToString(Call.serializer(), call))
            WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<Retry>()
                    .setInputData(workDataOf("run" to runId, "step" to step, "attempt" to attempt))
                    .setInitialDelay(retryDelaySeconds(attempt), TimeUnit.SECONDS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }
    }
}
