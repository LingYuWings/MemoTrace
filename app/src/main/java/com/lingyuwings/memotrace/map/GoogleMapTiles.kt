package com.lingyuwings.memotrace.map

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val GOOGLE_CREATE_SESSION_URL = "https://tile.googleapis.com/v1/createSession"

internal data class GoogleTileSession(
    val apiKey: String,
    val sessionToken: String,
    val expiryEpochSeconds: Long,
    val language: MapLabelLanguage,
) {
    fun isValid(nowEpochSeconds: Long = System.currentTimeMillis() / 1000L): Boolean =
        sessionToken.isNotBlank() && nowEpochSeconds + 300L < expiryEpochSeconds

    fun tileUrl(z: Int, x: Int, y: Int): String =
        "https://tile.googleapis.com/v1/2dtiles/$z/$x/$y?session=$sessionToken&key=$apiKey"
}

internal sealed interface GoogleTileSessionState {
    data object Idle : GoogleTileSessionState
    data object Loading : GoogleTileSessionState
    data class Ready(val session: GoogleTileSession) : GoogleTileSessionState
    data class Failed(val httpCode: Int? = null) : GoogleTileSessionState
}

internal object GoogleTileSessionManager {
    private val cache = ConcurrentHashMap<Pair<String, MapLabelLanguage>, GoogleTileSession>()
    private val mutex = Mutex()

    suspend fun getOrCreateSession(
        apiKey: String,
        language: MapLabelLanguage,
    ): GoogleTileSessionState = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext GoogleTileSessionState.Failed()
        val cacheKey = key to language
        cache[cacheKey]?.takeIf { it.isValid() }?.let { return@withContext GoogleTileSessionState.Ready(it) }

        mutex.withLock {
            cache[cacheKey]?.takeIf { it.isValid() }?.let { return@withLock GoogleTileSessionState.Ready(it) }
            val result = requestSession(key, language)
            if (result is GoogleTileSessionState.Ready) {
                cache[cacheKey] = result.session
            }
            result
        }
    }

    private fun requestSession(key: String, language: MapLabelLanguage): GoogleTileSessionState {
        var connection: HttpURLConnection? = null
        return try {
            val payload = """{"mapType":"roadmap","language":"${language.tag}","region":"CN"}"""
            connection = (URL("$GOOGLE_CREATE_SESSION_URL?key=$key").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 12_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return GoogleTileSessionState.Failed(code)
            }
            val parsed = parseGoogleSessionResponse(key, body, language)
                ?: return GoogleTileSessionState.Failed(code)
            GoogleTileSessionState.Ready(parsed)
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (_: IOException) {
            GoogleTileSessionState.Failed()
        } catch (_: RuntimeException) {
            GoogleTileSessionState.Failed()
        } finally {
            connection?.disconnect()
        }
    }
}

internal fun parseGoogleSessionResponse(
    apiKey: String,
    json: String,
    language: MapLabelLanguage,
): GoogleTileSession? {
    val obj = parseJsonObject(json) ?: return null
    val token = obj.str("session")?.trim().orEmpty()
    if (token.isEmpty()) return null
    val rawExpiry = obj.str("expiry")?.trim().orEmpty()
    val expiryEpoch = rawExpiry.toLongOrNull()
        ?: (obj["expiry"] as? Number)?.toLong()
        ?: run {
            try {
                java.time.Instant.parse(rawExpiry).epochSecond
            } catch (_: Exception) {
                (System.currentTimeMillis() / 1000L) + 12 * 3600L
            }
        }
    return GoogleTileSession(
        apiKey = apiKey,
        sessionToken = token,
        expiryEpochSeconds = expiryEpoch,
        language = language,
    )
}
