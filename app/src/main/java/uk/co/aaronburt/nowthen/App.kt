package uk.co.aaronburt.nowthen

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import uk.co.aaronburt.nowthen.data.Backups
import uk.co.aaronburt.nowthen.data.Store
import uk.co.aaronburt.nowthen.engine.Phone
import uk.co.aaronburt.nowthen.engine.Runner
import uk.co.aaronburt.nowthen.sources.Health
import uk.co.aaronburt.nowthen.sources.Scheduler
import uk.co.aaronburt.nowthen.sources.WatchService

open class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store by lazy { Store(filesDir) }
    val phone by lazy { Phone(this) }
    val runner by lazy { Runner(this, store, phone) }
    val health by lazy { Health(this) }
    val backups by lazy { Backups(this, store) }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_WATCHING, "Watching", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while your rules need NowThen to keep running"
                },
                NotificationChannel(CHANNEL_RULES, "From your rules", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_PROBLEMS, "Problems", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When a webhook couldn’t be sent"
                },
            ),
        )
        scope.launch { store.rules.collect { sync() } }
        backups.keepUpToDate(scope)
    }

    /** Matches what's running in the background to what the rules need. */
    fun sync() {
        val rules = store.rules.value.filter { it.on }
        Scheduler.sync(this, rules)
        WatchService.sync(this, rules)
    }

    companion object {
        const val CHANNEL_WATCHING = "watching"
        const val CHANNEL_RULES = "rules"
        const val CHANNEL_PROBLEMS = "problems"
    }
}

val Context.app: App get() = applicationContext as App
