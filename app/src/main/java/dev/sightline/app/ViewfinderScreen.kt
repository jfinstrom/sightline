package dev.sightline.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.camera.core.Preview
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale
import kotlin.math.roundToInt

private const val PREFS_NAME = "sightline_prefs"
private const val KEY_SHUTTER_CHIME = "shutter_chime_enabled"

@RequiresApi(Build.VERSION_CODES.BAKLAVA)
@Composable
fun ViewfinderScreen(
	permissionResultTick: StateFlow<Int>,
	onRequestDevicePermissions: (Array<String>, Int) -> Unit,
	modifier: Modifier = Modifier,
) {
	val activityContext = LocalContext.current
	val lifecycleOwner = LocalLifecycleOwner.current
	val hapticFeedback = LocalHapticFeedback.current

	val sessionMonitor = remember(activityContext) {
		ProjectedSessionMonitor(activityContext)
	}
	val hostContext = sessionMonitor.hostDeviceContext
	val cameraController = remember(hostContext) {
		GlassesCameraController(hostContext)
	}

	val sessionState by sessionMonitor.sessionState.collectAsStateWithLifecycle()
	val cameraState by cameraController.uiState.collectAsStateWithLifecycle()
	val permissionTick by permissionResultTick.collectAsStateWithLifecycle()

	val snackbarHostState = remember { SnackbarHostState() }
	var activeSurfaceProvider by remember { mutableStateOf<Preview.SurfaceProvider?>(null) }
	var showShutterFlash by remember { mutableStateOf(false) }

	// Persist UI preferences on the explicit host phone context rather than applicationContext.
	val hostPrefs = remember(hostContext) {
		hostContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
	}
	var isChimeEnabled by remember(hostPrefs) {
		mutableStateOf(hostPrefs.getBoolean(KEY_SHUTTER_CHIME, true))
	}

	val toneGenerator = remember {
		runCatching { ToneGenerator(AudioManager.STREAM_SYSTEM, 70) }.getOrNull()
	}

	DisposableEffect(cameraController, toneGenerator) {
		onDispose {
			cameraController.release()
			toneGenerator?.release()
		}
	}

	var resumeTick by remember { mutableStateOf(0) }
	var permissionRequestedOnce by remember { mutableStateOf(false) }
	var promptedGlassesSessionId by remember { mutableStateOf<Long?>(null) }

	val connectedSession = sessionState as? ProjectedSessionState.Connected

	val hasHostCameraPermission = remember(hostContext, permissionTick, resumeTick) {
		hostContext.hasPermission(Manifest.permission.CAMERA)
	}
	val hasHostAudioPermission = remember(hostContext, permissionTick, resumeTick) {
		hostContext.hasPermission(Manifest.permission.RECORD_AUDIO)
	}

	// Device-aware permissions on Android XR glasses are scoped to the projected context's virtual deviceId.
	val hasGlassesCameraPermission = remember(connectedSession, permissionTick, resumeTick) {
		connectedSession?.projectedContext?.hasPermission(Manifest.permission.CAMERA) == true
	}
	val hasGlassesAudioPermission = remember(connectedSession, permissionTick, resumeTick) {
		connectedSession?.projectedContext?.hasPermission(Manifest.permission.RECORD_AUDIO) == true
	}
	val hasAudioPermission = hasHostAudioPermission && hasGlassesAudioPermission

	val hostPermissionLauncher = rememberLauncherForActivityResult(
		contract = ActivityResultContracts.RequestMultiplePermissions(),
	) {
		permissionRequestedOnce = true
		resumeTick += 1
	}

	DisposableEffect(lifecycleOwner) {
		val observer = LifecycleEventObserver { _, event ->
			if (event == Lifecycle.Event.ON_RESUME) {
				resumeTick += 1
			}
		}
		lifecycleOwner.lifecycle.addObserver(observer)
		onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
	}

	LaunchedEffect(sessionMonitor, cameraController, lifecycleOwner) {
		lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
			sessionMonitor.monitor(onSessionEnded = cameraController::release)
		}
	}

	LaunchedEffect(connectedSession?.sessionId, hasHostCameraPermission, hasGlassesCameraPermission) {
		val connected = connectedSession ?: return@LaunchedEffect
		if (hasHostCameraPermission && !hasGlassesCameraPermission && promptedGlassesSessionId != connected.sessionId) {
			promptedGlassesSessionId = connected.sessionId
			permissionRequestedOnce = true
			onRequestDevicePermissions(
				arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
				connected.projectedContext.deviceId,
			)
		}
	}

	LaunchedEffect(
		connectedSession?.sessionId,
		hasHostCameraPermission,
		hasGlassesCameraPermission,
		activeSurfaceProvider,
		cameraState.captureMode,
	) {
		val connected = connectedSession
		val provider = activeSurfaceProvider
		if (connected != null && hasHostCameraPermission && hasGlassesCameraPermission && provider != null) {
			cameraController.bindSession(
				sessionId = connected.sessionId,
				projectedContext = connected.projectedContext,
				lifecycleOwner = lifecycleOwner,
				surfaceProvider = provider,
				captureMode = cameraState.captureMode,
			)
		} else if (connected == null || !hasHostCameraPermission || !hasGlassesCameraPermission) {
			cameraController.release()
		}
	}

	LaunchedEffect(cameraController) {
		cameraController.feedback.collectLatest { event ->
			val message = when (event) {
				is CaptureFeedback.PhotoSaved -> "Photo saved to Pictures/Sightline"
				is CaptureFeedback.VideoSaved -> "Video saved to Movies/Sightline"
				is CaptureFeedback.Error -> event.message
			}
			snackbarHostState.showSnackbar(message)
		}
	}

	LaunchedEffect(showShutterFlash) {
		if (showShutterFlash) {
			delay(110L)
			showShutterFlash = false
		}
	}

	val isConnected = connectedSession != null
	val hasAllCameraPermissions = hasHostCameraPermission && hasGlassesCameraPermission
	val currentZoom by rememberUpdatedState(cameraState.zoom)

	Box(
		modifier = modifier
			.fillMaxSize()
			.background(Color.Black),
	) {
		if (hasAllCameraPermissions && isConnected) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.pointerInput(cameraState.zoom.isSupported) {
						if (!cameraState.zoom.isSupported) return@pointerInput
						detectTransformGestures { _, _, gestureZoom, _ ->
							val target = currentZoom.currentZoomRatio * gestureZoom
							cameraController.setZoomRatio(target)
						}
					},
			) {
				AndroidView(
					factory = { context ->
						PreviewView(context).apply {
							scaleType = PreviewView.ScaleType.FILL_CENTER
							implementationMode = PreviewView.ImplementationMode.PERFORMANCE
						}.also { view ->
							activeSurfaceProvider = view.surfaceProvider
						}
					},
					update = { view ->
						if (activeSurfaceProvider !== view.surfaceProvider) {
							activeSurfaceProvider = view.surfaceProvider
						}
					},
					onRelease = {
						activeSurfaceProvider = null
					},
					modifier = Modifier.fillMaxSize(),
				)
			}
		} else {
			ViewfinderEmptyState(
				hasHostCameraPermission = hasHostCameraPermission,
				hasGlassesCameraPermission = hasGlassesCameraPermission,
				permissionRequestedOnce = permissionRequestedOnce,
				sessionState = sessionState,
				onRequestPermissions = {
					permissionRequestedOnce = true
					val connected = connectedSession
					if (!hasHostCameraPermission) {
						hostPermissionLauncher.launch(
							arrayOf(
								Manifest.permission.CAMERA,
								Manifest.permission.RECORD_AUDIO,
							),
						)
					} else if (connected != null && !hasGlassesCameraPermission) {
						onRequestDevicePermissions(
							arrayOf(
								Manifest.permission.CAMERA,
								Manifest.permission.RECORD_AUDIO,
							),
							connected.projectedContext.deviceId,
						)
					}
				},
				onOpenSettings = { hostContext.openAppSettings() },
				modifier = Modifier
					.fillMaxSize()
					.padding(horizontal = 24.dp, vertical = 120.dp),
			)
		}

		AnimatedVisibility(
			visible = showShutterFlash,
			enter = fadeIn(),
			exit = fadeOut(),
			modifier = Modifier.fillMaxSize(),
		) {
			Box(
				modifier = Modifier
					.fillMaxSize()
					.background(Color.White.copy(alpha = 0.45f)),
			)
		}

		TopOverlayBar(
			isRecordingVideo = cameraState.isRecordingVideo,
			recordingDurationSeconds = cameraState.recordingDurationSeconds,
			hasAudioPermission = hasAudioPermission,
			isVideoMode = cameraState.captureMode == CaptureMode.VIDEO,
			isChimeEnabled = isChimeEnabled,
			onToggleChime = {
				val next = !isChimeEnabled
				isChimeEnabled = next
				hostPrefs.edit { putBoolean(KEY_SHUTTER_CHIME, next) }
			},
			modifier = Modifier
				.align(Alignment.TopCenter)
				.fillMaxWidth()
				.windowInsetsPadding(WindowInsets.statusBars)
				.padding(horizontal = 16.dp, vertical = 12.dp),
		)

		Column(
			modifier = Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth(),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			SnackbarHost(
				hostState = snackbarHostState,
				modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
			)

			if (isConnected && cameraState.zoom.isSupported) {
				ZoomIndicatorPill(
					zoom = cameraState.zoom,
					onResetZoom = { cameraController.setZoomRatio(cameraState.zoom.minZoomRatio) },
					modifier = Modifier.padding(bottom = 10.dp),
				)
			}

			cameraState.errorMessage?.let { errorText ->
				Surface(
					color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
					shape = RoundedCornerShape(12.dp),
					modifier = Modifier
						.padding(horizontal = 16.dp, vertical = 6.dp)
						.fillMaxWidth(),
				) {
					Text(
						text = errorText,
						color = MaterialTheme.colorScheme.onErrorContainer,
						style = MaterialTheme.typography.bodySmall,
						textAlign = TextAlign.Center,
						modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
					)
				}
			}

			BottomControlBar(
				sessionState = sessionState,
				cameraState = cameraState,
				canShoot = isConnected && hasAllCameraPermissions && cameraState.isBound,
				onExposureChange = cameraController::setExposureIndex,
				onSelectMode = { mode ->
					if (mode == CaptureMode.VIDEO && !hasAudioPermission) {
						val connected = connectedSession
						if (!hasHostAudioPermission) {
							hostPermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
						} else if (connected != null && !hasGlassesAudioPermission) {
							onRequestDevicePermissions(
								arrayOf(Manifest.permission.RECORD_AUDIO),
								connected.projectedContext.deviceId,
							)
						}
					}
					cameraController.setCaptureMode(mode)
				},
				onShutterClick = {
					hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
					if (isChimeEnabled) {
						runCatching { toneGenerator?.startTone(ToneGenerator.TONE_PROP_ACK, 80) }
					}
					when (cameraState.captureMode) {
						CaptureMode.PHOTO -> {
							showShutterFlash = true
							cameraController.capturePhoto()
						}

						CaptureMode.VIDEO -> {
							cameraController.toggleVideoRecording(includeAudio = hasAudioPermission)
						}
					}
				},
			)
		}
	}
}

