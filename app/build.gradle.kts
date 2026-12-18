plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.sightline.app"
	compileSdk = 36

	defaultConfig {
		applicationId = "dev.sightline.app"
		minSdk = 35
		targetSdk = 36
		versionCode = 1
		versionName = "1.0.0"

		testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
	}

	buildTypes {
		release {
			isMinifyEnabled = false
			proguardFiles(
				getDefaultProguardFile("proguard-android-optimize.txt"),
				"proguard-rules.pro",
			)
		}
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}

	buildFeatures {
		compose = true
	}
}

dependencies {
	val cameraxVersion = "1.7.0"
	val xrProjectedVersion = "1.0.0-alpha16"
	val lifecycleVersion = "2.9.2"

	implementation("androidx.xr.projected:projected:$xrProjectedVersion")

	implementation("androidx.camera:camera-core:$cameraxVersion")
	implementation("androidx.camera:camera-camera2:$cameraxVersion")
	implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
	implementation("androidx.camera:camera-video:$cameraxVersion")
	implementation("androidx.camera:camera-view:$cameraxVersion")

	implementation(platform("androidx.compose:compose-bom:2026.12.00"))
	implementation("androidx.compose.ui:ui")
	implementation("androidx.compose.ui:ui-graphics")
	implementation("androidx.compose.ui:ui-tooling-preview")
	implementation("androidx.compose.material3:material3")
	implementation("androidx.compose.material:material-icons-extended")

	implementation("androidx.activity:activity-compose:1.10.1")
	implementation("androidx.core:core-ktx:1.16.0")
	implementation("androidx.lifecycle:lifecycle-runtime-ktx:$lifecycleVersion")
	implementation("androidx.lifecycle:lifecycle-runtime-compose:$lifecycleVersion")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

	debugImplementation("androidx.compose.ui:ui-tooling")
}
