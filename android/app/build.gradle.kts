plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "io.github.m51hero.covenant"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "io.github.m51hero.covenant"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Only an explicitly opted-in local debug build can package the reviewed model files.
    if (providers.gradleProperty("approvedFaceModels").orNull == "true") {
        val expected = setOf("face/face_detection_yunet_2023mar.onnx", "face/face_recognition_sface_2021dec.onnx")
        val directory = file("approved-models")
        val files = directory.walkTopDown().filter { it.isFile }.map { it.relativeTo(directory).invariantSeparatorsPath }
        require(files.toSet() == expected) { "Expected only the two approved face models in $directory" }
        sourceSets.getByName("debug").assets.srcDir("approved-models")
    }

}

kotlin { jvmToolchain(17) }

if (providers.gradleProperty("bridgeInterop").orNull == "true") {
    val peer = rootProject.file("../protocol/BridgePeer/bin/Release/net10.0/BridgePeer.dll")
    android.sourceSets.getByName("testDebug").kotlin.directories.add("src/bridgeTest/java")
    tasks.withType<Test>().matching { it.name == "testDebugUnitTest" }.configureEach {
        inputs.dir(peer.parentFile).withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.upToDateWhen { false }
        outputs.doNotCacheIf("Run the live JVM and .NET exchange") { true }
        environment("AHD_BRIDGE_PEER", peer.absolutePath)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.core:core-ktx:1.17.0")

    implementation("androidx.camera:camera-camera2:1.6.2")
    implementation("androidx.camera:camera-core:1.6.2")
    implementation("androidx.camera:camera-lifecycle:1.6.2")
    implementation("androidx.camera:camera-view:1.6.2")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    implementation("androidx.work:work-runtime-ktx:2.12.0")

    testImplementation("junit:junit:4.13.2")

    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