@Composable
private fun TopOverlayBar(
	isRecordingVideo: Boolean,
	recordingDurationSeconds: Long,
	hasAudioPermission: Boolean,
	isVideoMode: Boolean,
	isChimeEnabled: Boolean,
	onToggleChime: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Row(
		modifier = modifier,
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.SpaceBetween,
	) {
		if (isRecordingVideo) {
			Surface(
				color = Color(0xFFD92D20),
				shape = RoundedCornerShape(999.dp),
			) {
				Row(
					modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Box(
						modifier = Modifier
							.size(8.dp)
							.clip(CircleShape)
							.background(Color.White),
					)
					Spacer(modifier = Modifier.width(8.dp))
					Text(
						text = formatDuration(recordingDurationSeconds),
						color = Color.White,
						style = MaterialTheme.typography.labelLarge,
						fontWeight = FontWeight.SemiBold,
					)
					if (!hasAudioPermission) {
						Spacer(modifier = Modifier.width(6.dp))
						Icon(
							imageVector = Icons.Rounded.MicOff,
							contentDescription = "Recording without audio",
							tint = Color.White,
							modifier = Modifier.size(14.dp),
						)
					}
				}
			}
		} else if (isVideoMode && !hasAudioPermission) {
			Surface(
				color = Color(0x99111318),
				shape = RoundedCornerShape(999.dp),
			) {
				Row(
					modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Icon(
						imageVector = Icons.Rounded.MicOff,
						contentDescription = null,
						tint = Color(0xFFF5B749),
						modifier = Modifier.size(16.dp),
					)
					Spacer(modifier = Modifier.width(6.dp))
					Text(
						text = "Muted video",
						color = Color.White,
						style = MaterialTheme.typography.labelMedium,
					)
				}
			}
		} else {
			Spacer(modifier = Modifier.width(1.dp))
		}

		Surface(
			color = Color(0x99111318),
			shape = CircleShape,
		) {
			IconButton(onClick = onToggleChime) {
				Icon(
					imageVector = if (isChimeEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
					contentDescription = if (isChimeEnabled) "Disable shutter chime" else "Enable shutter chime",
					tint = Color.White,
				)
			}
		}
	}
}

@Composable
private fun BottomControlBar(
	sessionState: ProjectedSessionState,
	cameraState: CameraUiState,
	canShoot: Boolean,
	onExposureChange: (Int) -> Unit,
	onSelectMode: (CaptureMode) -> Unit,
	onShutterClick: () -> Unit,
) {
	Surface(
		color = Color(0xD9111318),
		shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
		modifier = Modifier.fillMaxWidth(),
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.windowInsetsPadding(WindowInsets.navigationBars)
				.padding(horizontal = 20.dp, vertical = 16.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.SpaceBetween,
			) {
				ConnectionStatusPill(sessionState = sessionState)
				ModeToggle(
					currentMode = cameraState.captureMode,
					isVideoSupported = FeatureFlags.ENABLE_VIDEO_CAPTURE && cameraState.isVideoModeSupported,
					enabled = !cameraState.isRecordingVideo,
					onSelectMode = onSelectMode,
				)
			}

			if (cameraState.exposure.isSupported && sessionState is ProjectedSessionState.Connected) {
				ExposureSliderRow(
					exposure = cameraState.exposure,
					enabled = canShoot,
					onValueChange = onExposureChange,
				)
			}

			ShutterButton(
				captureMode = cameraState.captureMode,
				isBusy = cameraState.isCapturingPhoto,
				isRecording = cameraState.isRecordingVideo,
				enabled = canShoot && !cameraState.isCapturingPhoto,
				onClick = onShutterClick,
			)
		}
	}
}

