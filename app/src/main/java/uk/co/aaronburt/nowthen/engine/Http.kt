package uk.co.aaronburt.nowthen.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import uk.co.aaronburt.nowthen.model.Action
import uk.co.aaronburt.nowthen.model.BodyType
import uk.co.aaronburt.nowthen.model.Header
import uk.co.aaronburt.nowthen.model.StepResult
import uk.co.aaronburt.nowthen.model.hostOf
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A webhook with every value filled in, ready to send now or again later. */
@Serializable
data class Call(val method: String, val url: String, val headers: List<Header>, val type: String, val body: String)

/** [retry] says whether sending it again might work. */
data class Sent(val step: StepResult, val retry: Boolean)

fun Action.Webhook.prepare(values: Map<String, String>): Call {
    val escape: (String) -> String = when (bodyType) {
        BodyType.JSON -> ::jsonEscape
        BodyType.FORM -> ::urlEscape
        BodyType.TEXT -> { it -> it }
    }
    return Call(
        method = method,
        url = fillUrl(url.trim(), values),
        headers = headers.filter { it.name.isNotBlank() }.map { h ->
            Header(h.name.trim(), fill(h.value, values).filter { it >= ' ' && it != '\u007f' })
        },
        type = headers.find { it.name.trim().equals("Content-Type", ignoreCase = true) }?.value ?: when (bodyType) {
            BodyType.JSON -> "application/json"
            BodyType.FORM -> "application/x-www-form-urlencoded"
            BodyType.TEXT -> "text/plain; charset=utf-8"
        },
        body = if (method == "GET") "" else fill(body, values, escape),
    )
}

object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            // A redirect could carry a token to another server, so it's reported instead of followed.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun send(call: Call): Sent = withContext(Dispatchers.IO) {
        val name = "${call.method} ${hostOf(call.url)}"
        val sent = call.body.ifEmpty { null }
        val request = try {
            val body = if (call.method == "GET") null else call.body.encodeToByteArray().toRequestBody(call.type.toMediaTypeOrNull())
            Request.Builder().url(call.url).method(call.method, body).apply {
                call.headers.forEach { if (!it.name.equals("Content-Type", ignoreCase = true)) header(it.name, it.value) }
            }.build()
        } catch (e: IllegalArgumentException) {
            // The exception's own text can quote a header's value, so it isn't shown.
            return@withContext Sent(StepResult("$name: the address or a header isn’t valid", false, sent), false)
        }
        try {
            client.newCall(request).execute().use { r ->
                val reply = r.body?.source()?.let { s ->
                    s.request(MAX_REPLY)
                    s.buffer.clone().readByteString(minOf(s.buffer.size, MAX_REPLY)).utf8()
                }?.ifBlank { null }
                val words = when {
                    r.code == 401 || r.code == 403 -> "${r.code} ${r.message}. Check the token in this rule"
                    r.code in 300..399 -> "${r.code} redirect to ${hostOf(r.header("Location").orEmpty())}. Use the final address"
                    else -> "${r.code} ${r.message}".trim()
                }
                Sent(StepResult("$name: $words", r.isSuccessful, sent, reply), !r.isSuccessful && worthRetrying(r.code))
            }
        } catch (e: IOException) {
            Sent(StepResult("$name: couldn’t connect", false, sent, e.message), true)
        }
    }

    private const val MAX_REPLY = 2000L
}
