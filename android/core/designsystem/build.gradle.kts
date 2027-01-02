plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "com.example.piliplus.core.designsystem"
    buildFeatures { compose = true }
}
dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.savedstate)
    implementation(libs.kotlinx.coroutines.android)
    // Use dynamic_color 2.1.0's Android 12 manufacturer and device checks.
    implementation("com.google.android.material:material:1.7.0")
    // Preserve the MCU 2021 palettes used by flex_seed_scheme 5.0.1.
    implementation("com.materialkolor:material-color-utilities:2.1.1")

    testImplementation(libs.junit)
}
