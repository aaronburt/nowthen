package uk.co.aaronburt.nowthen.data

import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import uk.co.aaronburt.nowthen.model.Rule
import uk.co.aaronburt.nowthen.model.Run
import uk.co.aaronburt.nowthen.model.Settings
import java.io.File

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "type"
}

/** Rules, history and settings, each kept as a JSON file in the app's private storage. */
class Store(private val dir: File) {
    private val rulesFile = File(dir, "rules.json")
    private val runsFile = File(dir, "history.json")
    private val settingsFile = File(dir, "settings.json")

    private val _rules = MutableStateFlow(read(rulesFile, ListSerializer(Rule.serializer()), emptyList()))
    private val _runs = MutableStateFlow(read(runsFile, ListSerializer(Run.serializer()), emptyList()))
    private val _settings = MutableStateFlow(read(settingsFile, Settings.serializer(), Settings()))

    val rules: StateFlow<List<Rule>> = _rules.asStateFlow()
    val runs: StateFlow<List<Run>> = _runs.asStateFlow()
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    fun rule(id: String): Rule? = _rules.value.find { it.id == id }

    @Synchronized
    fun save(rule: Rule) = setRules(
        if (rule(rule.id) == null) _rules.value + rule else _rules.value.map { if (it.id == rule.id) rule else it },
    )

    @Synchronized
    fun delete(id: String) = setRules(_rules.value.filter { it.id != id })

    /** Adds rules from a backup. One that shares an id with a rule here replaces it. */
    @Synchronized
    fun restore(from: List<Rule>) {
        val ids = from.map { it.id }.toSet()
        setRules(_rules.value.filter { it.id !in ids } + from)
    }

    private fun setRules(rules: List<Rule>) {
        write(rulesFile, ListSerializer(Rule.serializer()), rules)
        _rules.value = rules
    }

    /** Adds a run, or updates the one with the same id. */
    @Synchronized
    fun log(run: Run) {
        val old = _runs.value
        val next = when {
            old.any { it.id == run.id } -> old.map { if (it.id == run.id) run else it }
            // A rule that keeps being held back would otherwise push everything else out.
            run.status == Run.Status.SKIPPED && old.firstOrNull()?.let { it.ruleId == run.ruleId && it.status == run.status } == true ->
                listOf(run) + old.drop(1)
            else -> listOf(run) + old
        }.take(MAX_RUNS)
        write(runsFile, ListSerializer(Run.serializer()), next)
        _runs.value = next
    }

    @Synchronized
    fun update(change: (Settings) -> Settings) {
        val next = change(_settings.value)
        write(settingsFile, Settings.serializer(), next)
        _settings.value = next
    }

    private fun <T> read(file: File, type: KSerializer<T>, fallback: T): T {
        if (!file.exists()) return fallback
        return runCatching { AppJson.decodeFromString(type, AtomicFile(file).readFully().decodeToString()) }.getOrElse {
            // Keep what can't be read, so a bug never costs someone their rules.
            file.copyTo(File(dir, file.name + ".unreadable"), overwrite = true)
            fallback
        }
    }

    private fun <T> write(file: File, type: KSerializer<T>, value: T) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(AppJson.encodeToString(type, value).encodeToByteArray())
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    companion object {
        const val MAX_RUNS = 200
    }
}
