package com.barbieri.app.data

import com.barbieri.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

class BarbieriApiException(message: String) : Exception(message)

class BarbieriApiClient(
    private val preferences: LocalPreferences
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun generateTryOn(
        photoBase64: String,
        haircutId: String,
        beardId: String,
        modifiers: TryOnModifiers
    ): TryOnResponseDto = withContext(Dispatchers.IO) {
        val url = "${preferences.effectiveApiBaseUrl()}/api/v1/try-on"
        val payload = json.encodeToString(
            TryOnRequestDto(
                photoBase64 = photoBase64,
                haircutId = haircutId,
                beardId = beardId,
                modifiers = modifiers
            )
        )
        executePost(url, payload)
    }

    suspend fun refineTryOn(
        previousInteractionId: String?,
        instruction: String,
        fallbackImageBase64: String?
    ): RefineResponseDto = withContext(Dispatchers.IO) {
        val url = "${preferences.effectiveApiBaseUrl()}/api/v1/refine"
        val payload = json.encodeToString(
            RefineRequestDto(
                previousInteractionId = previousInteractionId?.takeIf { it.isNotBlank() },
                instruction = instruction,
                fallbackImageBase64 = fallbackImageBase64?.takeIf { it.isNotBlank() }
            )
        )
        executePost(url, payload)
    }

    private inline fun <reified T> executePost(url: String, jsonBody: String): T {
        if (url.contains("example.invalid")) {
            throw BarbieriApiException(
                "El servidor aún no está configurado. Puedes indicar la URL en Ajustes."
            )
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .addHeader("X-Barbieri-App-Key", BuildConfig.APP_CLIENT_TOKEN)
            .post(jsonBody.toRequestBody(jsonMediaType))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedMsg = runCatching {
                        json.decodeFromString<ApiErrorDto>(bodyText).message
                    }.getOrNull()
                    val fallbackMsg = when (response.code) {
                        401 -> "Acceso no autorizado al servicio de Barbieri."
                        413 -> "La foto es demasiado pesada. Intenta con otra imagen."
                        429 -> "Se alcanzó el límite temporal de pruebas. Espera unos minutos."
                        504 -> "La generación tardó demasiado. Intenta nuevamente."
                        else -> "No se pudo completar la prueba (código ${response.code})."
                    }
                    throw BarbieriApiException(parsedMsg?.takeIf { it.isNotBlank() } ?: fallbackMsg)
                }
                return json.decodeFromString<T>(bodyText)
            }
        } catch (e: BarbieriApiException) {
            throw e
        } catch (_: SocketTimeoutException) {
            throw BarbieriApiException(
                "El servidor tardó demasiado en responder. Verifica tu conexión e intenta de nuevo."
            )
        } catch (_: IOException) {
            throw BarbieriApiException(
                "Sin conexión con el servidor de Barbieri. Revisa tu internet e intenta nuevamente."
            )
        } catch (_: Exception) {
            throw BarbieriApiException(
                "No se pudo interpretar la respuesta del servidor."
            )
        }
    }
}
