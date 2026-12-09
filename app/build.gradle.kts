plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.example.continuousrecorder"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.continuousrecorder"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    // Core AndroidX & UI
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity.ktx)

    // Lifecycle & Foreground Service (LifecycleService for binding CameraX in the background)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.service)

    // CameraX (Core, Camera2 interop, Lifecycle binding, VideoCapture, and PreviewView)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.view)

    // Kotlin Coroutines (5-minute segment rotation timer & async storage I/O)
    implementation(libs.kotlinx.coroutines.android)

    // ML Kit Face & Pose Detection (optional real-time ImageAnalysis)
    implementation(libs.mlkit.face.detection)
    implementation(libs.mlkit.pose.detection)

    // TensorFlow Lite (optional on-device MobileFaceNet face embeddings)
    implementation(libs.tensorflow.lite)

    // MediaPipe Tasks Vision (optional 478-landmark Face Landmarker + Blendshapes)
    implementation(libs.mediapipe.tasks.vision)

    // Testing
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
