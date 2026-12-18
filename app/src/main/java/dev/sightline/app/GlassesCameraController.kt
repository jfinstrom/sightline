package dev.sightline.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.camera.camera2.Camera2Config
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.CameraXConfig
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ExperimentalCameraProviderConfiguration
import androidx.camera.lifecycle.LifecycleCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class CaptureMode {
	PHOTO,
	VIDEO,
}

data class ExposureCapabilities(
	val isSupported: Boolean = false,
	val minIndex: Int = 0,
	val maxIndex: Int = 0,
	val currentIndex: Int = 0,
	val stepEv: Float = 0f,
) {
	val currentEv: Float
		get() = currentIndex * stepEv
}

data class ZoomCapabilities(
	val isSupported: Boolean = false,
	val minZoomRatio: Float = 1f,
	val maxZoomRatio: Float = 1f,
	val currentZoomRatio: Float = 1f,
)

sealed interface CaptureFeedback {
	data class PhotoSaved(val uri: Uri) : CaptureFeedback

	data class VideoSaved(val uri: Uri) : CaptureFeedback

	data class Error(val message: String) : CaptureFeedback
}

data class CameraUiState(
	val isBound: Boolean = false,
	val captureMode: CaptureMode = CaptureMode.PHOTO,
	val isVideoModeSupported: Boolean = FeatureFlags.ENABLE_VIDEO_CAPTURE,
	val isCapturingPhoto: Boolean = false,
	val isRecordingVideo: Boolean = false,
	val recordingDurationSeconds: Long = 0L,
	val exposure: ExposureCapabilities = ExposureCapabilities(),
	val zoom: ZoomCapabilities = ZoomCapabilities(),
	val errorMessage: String? = null,
)