@Composable
private fun ConnectionStatusPill(
	sessionState: ProjectedSessionState,
	modifier: Modifier = Modifier,
) {
	val (label, dotColor) = when (sessionState) {
		is ProjectedSessionState.Connected -> "Connected" to Color(0xFF34C759)
		ProjectedSessionState.WaitingForGlasses -> "Waiting for glasses" to Color(0xFF9AA0A6)
		ProjectedSessionState.Reconnecting -> "Reconnecting" to Color(0xFFF5B749)
		is ProjectedSessionState.Error -> "Connection error" to Color(0xFFFF453A)
	}
	val animatedDotColor by animateColorAsState(targetValue = dotColor, label = "status_dot")

	Surface(
		color = Color(0xFF1F232B),
		shape = RoundedCornerShape(999.dp),
		border = BorderStroke(1.dp, Color(0x33FFFFFF)),
		modifier = modifier,
	) {
		Row(
			modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Box(
				modifier = Modifier
					.size(8.dp)
					.clip(CircleShape)
					.background(animatedDotColor),
			)
			Spacer(modifier = Modifier.width(8.dp))
			Text(
				text = label,
				color = Color.White,
				style = MaterialTheme.typography.labelMedium,
				fontWeight = FontWeight.Medium,
			)
		}
	}
}

