plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.leonlee.velaai"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.leonlee.velaai"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "1.1.1"
    }

    val developmentKeystore = rootProject.file("../.local/signing/debug.p12")
    val passwordFile = rootProject.file("../.local/signing/password")
    if (developmentKeystore.isFile && passwordFile.isFile) {
        val password = passwordFile.readText().trim()
        signingConfigs.getByName("debug") {
            storeFile = developmentKeystore
            storeType = "PKCS12"
            storePassword = password
            keyAlias = "velaai"
            keyPassword = password
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

val xmsAar = rootProject.layout.projectDirectory.file(".local/xms-wearable-lib_1.4_release.aar")
val fetchXms by tasks.registering(Exec::class) {
    val script = rootProject.layout.projectDirectory.file("scripts/fetch-xms.sh")
    inputs.file(script)
    outputs.file(xmsAar)
    commandLine("bash", script.asFile.absolutePath, xmsAar.asFile.absolutePath)
}
tasks.named("preBuild").configure { dependsOn(fetchXms) }

dependencies {
    implementation(files(xmsAar).builtBy(fetchXms))
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

// 手表脚本变动后也要重新运行跨端互操作测试。
tasks.withType<Test>().configureEach {
    inputs.dir(rootProject.file("../watch/src/common/core"))
    inputs.file(rootProject.file("../tests/watch-peer.mjs"))
}