@androidx.annotation.OptIn(ExperimentalCameraProviderConfiguration::class)
class GlassesCameraController(
	private val hostDeviceContext: Context,
) {
	private val mainHandler = Handler(Looper.getMainLooper())
	private val mainExecutor = ContextCompat.getMainExecutor(hostDeviceContext)

	private val _uiState = MutableStateFlow(CameraUiState())
	val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

	private val _feedback = MutableSharedFlow<CaptureFeedback>(extraBufferCapacity = 8)
	val feedback: SharedFlow<CaptureFeedback> = _feedback.asSharedFlow()

	private var cameraProvider: LifecycleCameraProvider? = null
	private var boundSessionId: Long? = null
	private var activeCamera: Camera? = null
	private var imageCapture: ImageCapture? = null
	private var videoCapture: VideoCapture<Recorder>? = null
	private var activeRecording: Recording? = null
	private var zoomStateLiveData: LiveData<ZoomState>? = null
	private var cameraStateLiveData: LiveData<CameraState>? = null

	private val cameraStateObserver = Observer<CameraState> { state ->
		val error = state.error
		if (error != null) {
			val message = when (error.code) {
				CameraState.ERROR_CAMERA_IN_USE -> "Glasses camera is in use by another app."
				CameraState.ERROR_MAX_CAMERAS_IN_USE -> "Too many cameras are currently open."
				CameraState.ERROR_CAMERA_DISABLED -> "Glasses camera is disabled by policy or permissions."
				CameraState.ERROR_CAMERA_FATAL_ERROR -> "Glasses camera encountered a fatal error."
				CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "Disable Do Not Disturb to open the glasses camera."
				else -> "Glasses camera error (code ${error.code})."
			}
			_uiState.update { it.copy(errorMessage = message) }
		} else if (state.type == CameraState.Type.OPEN) {
			_uiState.update { it.copy(errorMessage = null) }
		}
	}

	private val zoomObserver = Observer<ZoomState> { zoomState ->
		val isSupported = zoomState.maxZoomRatio > zoomState.minZoomRatio
		_uiState.update { state ->
			state.copy(
				zoom = ZoomCapabilities(
					isSupported = isSupported,
					minZoomRatio = zoomState.minZoomRatio,
					maxZoomRatio = zoomState.maxZoomRatio,
					currentZoomRatio = zoomState.zoomRatio,
				),
			)
		}
	}

	suspend fun bindSession(
		sessionId: Long,
		projectedContext: Context,
		lifecycleOwner: LifecycleOwner,
		surfaceProvider: Preview.SurfaceProvider,
		captureMode: CaptureMode = _uiState.value.captureMode,
	) {
		val provider = if (cameraProvider != null && boundSessionId == sessionId) {
			activeRecording?.stop()
			activeRecording = null
			zoomStateLiveData?.removeObserver(zoomObserver)
			zoomStateLiveData = null
			cameraStateLiveData?.removeObserver(cameraStateObserver)
			cameraStateLiveData = null
			cameraProvider!!
		} else {
			release()
			// Use a per-device LifecycleCameraProvider rather than the process-wide ProcessCameraProvider singleton,
			// which stays pinned to its first deviceId and fails when glasses reconnect with a fresh projected context.
			try {
				val config = CameraXConfig.Builder
					.fromConfig(Camera2Config.defaultConfig())
					.build()
				LifecycleCameraProvider.createInstance(projectedContext, config)
			} catch (cancelled: CancellationException) {
				throw cancelled
			} catch (error: Throwable) {
				_uiState.update {
					it.copy(
						isBound = false,
						errorMessage = error.localizedMessage ?: "Failed to initialize glasses camera provider.",
					)
				}
				return
			}
		}

		try {
			currentCoroutineContext().ensureActive()
		} catch (cancelled: CancellationException) {
			if (boundSessionId != sessionId) {
				provider.unbindAll()
			}
			throw cancelled
		}

		val cameraSelector = resolveGlassesCameraSelector(provider)
		if (cameraSelector == null) {
			provider.unbindAll()
			cameraProvider = null
			boundSessionId = null
			_uiState.update {
				it.copy(
					isBound = false,
					errorMessage = "No camera was exposed by the connected Reid glasses.",
				)
			}
			return
		}

		cameraProvider = provider
		boundSessionId = sessionId
		bindUseCases(
			provider = provider,
			lifecycleOwner = lifecycleOwner,
			cameraSelector = cameraSelector,
			surfaceProvider = surfaceProvider,
			requestedMode = captureMode,
		)
	}

	fun setCaptureMode(mode: CaptureMode) {
		if (mode == CaptureMode.VIDEO && (!FeatureFlags.ENABLE_VIDEO_CAPTURE || !_uiState.value.isVideoModeSupported)) {
			_feedback.tryEmit(CaptureFeedback.Error("Video capture is disabled or unsupported on this device."))
			return
		}
		if (_uiState.value.isRecordingVideo) {
			stopRecording()
		}
		_uiState.update { it.copy(captureMode = mode, errorMessage = null) }
	}

	fun setExposureIndex(index: Int) {
		val exposure = _uiState.value.exposure
		val camera = activeCamera ?: return
		if (!exposure.isSupported) return

		val clamped = index.coerceIn(exposure.minIndex, exposure.maxIndex)
		_uiState.update { it.copy(exposure = it.exposure.copy(currentIndex = clamped)) }
		camera.cameraControl.setExposureCompensationIndex(clamped)
	}

	fun setZoomRatio(ratio: Float) {
		val zoom = _uiState.value.zoom
		val camera = activeCamera ?: return
		if (!zoom.isSupported) return

		val clamped = ratio.coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio)
		camera.cameraControl.setZoomRatio(clamped)
	}

	fun capturePhoto() {
		val capture = imageCapture ?: run {
			_feedback.tryEmit(CaptureFeedback.Error("Camera is not ready to take a photo."))
			return
		}
		if (_uiState.value.isCapturingPhoto) return

		_uiState.update { it.copy(isCapturingPhoto = true, errorMessage = null) }

		val fileName = "SIGHTLINE_IMG_${timestamp()}.jpg"
		val contentValues = ContentValues().apply {
			put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
			put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
			put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Sightline")
		}

		// Always write MediaStore entries through the host phone context, never the projected glasses context.
		val outputOptions = ImageCapture.OutputFileOptions.Builder(
			hostDeviceContext.contentResolver,
			MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
			contentValues,
		).build()

		capture.takePicture(
			outputOptions,
			mainExecutor,
			object : ImageCapture.OnImageSavedCallback {
				override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
					_uiState.update { it.copy(isCapturingPhoto = false) }
					val savedUri = outputFileResults.savedUri ?: MediaStore.Images.Media.EXTERNAL_CONTENT_URI
					_feedback.tryEmit(CaptureFeedback.PhotoSaved(savedUri))
				}

				override fun onError(exception: ImageCaptureException) {
					_uiState.update { it.copy(isCapturingPhoto = false) }
					_feedback.tryEmit(
						CaptureFeedback.Error(
							exception.localizedMessage ?: "Failed to save photo from glasses.",
						),
					)
				}
			},
		)
	}

	@SuppressLint("MissingPermission")
	fun toggleVideoRecording(includeAudio: Boolean) {
		if (!FeatureFlags.ENABLE_VIDEO_CAPTURE || !_uiState.value.isVideoModeSupported) {
			_feedback.tryEmit(CaptureFeedback.Error("Video capture is not supported on this device."))
			return
		}

		if (activeRecording != null) {
			stopRecording()
			return
		}

		val capture = videoCapture ?: run {
			_feedback.tryEmit(CaptureFeedback.Error("Video capture is not bound."))
			return
		}

		val fileName = "SIGHTLINE_VID_${timestamp()}.mp4"
		val contentValues = ContentValues().apply {
			put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
			put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
			put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Sightline")
		}

		val outputOptions = MediaStoreOutputOptions.Builder(
			hostDeviceContext.contentResolver,
			MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
		)
			.setContentValues(contentValues)
			.build()

		val canRecordAudio = includeAudio && ContextCompat.checkSelfPermission(
			hostDeviceContext,
			Manifest.permission.RECORD_AUDIO,
		) == PackageManager.PERMISSION_GRANTED

		val pendingRecording = capture.output
			.prepareRecording(hostDeviceContext, outputOptions)
			.let { recording ->
				if (canRecordAudio) recording.withAudioEnabled() else recording
			}

		activeRecording = pendingRecording.start(mainExecutor) { event ->
			when (event) {
				is VideoRecordEvent.Start -> {
					_uiState.update {
						it.copy(
							isRecordingVideo = true,
							recordingDurationSeconds = 0L,
							errorMessage = null,
						)
					}
				}

				is VideoRecordEvent.Status -> {
					val seconds = TimeUnit.NANOSECONDS.toSeconds(event.recordingStats.recordedDurationNanos)
					_uiState.update { it.copy(recordingDurationSeconds = seconds) }
				}

				is VideoRecordEvent.Finalize -> {
					activeRecording = null
					_uiState.update {
						it.copy(
							isRecordingVideo = false,
							recordingDurationSeconds = 0L,
						)
					}
					if (event.hasError()) {
						_feedback.tryEmit(
							CaptureFeedback.Error("Video recording failed (code ${event.error})."),
						)
					} else {
						_feedback.tryEmit(CaptureFeedback.VideoSaved(event.outputResults.outputUri))
					}
				}
			}
		}
	}

	fun stopRecording() {
		activeRecording?.stop()
		activeRecording = null
	}

	fun release() {
		if (Looper.myLooper() == Looper.getMainLooper()) {
			releaseInternal()
		} else {
			mainHandler.post(::releaseInternal)
		}
	}

	private fun releaseInternal() {
		activeRecording?.stop()
		activeRecording = null

		zoomStateLiveData?.removeObserver(zoomObserver)
		zoomStateLiveData = null

		cameraStateLiveData?.removeObserver(cameraStateObserver)
		cameraStateLiveData = null

		runCatching { cameraProvider?.unbindAll() }

		activeCamera = null
		imageCapture = null
		videoCapture = null
		cameraProvider = null
		boundSessionId = null

		_uiState.update { state ->
			state.copy(
				isBound = false,
				isCapturingPhoto = false,
				isRecordingVideo = false,
				recordingDurationSeconds = 0L,
				exposure = ExposureCapabilities(),
				zoom = ZoomCapabilities(),
			)
		}
	}

	private fun bindUseCases(
		provider: LifecycleCameraProvider,
		lifecycleOwner: LifecycleOwner,
		cameraSelector: CameraSelector,
		surfaceProvider: Preview.SurfaceProvider,
		requestedMode: CaptureMode,
	) {
		val preview = Preview.Builder()
			.setResolutionSelector(
				ResolutionSelector.Builder()
					.setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
					.build(),
			)
			.build()
			.apply { this.surfaceProvider = surfaceProvider }

		val targetMode = if (requestedMode == CaptureMode.VIDEO && FeatureFlags.ENABLE_VIDEO_CAPTURE) {
			CaptureMode.VIDEO
		} else {
			CaptureMode.PHOTO
		}

		val boundCamera = when (targetMode) {
			CaptureMode.PHOTO -> bindPhotoMode(provider, lifecycleOwner, cameraSelector, preview)
			CaptureMode.VIDEO -> bindVideoModeOrFallback(provider, lifecycleOwner, cameraSelector, preview)
		} ?: return

		attachCameraCapabilities(boundCamera)
	}

	private fun bindPhotoMode(
		provider: LifecycleCameraProvider,
		lifecycleOwner: LifecycleOwner,
		cameraSelector: CameraSelector,
		preview: Preview,
	): Camera? {
		val stillCapture = ImageCapture.Builder()
			.setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
			.build()

		return try {
			provider.unbindAll()
			val camera = provider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, stillCapture)
			imageCapture = stillCapture
			videoCapture = null
			activeCamera = camera
			_uiState.update {
				it.copy(
					isBound = true,
					captureMode = CaptureMode.PHOTO,
					errorMessage = null,
				)
			}
			camera
		} catch (error: Throwable) {
			_uiState.update {
				it.copy(
					isBound = false,
					errorMessage = error.localizedMessage ?: "Unable to bind glasses photo stream.",
				)
			}
			null
		}
	}

	private fun bindVideoModeOrFallback(
		provider: LifecycleCameraProvider,
		lifecycleOwner: LifecycleOwner,
		cameraSelector: CameraSelector,
		preview: Preview,
	): Camera? {
		// Virtual glasses camera rejects mismatched stream aspect ratios; match Preview's 4:3 sensor aspect ratio.
		val recorder = Recorder.Builder()
			.setAspectRatio(AspectRatio.RATIO_4_3)
			.setQualitySelector(
				QualitySelector.from(
					Quality.HD,
					FallbackStrategy.lowerQualityOrHigherThan(Quality.SD),
				),
			)
			.build()
		val video = VideoCapture.withOutput(recorder)

		return try {
			provider.unbindAll()
			val camera = provider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, video)
			imageCapture = null
			videoCapture = video
			activeCamera = camera
			_uiState.update {
				it.copy(
					isBound = true,
					captureMode = CaptureMode.VIDEO,
					isVideoModeSupported = true,
					errorMessage = null,
				)
			}
			camera
		} catch (_: IllegalArgumentException) {
			_uiState.update { it.copy(isVideoModeSupported = false, captureMode = CaptureMode.PHOTO) }
			_feedback.tryEmit(
				CaptureFeedback.Error("Video capture is not supported by this glasses camera; using Photo mode."),
			)
			bindPhotoMode(provider, lifecycleOwner, cameraSelector, preview)
		} catch (error: Throwable) {
			_uiState.update {
				it.copy(
					isBound = false,
					errorMessage = error.localizedMessage ?: "Unable to bind glasses video stream.",
				)
			}
			null
		}
	}

	private fun attachCameraCapabilities(camera: Camera) {
		val exposureState = camera.cameraInfo.exposureState
		val range = exposureState.exposureCompensationRange
		val exposureSupported = exposureState.isExposureCompensationSupported && range.lower < range.upper

		_uiState.update { state ->
			state.copy(
				exposure = ExposureCapabilities(
					isSupported = exposureSupported,
					minIndex = range.lower,
					maxIndex = range.upper,
					currentIndex = exposureState.exposureCompensationIndex,
					stepEv = exposureState.exposureCompensationStep.toFloat(),
				),
			)
		}

		zoomStateLiveData?.removeObserver(zoomObserver)
		val liveData = camera.cameraInfo.zoomState
		zoomStateLiveData = liveData
		liveData.observeForever(zoomObserver)

		cameraStateLiveData?.removeObserver(cameraStateObserver)
		val stateLiveData = camera.cameraInfo.cameraState
		cameraStateLiveData = stateLiveData
		stateLiveData.observeForever(cameraStateObserver)
	}

	private fun resolveGlassesCameraSelector(provider: LifecycleCameraProvider): CameraSelector? {
		if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
			return CameraSelector.DEFAULT_BACK_CAMERA
		}
		return provider.availableCameraInfos.firstOrNull()?.cameraSelector
	}

	private fun timestamp(): String =
		SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
}
