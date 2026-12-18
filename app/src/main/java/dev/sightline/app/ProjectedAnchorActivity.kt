package dev.sightline.app

import android.os.Bundle
import androidx.activity.ComponentActivity

// Glasses Companion blocks virtual camera frames unless the package declares an XR_PROJECTED activity,
// even when the viewfinder UI runs exclusively on the host phone via MainActivity.
class ProjectedAnchorActivity : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		finish()
	}
}
