plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "com.example.piliplus.feature.settings"
    compileSdk = 37
    compileSdkMinor = 2
    buildFeatures {
        compose = true
        buildConfig = true
    }
    defaultConfig {
        minSdk = 26
        val commitHash = providers.environmentVariable("GITHUB_SHA").orElse(
            providers.provider {
                runCatching {
                    providers.exec {
                        workingDir(rootDir.parentFile)
                        commandLine("git", "rev-parse", "HEAD")
                    }.standardOutput.asText.get().trim().takeIf { it.isNotEmpty() }
                }.getOrNull()
            },
        ).orElse("unknown")
        buildConfigField("String", "COMMIT_HASH", "\"${commitHash.get()}\"")
        val buildTime = providers.environmentVariable("PILI_BUILD_TIME").orNull?.toLong() ?: System.currentTimeMillis() / 1000
        buildConfigField("long", "BUILD_TIME", "${buildTime}L")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":feature:account"))
    implementation(project(":feature:tools"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    testImplementation(libs.junit)
}
