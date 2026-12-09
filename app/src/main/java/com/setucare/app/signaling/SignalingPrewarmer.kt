package com.setucare.app.signaling

import com.setucare.app.config.AppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class ServerWarmupState {
    IDLE,
    WAKING,
    READY,
    UNREACHABLE
}

/**
 * Lightweight, non-blocking HTTP `/health` pre-warmer so Render free-tier instances
 * wake up as soon as the user opens SetuCare rather than timing out on first connect.
 */
class SignalingPrewarmer(
    private val client: OkHttpClient = defaultClient
) {
    private val _state = MutableStateFlow(ServerWarmupState.IDLE)
    val state: StateFlow<ServerWarmupState> = _state.asStateFlow()

    private val inFlight = AtomicBoolean(false)

    suspend fun warmUp(healthUrl: String? = AppConfig.healthCheckUrl()) {
        if (healthUrl.isNullOrBlank()) return
        if (_state.value == ServerWarmupState.READY) return
        if (!inFlight.compareAndSet(false, true)) return

        _state.value = ServerWarmupState.WAKING
        try {
            val ok = withContext(Dispatchers.IO) {
                val request = Request.Builder().url(healthUrl).get().build()
                client.newCall(request).execute().use { response ->
                    response.isSuccessful
                }
            }
            _state.value = if (ok) ServerWarmupState.READY else ServerWarmupState.UNREACHABLE
        } catch (_: Exception) {
            _state.value = ServerWarmupState.UNREACHABLE
        } finally {
            inFlight.set(false)
        }
    }

    companion object {
        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(AppConfig.SIGNALING_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .build()
        }

        val shared: SignalingPrewarmer by lazy { SignalingPrewarmer() }
    }
}
