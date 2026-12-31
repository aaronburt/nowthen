package uk.co.aaronburt.nowthen.sources

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import uk.co.aaronburt.nowthen.engine.Http
import uk.co.aaronburt.nowthen.engine.NTFY_MAX_AGE_SECONDS
import uk.co.aaronburt.nowthen.engine.parseNtfy
import uk.co.aaronburt.nowthen.model.Auth
import uk.co.aaronburt.nowthen.model.Match
import uk.co.aaronburt.nowthen.model.Trigger
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

val Trigger.needsConnection get() = this is Trigger.Ntfy || this is Trigger.Mqtt || this is Trigger.Socket

/** The part of a trigger that makes a connection. Rules that differ only in what they look for share one. */
fun Trigger.connection(): Trigger = when (this) {
    is Trigger.Ntfy -> copy(match = Match(Match.Kind.ANY))
    is Trigger.Mqtt -> copy(match = Match(Match.Kind.ANY))
    is Trigger.Socket -> copy(match = Match(Match.Kind.ANY))
    else -> this
}

data class LinkState(val connected: Boolean, val since: Long, val problem: String = "")

/** A connection that stays open and comes back by itself. */
abstract class Link(private val key: Trigger, private val onMessage: (text: String, stale: Boolean) -> Unit) {
    private var job: Job? = null
    private val nudge = Channel<Unit>(Channel.CONFLATED)

    fun start(scope: CoroutineScope) {
        links += this
        job = scope.launch {
            var wait = FIRST_WAIT
            while (true) {
                val began = System.currentTimeMillis()
                var opened = false
                val problem = hold {
                    opened = true
                    report(LinkState(true, System.currentTimeMillis()))
                }
                report(LinkState(false, System.currentTimeMillis(), problem))
                // Only a connection that lasted counts as recovered, so a server that drops us at once isn't hammered.
                if (opened && System.currentTimeMillis() - began > 60_000) wait = FIRST_WAIT
                withTimeoutOrNull(wait) { nudge.receive() }
                wait = (wait * 2).coerceAtMost(LONGEST_WAIT)
            }
        }
    }

    fun stop() {
        links -= this
        job?.cancel()
        _states.update { it - key }
    }

    private fun report(state: LinkState) = _states.update { it + (key to state) }

    protected fun message(text: String, stale: Boolean = false) = onMessage(text, stale)

    /** Connects and stays until the connection ends. Returns why it ended, in words for the person. */
    protected abstract suspend fun hold(opened: () -> Unit): String

    companion object {
        private const val FIRST_WAIT = 2_000L
        private const val LONGEST_WAIT = 300_000L
        private val links = java.util.concurrent.CopyOnWriteArraySet<Link>()
        private val _states = MutableStateFlow<Map<Trigger, LinkState>>(emptyMap())
        val states: StateFlow<Map<Trigger, LinkState>> = _states.asStateFlow()

        fun nudgeAll() = links.forEach { it.nudge.trySend(Unit) }

        val client: OkHttpClient by lazy {
            Http.client.newBuilder()
                .callTimeout(0, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .pingInterval(60, TimeUnit.SECONDS)
                .build()
        }

        fun of(trigger: Trigger, onMessage: (String, Boolean) -> Unit): Link? = when (trigger) {
            is Trigger.Ntfy -> NtfyLink(trigger, onMessage)
            is Trigger.Mqtt -> MqttLink(trigger, onMessage)
            is Trigger.Socket -> SocketLink(trigger, onMessage)
            else -> null
        }
    }
}

/** Runs one WebSocket until it ends. */
private suspend fun webSocket(request: Request, opened: () -> Unit, heard: (String) -> Unit): String =
    suspendCancellableCoroutine { done ->
        val socket = Link.client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = opened()
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (done.isActive && text.length <= MAX_MESSAGE) heard(text)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (done.isActive) done.resume("The server closed the connection")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val why = when (response?.code) {
                    null -> "Couldn’t connect"
                    401, 403 -> "The server refused the sign-in"
                    else -> "The server answered ${response.code}"
                }
                if (done.isActive) done.resume(why)
            }
        })
        done.invokeOnCancellation { socket.cancel() }
    }

private const val MAX_MESSAGE = 64 * 1024

