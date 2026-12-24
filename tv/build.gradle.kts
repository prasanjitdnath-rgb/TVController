plugins { id("com.android.application") }
android {
    namespace = "com.tvc.tv"
    compileSdk = 36
    defaultConfig { applicationId = "com.tvc.tv"; minSdk = 24; targetSdk = 36; versionCode = 7; versionName = "7.0" }
}
dependencies {
    listOf("exoplayer", "exoplayer-hls", "exoplayer-dash", "ui", "session", "datasource").forEach { implementation("androidx.media3:media3-$it:1.10.0") }
    implementation("androidx.core:core:1.16.0")
}