@Composable
private fun ModeToggle(
	currentMode: CaptureMode,
	isVideoSupported: Boolean,
	enabled: Boolean,
	onSelectMode: (CaptureMode) -> Unit,
) {
	Surface(
		color = Color(0xFF1F232B),
		shape = RoundedCornerShape(999.dp),
		border = BorderStroke(1.dp, Color(0x26FFFFFF)),
	) {
		Row(
			modifier = Modifier.padding(3.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			ModeToggleChip(
				label = "Photo",
				icon = Icons.Rounded.PhotoCamera,
				selected = currentMode == CaptureMode.PHOTO,
				enabled = enabled,
				onClick = { onSelectMode(CaptureMode.PHOTO) },
			)
			ModeToggleChip(
				label = "Video",
				icon = Icons.Rounded.Videocam,
				selected = currentMode == CaptureMode.VIDEO,
				enabled = enabled && isVideoSupported,
				onClick = { onSelectMode(CaptureMode.VIDEO) },
			)
		}
	}
}

@Composable
private fun ModeToggleChip(
	label: String,
	icon: androidx.compose.ui.graphics.vector.ImageVector,
	selected: Boolean,
	enabled: Boolean,
	onClick: () -> Unit,
) {
	val backgroundColor = if (selected) Color.White else Color.Transparent
	val contentColor = when {
		selected -> Color(0xFF111318)
		enabled -> Color.White.copy(alpha = 0.85f)
		else -> Color.White.copy(alpha = 0.35f)
	}

	Row(
		modifier = Modifier
			.clip(RoundedCornerShape(999.dp))
			.background(backgroundColor)
			.clickable(enabled = enabled, onClick = onClick)
			.padding(horizontal = 12.dp, vertical = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			imageVector = icon,
			contentDescription = null,
			tint = contentColor,
			modifier = Modifier.size(15.dp),
		)
		Spacer(modifier = Modifier.width(5.dp))
		Text(
			text = label,
			color = contentColor,
			style = MaterialTheme.typography.labelMedium,
			fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
		)
	}
}

@Composable
private fun ExposureSliderRow(
	exposure: ExposureCapabilities,
	enabled: Boolean,
	onValueChange: (Int) -> Unit,
) {
	val totalSteps = (exposure.maxIndex - exposure.minIndex - 1).coerceAtLeast(0)
	val sliderSteps = if (totalSteps in 1..24) totalSteps else 0
	Row(
		modifier = Modifier.fillMaxWidth(),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Icon(
			imageVector = Icons.Rounded.WbSunny,
			contentDescription = "Exposure compensation",
			tint = Color(0xFFF5B749),
			modifier = Modifier.size(18.dp),
		)
		Slider(
			value = exposure.currentIndex.toFloat(),
			onValueChange = { onValueChange(it.roundToInt()) },
			valueRange = exposure.minIndex.toFloat()..exposure.maxIndex.toFloat(),
			steps = sliderSteps,
			enabled = enabled,
			colors = SliderDefaults.colors(
				thumbColor = Color.White,
				activeTrackColor = Color(0xFFF5B749),
				inactiveTrackColor = Color(0x4DFFFFFF),
			),
			modifier = Modifier.weight(1f),
		)
		Text(
			text = String.format(Locale.US, "%+.1f EV", exposure.currentEv),
			color = Color.White,
			style = MaterialTheme.typography.labelMedium,
			modifier = Modifier
				.clip(RoundedCornerShape(8.dp))
				.clickable(enabled = enabled) { onValueChange(0) }
				.padding(horizontal = 6.dp, vertical = 4.dp),
		)
	}
}

@Composable
private fun ShutterButton(
	captureMode: CaptureMode,
	isBusy: Boolean,
	isRecording: Boolean,
	enabled: Boolean,
	onClick: () -> Unit,
) {
	val innerCornerRadius by animateDpAsState(
		targetValue = if (isRecording) 10.dp else 30.dp,
		label = "shutter_corner",
	)
	val innerSize by animateDpAsState(
		targetValue = when {
			isRecording -> 28.dp
			isBusy -> 50.dp
			else -> 58.dp
		},
		label = "shutter_size",
	)
	val innerColor by animateColorAsState(
		targetValue = when {
			!enabled -> Color(0xFF555962)
			captureMode == CaptureMode.VIDEO -> Color(0xFFFF3B30)
			else -> Color.White
		},
		label = "shutter_color",
	)
	val ringAlpha by animateFloatAsState(
		targetValue = if (enabled) 1f else 0.4f,
		label = "shutter_ring_alpha",
	)

	Box(
		contentAlignment = Alignment.Center,
		modifier = Modifier
			.size(76.dp)
			.clip(CircleShape)
			.border(4.dp, Color.White.copy(alpha = ringAlpha), CircleShape)
			.clickable(enabled = enabled, onClick = onClick),
	) {
		Box(
			modifier = Modifier
				.size(innerSize)
				.clip(RoundedCornerShape(innerCornerRadius))
				.background(innerColor),
		)
	}
}

@Composable
private fun ZoomIndicatorPill(
	zoom: ZoomCapabilities,
	onResetZoom: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Surface(
		color = Color(0x99111318),
		shape = RoundedCornerShape(999.dp),
		border = BorderStroke(1.dp, Color(0x33FFFFFF)),
		modifier = modifier.clickable(onClick = onResetZoom),
	) {
		Text(
			text = String.format(Locale.US, "%.1fx", zoom.currentZoomRatio),
			color = Color.White,
			style = MaterialTheme.typography.labelMedium,
			fontWeight = FontWeight.SemiBold,
			modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
		)
	}
}

@Composable
private fun ViewfinderEmptyState(
	hasHostCameraPermission: Boolean,
	hasGlassesCameraPermission: Boolean,
	permissionRequestedOnce: Boolean,
	sessionState: ProjectedSessionState,
	onRequestPermissions: () -> Unit,
	onOpenSettings: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val needsGlassesPermission = sessionState is ProjectedSessionState.Connected && !hasGlassesCameraPermission
	Column(
		modifier = modifier,
		verticalArrangement = Arrangement.Center,
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		when {
			!hasHostCameraPermission || needsGlassesPermission -> {
				Icon(
					imageVector = Icons.Rounded.CameraAlt,
					contentDescription = null,
					tint = Color.White,
					modifier = Modifier.size(56.dp),
				)
				Spacer(modifier = Modifier.height(16.dp))
				Text(
					text = if (needsGlassesPermission && hasHostCameraPermission) {
						"Glasses Camera Access Required"
					} else {
						"Camera Access Required"
					},
					color = Color.White,
					style = MaterialTheme.typography.titleLarge,
					textAlign = TextAlign.Center,
				)
				Spacer(modifier = Modifier.height(8.dp))
				Text(
					text = if (needsGlassesPermission && hasHostCameraPermission) {
						"Android XR requires separate camera permission for your Warby Parker Reid glasses before the live feed can start."
					} else {
						"Allow camera access to stream the live viewfinder from your Warby Parker Reid glasses. Microphone access is optional for video sound."
					},
					color = Color(0xFFB8BDC7),
					style = MaterialTheme.typography.bodyMedium,
					textAlign = TextAlign.Center,
				)
				Spacer(modifier = Modifier.height(20.dp))
				Button(onClick = onRequestPermissions) {
					Text(
						text = if (needsGlassesPermission && hasHostCameraPermission) {
							"Allow Glasses Camera"
						} else {
							"Grant Permissions"
						},
					)
				}
				if (permissionRequestedOnce) {
					Spacer(modifier = Modifier.height(8.dp))
					OutlinedButton(onClick = onOpenSettings) {
						Text(text = "Open App Settings")
					}
				}
			}

			sessionState is ProjectedSessionState.Reconnecting -> {
				CircularProgressIndicator(
					color = Color(0xFFF5B749),
					strokeWidth = 3.dp,
					modifier = Modifier.size(44.dp),
				)
				Spacer(modifier = Modifier.height(18.dp))
				Text(
					text = "Reconnecting to Reid Glasses",
					color = Color.White,
					style = MaterialTheme.typography.titleLarge,
					textAlign = TextAlign.Center,
				)
				Spacer(modifier = Modifier.height(8.dp))
				Text(
					text = "Glasses camera resources were released. The viewfinder will resume automatically once the link returns.",
					color = Color(0xFFB8BDC7),
					style = MaterialTheme.typography.bodyMedium,
					textAlign = TextAlign.Center,
				)
			}

			sessionState is ProjectedSessionState.Error -> {
				Icon(
					imageVector = Icons.Rounded.ErrorOutline,
					contentDescription = null,
					tint = Color(0xFFFF453A),
					modifier = Modifier.size(56.dp),
				)
				Spacer(modifier = Modifier.height(16.dp))
				Text(
					text = "Glasses Link Unavailable",
					color = Color.White,
					style = MaterialTheme.typography.titleLarge,
					textAlign = TextAlign.Center,
				)
				Spacer(modifier = Modifier.height(8.dp))
				Text(
					text = sessionState.message,
					color = Color(0xFFB8BDC7),
					style = MaterialTheme.typography.bodyMedium,
					textAlign = TextAlign.Center,
				)
			}

			else -> {
				Icon(
					imageVector = Icons.Rounded.Visibility,
					contentDescription = null,
					tint = Color(0xFF9AA0A6),
					modifier = Modifier.size(56.dp),
				)
				Spacer(modifier = Modifier.height(16.dp))
				Text(
					text = "Waiting for Reid Glasses",
					color = Color.White,
					style = MaterialTheme.typography.titleLarge,
					textAlign = TextAlign.Center,
				)
				Spacer(modifier = Modifier.height(8.dp))
				Text(
					text = "Pair and wake your Warby Parker Reid Android XR glasses with this Pixel 11 Pro to start the live viewfinder.",
					color = Color(0xFFB8BDC7),
					style = MaterialTheme.typography.bodyMedium,
					textAlign = TextAlign.Center,
				)
			}
		}
	}
}

private fun Context.hasPermission(permission: String): Boolean =
	ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

private fun Context.openAppSettings() {
	val intent = Intent(
		Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
		Uri.fromParts("package", packageName, null),
	).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
	startActivity(intent)
}

private fun formatDuration(totalSeconds: Long): String {
	val minutes = totalSeconds / 60
	val seconds = totalSeconds % 60
	return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
