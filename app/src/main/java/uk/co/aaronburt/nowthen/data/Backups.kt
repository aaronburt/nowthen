package uk.co.aaronburt.nowthen.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okio.buffer
import okio.source
import uk.co.aaronburt.nowthen.model.Action
import uk.co.aaronburt.nowthen.model.Backup
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Trigger
import uk.co.aaronburt.nowthen.model.problems

/**
 * Keeps one JSON file up to date. The person picks it with Android's own file picker, so it can
 * sit on the phone or in Google Drive without NowThen needing access to either.
 */
class Backups(private val context: Context, private val store: Store) {
    private val lock = Mutex()

    /** Writes the file again a moment after any rule changes. */
    @OptIn(FlowPreview::class)
    fun keepUpToDate(scope: CoroutineScope) = scope.launch {
        combine(store.rules, store.settings) { rules, s -> Triple(rules, s.backupUri, s.backupSecrets) }
            .distinctUntilChanged()
            .drop(1)
            .debounce(2000)
            .onEach { if (it.second != null) write() }
            .collect()
    }

    suspend fun choose(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        store.update { it.copy(backupUri = uri.toString(), backupName = nameOf(uri), backupAt = 0, backupError = "") }
        write()
    }

    fun stop() = store.update { it.copy(backupUri = null, backupName = "", backupAt = 0, backupError = "") }

    suspend fun write() = lock.withLock {
        withContext(Dispatchers.IO) {
            val settings = store.settings.value
            val uri = settings.backupUri ?: return@withContext
            val text = encode(store.rules.value, settings.backupSecrets)
            val error = runCatching {
                // "wt" replaces the old contents. Plain "w" can leave the end of a longer file behind.
                val out = context.contentResolver.openOutputStream(Uri.parse(uri), "wt") ?: error("The file can’t be opened")
                out.use { it.write(text.encodeToByteArray()) }
            }.exceptionOrNull()
            store.update {
                if (error == null) it.copy(backupAt = System.currentTimeMillis(), backupError = "")
                else it.copy(backupError = "Couldn’t write the file. Choose it again.")
            }
        }
    }

    /** Returns how many rules came back, and how many of those are off because something is missing. */
    suspend fun restore(uri: Uri): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val input = context.contentResolver.openInputStream(uri) ?: error("The file can’t be opened")
            val bytes = input.use { it.source().buffer().run { request(MAX_BYTES + 1L); buffer.readByteArray() } }
            require(bytes.size <= MAX_BYTES) { "That file is too big to be a NowThen backup" }
            val rules = decode(bytes.decodeToString(), store.rules.value)
            store.restore(rules)
            rules.size to rules.count { it.problems().isNotEmpty() }
        }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "Backup file"

    companion object {
        private const val MAX_BYTES = 5_000_000
        private val pretty = Json(AppJson) { prettyPrint = true }

        fun encode(rules: List<Rule>, withSecrets: Boolean): String =
            pretty.encodeToString(Backup.serializer(), Backup(rules = if (withSecrets) rules else rules.map { it.withoutSecrets() }))

        /** Rules from a backup. Secrets the file left out are taken from the same rule here, if there is one. */
        fun decode(text: String, current: List<Rule>): List<Rule> {
            val backup = runCatching { AppJson.decodeFromString(Backup.serializer(), text) }.getOrNull()
            require(backup != null && backup.app == "NowThen") { "That isn’t a NowThen backup" }
            require(backup.version <= 1) { "That backup is from a newer version of NowThen" }
            return backup.rules.map { rule ->
                val filled = current.find { it.id == rule.id }?.let { rule.withSecretsFrom(it) } ?: rule
                if (filled.problems().isEmpty() && !filled.lostHeader()) filled else filled.copy(on = false)
            }
        }
    }
}

private fun Rule.lostHeader() = actions.any { a -> a is Action.Webhook && a.headers.any { it.name.isNotBlank() && it.value.isEmpty() } }

fun Rule.withoutSecrets(): Rule = copy(
    trigger = when (val t = trigger) {
        is Trigger.Ntfy -> t.copy(token = "")
        is Trigger.Mqtt -> t.copy(password = "")
        is Trigger.Socket -> t.copy(auth = t.auth.copy(secret = ""))
        else -> t
    },
    actions = actions.map { a -> if (a is Action.Webhook) a.copy(headers = a.headers.map { it.copy(value = "") }) else a },
)

private fun Rule.withSecretsFrom(old: Rule): Rule = copy(
    trigger = trigger.let { t ->
        val o = old.trigger
        when {
            // Only for the same server, so an edited file can't send a token somewhere new.
            t is Trigger.Ntfy && o is Trigger.Ntfy && t.token.isEmpty() && t.server == o.server -> t.copy(token = o.token)
            t is Trigger.Mqtt && o is Trigger.Mqtt && t.password.isEmpty() && t.broker == o.broker -> t.copy(password = o.password)
            t is Trigger.Socket && o is Trigger.Socket && t.auth.secret.isEmpty() && t.url == o.url ->
                t.copy(auth = t.auth.copy(secret = o.auth.secret))
            else -> t
        }
    },
    actions = actions.mapIndexed { i, a ->
        val o = old.actions.getOrNull(i)
        if (a is Action.Webhook && o is Action.Webhook && a.url == o.url) {
            a.copy(headers = a.headers.map { h -> if (h.value.isEmpty()) o.headers.find { it.name == h.name } ?: h else h })
        } else a
    },
)
