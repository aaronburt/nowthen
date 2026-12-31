package uk.co.aaronburt.nowthen.sources

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import uk.co.aaronburt.nowthen.app
import uk.co.aaronburt.nowthen.engine.matches
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.describe
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** The next time a rule is due, strictly after [now]. */
fun nextTime(minute: Int, days: Set<Int>, now: ZonedDateTime): ZonedDateTime? = (0L..7L)
    .map { now.toLocalDate().plusDays(it) }
    .filter { it.dayOfWeek.value in days }
    .map { it.at(minute, now.zone) }
    .firstOrNull { it.isAfter(now) }

private fun LocalDate.at(minute: Int, zone: ZoneId) = atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone)

object Scheduler {
    private const val HEALTH = "health"
    private const val NUDGE = "nudge"

    fun sync(context: Context, enabled: List<Rule>) {
        context.app.store.rules.value.forEach { setAlarm(context, it) }
        val work = WorkManager.getInstance(context)
        // Android's shortest repeat is 15 minutes, which is plenty for data that arrives in batches.
        if (enabled.any { it.trigger is Trigger.HeartNew || it.trigger is Trigger.StepTotal }) {
            work.enqueueUniquePeriodicWork(
                HEALTH, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<HealthWorker>(15, TimeUnit.MINUTES).build(),
            )
        } else work.cancelUniqueWork(HEALTH)
        if (enabled.none { it.trigger is Trigger.HeartNew }) context.app.health.forgetToken()
        if (enabled.any { it.trigger.needsConnection }) {
            work.enqueueUniquePeriodicWork(
                NUDGE, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<NudgeWorker>(15, TimeUnit.MINUTES).build(),
            )
        } else work.cancelUniqueWork(NUDGE)
    }

    fun setAlarm(context: Context, rule: Rule) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, AlarmReceiver::class.java).setData(Uri.parse("nowthen://rule/${rule.id}")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val next = if (!rule.on) null else when (val t = rule.trigger) {
            is Trigger.Time -> nextTime(t.minute, t.days, ZonedDateTime.now())
            is Trigger.HeartUsual -> nextTime(t.atMinute, (1..7).toSet(), ZonedDateTime.now())
            else -> null
        }
        if (next == null) {
            alarms.cancel(pending)
            return
        }
        val at = next.toInstant().toEpochMilli()
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val rule = intent.data?.lastPathSegment?.let(context.app.store::rule) ?: return
        Scheduler.setAlarm(context, rule)
        if (!rule.on) return
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<DueWorker>()
                .setInputData(workDataOf("rule" to rule.id))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build(),
        )
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = context.app.sync()
}

/** Runs a rule whose time has come. */
class DueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val rule = inputData.getString("rule")?.let(app.store::rule) ?: return Result.success()
        if (!rule.on) return Result.success()
        when (val t = rule.trigger) {
            is Trigger.Time -> app.runner.fire(rule, t.describe())
            is Trigger.HeartUsual -> checkHeart(rule, t)
            else -> Unit
        }
        return Result.success()
    }

    private suspend fun checkHeart(rule: Rule, t: Trigger.HeartUsual) {
        val app = applicationContext.app
        val result = runCatching { app.health.compare(t.days, t.atMinute) }
        if (result.isFailure) {
            app.runner.skip(rule, t.describe(), "Couldn’t read Health Connect. Check it in Setup")
            return
        }
        val c = result.getOrNull()
        if (c == null) {
            app.runner.skip(rule, t.describe(), "Not enough readings yet. It needs today and 3 earlier days")
            return
        }
        val words = "Average ${c.today} bpm, usually ${c.usual}"
        if (t.matches(c)) {
            app.runner.fire(rule, words, mapOf("heart_rate" to "${c.today}", "heart_rate_usual" to "${c.usual}"))
        } else app.runner.skip(rule, words, "Didn’t run. The difference is under ${t.bpm} bpm")
    }
}

class HealthWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val rules = app.store.rules.value.filter { it.on }
        val granted = runCatching { app.health.granted() }.getOrDefault(emptySet())
        val heart = rules.filter { it.trigger is Trigger.HeartNew }
        if (heart.isNotEmpty() && Health.HEART in granted) {
            runCatching { app.health.newHeartRate() }.getOrNull()?.let { r ->
                val values = mapOf("heart_rate" to "${r.average}", "heart_rate_count" to "${r.count}", "heart_rate_time" to "${r.latest}")
                heart.forEach { app.runner.fire(it, "${r.count} new readings, average ${r.average} bpm", values) }
            }
        }
        val steps = rules.filter { it.trigger is Trigger.StepTotal }
        if (steps.isNotEmpty() && Health.STEPS in granted) {
            runCatching { app.health.stepsToday() }.getOrNull()?.let { total ->
                steps.forEach {
                    if (total >= (it.trigger as Trigger.StepTotal).count && app.health.firstToday(it.id)) {
                        app.runner.fire(it, "$total steps today", mapOf("steps" to "$total"))
                    }
                }
            }
        }
        return Result.success()
    }
}

/** Wakes dropped connections, in case the phone slept through their own retry. */
class NudgeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.app.sync()
        Link.nudgeAll()
        return Result.success()
    }
}