class SocketLink(private val t: Trigger.Socket, onMessage: (String, Boolean) -> Unit) : Link(t, onMessage) {
    override suspend fun hold(opened: () -> Unit): String {
        val request = runCatching {
            Request.Builder().url(t.url.trim()).apply {
                when (t.auth.kind) {
                    Auth.Kind.BEARER -> header("Authorization", "Bearer ${t.auth.secret.trim()}")
                    Auth.Kind.BASIC -> header("Authorization", Credentials.basic(t.auth.name, t.auth.secret, Charsets.UTF_8))
                    Auth.Kind.HEADER -> header(t.auth.name.trim(), t.auth.secret.trim())
                }
            }.build()
        }.getOrElse { return "The address or sign-in isn’t valid" }
        if (!request.isHttps) return "The address must start with wss://"
        return webSocket(request, opened) { message(it) }
    }
}

class NtfyLink(private val t: Trigger.Ntfy, onMessage: (String, Boolean) -> Unit) : Link(t, onMessage) {
    private var lastId: String? = null

    override suspend fun hold(opened: () -> Unit): String {
        val request = runCatching {
            // After a drop, ask for what was missed.
            val since = lastId?.let { "?since=$it" }.orEmpty()
            Request.Builder().url("${t.server.trim().trimEnd('/')}/${t.topic.trim()}/ws$since").apply {
                if (t.token.isNotBlank()) header("Authorization", "Bearer ${t.token.trim()}")
            }.build()
        }.getOrElse { return "The server address isn’t valid" }
        return webSocket(request, opened) { line ->
            parseNtfy(line)?.let {
                if (it.id.isNotEmpty()) lastId = it.id
                message(it.text, stale = System.currentTimeMillis() / 1000 - it.time > NTFY_MAX_AGE_SECONDS)
            }
        }
    }
}

class MqttLink(private val t: Trigger.Mqtt, onMessage: (String, Boolean) -> Unit) : Link(t, onMessage) {
    private val id = "nowthen-" + UUID.randomUUID().toString().take(12)

    override suspend fun hold(opened: () -> Unit): String {
        val uri = t.broker.trim().replaceFirst(Regex("^mqtts://", RegexOption.IGNORE_CASE), "ssl://")
            .replaceFirst(Regex("^mqtt://", RegexOption.IGNORE_CASE), "tcp://").let(::withPort)
        val client = runCatching { MqttAsyncClient(uri, id, MemoryPersistence()) }
            .getOrElse { return "The broker address isn’t valid" }
        try {
            return suspendCancellableCoroutine { done ->
                fun end(why: String) { if (done.isActive) done.resume(why) }
                client.setCallback(object : MqttCallback {
                    override fun connectionLost(cause: Throwable?) = end("The broker closed the connection")
                    override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
                    override fun messageArrived(topic: String, m: MqttMessage) {
                        // A retained message is an old one the broker hands to everyone who connects.
                        if (!m.isRetained && !m.isDuplicate && m.payload.size <= MAX_MESSAGE && done.isActive) {
                            message(m.payload.decodeToString())
                        }
                    }
                })
                val options = MqttConnectOptions().apply {
                    isCleanSession = true
                    keepAliveInterval = 60
                    connectionTimeout = 15
                    userName = t.user
                    password = t.password.toCharArray()
                }
                fun listener(problem: String, ok: () -> Unit) = object : IMqttActionListener {
                    override fun onSuccess(token: IMqttToken?) = ok()
                    override fun onFailure(token: IMqttToken?, e: Throwable?) {
                        val code = (e as? org.eclipse.paho.client.mqttv3.MqttException)?.reasonCode
                        end(if (code == 4 || code == 5) "The broker refused the sign-in" else problem)
                    }
                }
                try {
                    client.connect(options, null, listener("Couldn’t connect") {
                        runCatching { client.subscribe(t.topic.trim(), 1, null, listener("The broker refused the topic") { opened() }) }
                            .onFailure { end("The topic isn’t valid") }
                    })
                } catch (e: Exception) {
                    end("Couldn’t connect")
                }
            }
        } finally {
            runCatching { client.disconnectForcibly(0, 0, false) }
            runCatching { client.close(true) }
        }
    }

    private fun withPort(uri: String): String {
        val rest = uri.substringAfter("://").substringBefore('/')
        if (Regex(":\\d+$").containsMatchIn(rest)) return uri
        return when {
            uri.startsWith("tcp://") -> "tcp://$rest:1883"
            uri.startsWith("ssl://") -> "ssl://$rest:8883"
            else -> uri
        }
    }
}
