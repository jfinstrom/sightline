package dev.sightline.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {
	private val _permissionResultTick = MutableStateFlow(0)
	private val permissionResultTick: StateFlow<Int> = _permissionResultTick.asStateFlow()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		enableEdgeToEdge(
			statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
			navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
		)

		setContent {
			MaterialTheme(colorScheme = darkColorScheme()) {
				if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
					ViewfinderScreen(
						permissionResultTick = permissionResultTick,
						onRequestDevicePermissions = ::requestDevicePermissions,
					)
				} else {
					UnsupportedOsScreen()
				}
			}
		}
	}

	private fun requestDevicePermissions(permissions: Array<String>, deviceId: Int) {
		// Projected glasses use a separate virtual deviceId; standard phone permission requests do not grant glasses camera access.
		requestPermissions(permissions, REQUEST_CODE_PROJECTED_PERMISSIONS, deviceId)
	}

	override fun onRequestPermissionsResult(
		requestCode: Int,
		permissions: Array<String>,
		grantResults: IntArray,
		deviceId: Int,
	) {
		super.onRequestPermissionsResult(requestCode, permissions, grantResults, deviceId)
		if (requestCode == REQUEST_CODE_PROJECTED_PERMISSIONS) {
			_permissionResultTick.value += 1
		}
	}

	private companion object {
		const val REQUEST_CODE_PROJECTED_PERMISSIONS = 1001
	}
}

@Composable
private fun UnsupportedOsScreen() {
	Column(
		modifier = Modifier
			.fillMaxSize()
			.background(Color.Black)
			.padding(24.dp),
		verticalArrangement = Arrangement.Center,
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Text(
			text = "Android 16 (Baklava) or higher is required for Jetpack Projected XR glasses.",
			color = Color.White,
			style = MaterialTheme.typography.bodyLarge,
			textAlign = TextAlign.Center,
		)
	}
}
