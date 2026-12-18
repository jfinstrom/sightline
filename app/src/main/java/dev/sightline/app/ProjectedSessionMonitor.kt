package dev.sightline.app

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.xr.projected.ProjectedContext
import androidx.xr.projected.experimental.ExperimentalProjectedApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.concurrent.atomic.AtomicLong

sealed interface ProjectedSessionState {
	data object WaitingForGlasses : ProjectedSessionState

	data object Reconnecting : ProjectedSessionState

	data class Connected(
		val projectedContext: Context,
		val sessionId: Long,
	) : ProjectedSessionState

	data class Error(
		val message: String,
		val cause: Throwable? = null,
	) : ProjectedSessionState
}

@RequiresApi(Build.VERSION_CODES.BAKLAVA)
@OptIn(ExperimentalProjectedApi::class)
class ProjectedSessionMonitor(
	activityContext: Context,
) {
	// Derive an explicit host context from the phone Activity; never use applicationContext, which can resolve to a projected device context.
	val hostDeviceContext: Context = ProjectedContext.createHostDeviceContext(activityContext)

	private val _sessionState = MutableStateFlow<ProjectedSessionState>(ProjectedSessionState.WaitingForGlasses)
	val sessionState: StateFlow<ProjectedSessionState> = _sessionState.asStateFlow()

	private val sessionCounter = AtomicLong(0L)
	private var hasConnectedOnce: Boolean = false

	suspend fun monitor(onSessionEnded: () -> Unit) {
		coroutineScope {
			try {
				ProjectedContext.isProjectedDeviceConnected(hostDeviceContext, coroutineContext)
					.distinctUntilChanged()
					.collectLatest { isConnected ->
						if (isConnected) {
							if (hasConnectedOnce) {
								_sessionState.value = ProjectedSessionState.Reconnecting
							}

							// Only create a projected context while actively connected; contexts from prior connections become stale after disconnect.
							val projectedContext = runCatching {
								ProjectedContext.createProjectedDeviceContext(hostDeviceContext)
							}.getOrElse { error ->
								onSessionEnded()
								_sessionState.value = ProjectedSessionState.Error(
									message = error.localizedMessage ?: "Failed to create projected device context.",
									cause = error,
								)
								return@collectLatest
							}

							hasConnectedOnce = true
							val sessionId = sessionCounter.incrementAndGet()
							_sessionState.value = ProjectedSessionState.Connected(
								projectedContext = projectedContext,
								sessionId = sessionId,
							)

							try {
								awaitCancellation()
							} finally {
								// Immediately unbind and release glasses hardware when collectLatest cancels on disconnect or lifecycle stop.
								onSessionEnded()
							}
						} else {
							onSessionEnded()
							if (hasConnectedOnce) {
								_sessionState.value = ProjectedSessionState.Reconnecting
								delay(RECONNECT_GRACE_MS)
							}
							_sessionState.value = ProjectedSessionState.WaitingForGlasses
						}
					}
			} catch (cancelled: CancellationException) {
				throw cancelled
			} catch (error: Throwable) {
				onSessionEnded()
				_sessionState.value = ProjectedSessionState.Error(
					message = error.localizedMessage ?: "Projected device monitoring failed.",
					cause = error,
				)
			}
		}
	}

	private companion object {
		const val RECONNECT_GRACE_MS = 10_000L
	}
}
