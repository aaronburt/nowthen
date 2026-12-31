package uk.co.aaronburt.nowthen.sources

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.time.TimeRangeFilter
import uk.co.aaronburt.nowthen.engine.HeartComparison
import uk.co.aaronburt.nowthen.engine.compareHeart
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Trigger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt

/** Reads heart rate and steps from Health Connect. Nothing is ever written to it. */
class Health(private val context: Context) {
    enum class Status { READY, NEEDS_INSTALL, UNAVAILABLE }

    data class NewReadings(val average: Int, val count: Int, val latest: Instant)

    private val saved get() = context.getSharedPreferences("health", Context.MODE_PRIVATE)
    private val client get() = HealthConnectClient.getOrCreate(context)

    fun status(): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Status.READY
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.NEEDS_INSTALL
        else -> Status.UNAVAILABLE
    }

    /** False where Health Connect is too old to let apps read while they're closed. */
    fun canReadInBackground(): Boolean = status() == Status.READY && client.features.getFeatureStatus(
        HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND,
    ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    fun permissionsFor(rules: List<Rule>): Set<String> = buildSet {
        rules.forEach {
            when (it.trigger) {
                is Trigger.HeartUsual, Trigger.HeartNew -> add(HEART)
                is Trigger.StepTotal -> add(STEPS)
                else -> Unit
            }
        }
        if (isNotEmpty() && canReadInBackground()) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
    }

    suspend fun granted(): Set<String> =
        if (status() == Status.READY) client.permissionController.getGrantedPermissions() else emptySet()

    /** Averages today up to [minute] against the same hours on each of the past [days] days. */
    suspend fun compare(days: Int, minute: Int): HeartComparison? {
        // At midnight the day to look at is the one that just ended.
        val today = if (minute == 0) LocalDate.now().minusDays(1) else LocalDate.now()
        val until = LocalTime.of(minute / 60, minute % 60)
        return compareHeart(average(today, until), (1..days).map { average(today.minusDays(it.toLong()), until) })
    }

    private suspend fun average(day: LocalDate, until: LocalTime): Double? {
        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant()
        // A rule set for midnight looks at the whole day before it.
        val end = if (until == LocalTime.MIDNIGHT) day.plusDays(1).atStartOfDay(zone).toInstant() else day.atTime(until).atZone(zone).toInstant()
        return client.aggregate(AggregateRequest(setOf(HeartRateRecord.BPM_AVG), TimeRangeFilter.between(start, end)))[HeartRateRecord.BPM_AVG]
            ?.toDouble()
    }

    suspend fun stepsToday(): Long {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant()
        val now = Instant.now()
        if (!start.isBefore(now)) return 0
        return client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(start, now)))[StepsRecord.COUNT_TOTAL] ?: 0
    }

    /**
     * Heart rate added since the last check. It follows Health Connect's list of changes, not the
     * clock, because a watch can hand over readings that are hours old.
     */
    suspend fun newHeartRate(): NewReadings? {
        var token = saved.getString(TOKEN, null)
        if (token == null) {
            restartToken()
            return null
        }
        val samples = mutableListOf<HeartRateRecord.Sample>()
        while (true) {
            val page = client.getChanges(token!!)
            if (page.changesTokenExpired) {
                restartToken()
                return null
            }
            page.changes.forEach { ((it as? UpsertionChange)?.record as? HeartRateRecord)?.let { r -> samples += r.samples } }
            token = page.nextChangesToken
            if (!page.hasMore) break
        }
        saved.edit().putString(TOKEN, token).apply()
        if (samples.isEmpty()) return null
        return NewReadings(samples.map { it.beatsPerMinute }.average().roundToInt(), samples.size, samples.maxOf { it.time })
    }

    private suspend fun restartToken() {
        val token = client.getChangesToken(ChangesTokenRequest(setOf(HeartRateRecord::class)))
        saved.edit().putString(TOKEN, token).apply()
    }

    fun forgetToken() = saved.edit().remove(TOKEN).apply()

    /** True the first time it's asked each day for a rule. */
    fun firstToday(ruleId: String): Boolean {
        val today = LocalDate.now().toString()
        if (saved.getString("done-$ruleId", null) == today) return false
        saved.edit().putString("done-$ruleId", today).apply()
        return true
    }

    companion object {
        private const val TOKEN = "heart-changes"
        val HEART = HealthPermission.getReadPermission(HeartRateRecord::class)
        val STEPS = HealthPermission.getReadPermission(StepsRecord::class)
    }
}
