plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.scliuxx.shurufa"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.scliuxx.shurufa"
        minSdk = 33
        targetSdk = 36
        versionCode = 10
        versionName = "0.1.9"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets["main"].apply {
        assets.srcDir(layout.buildDirectory.dir("rime-assets"))
        jniLibs.srcDir(layout.buildDirectory.dir("rime-libs"))
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.foundation:foundation:1.9.4")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("io.github.kyant0:backdrop:1.0.0")
    testImplementation("junit:junit:4.13.2")
}

val prepareRime by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine("bash", "scripts/build-rime.sh")
    inputs.files(fileTree("src/main/cpp"), rootProject.file("scripts/build-rime.sh"), rootProject.file("scripts/rime-sources.sha256"))
    outputs.dirs(layout.buildDirectory.dir("rime-assets"), layout.buildDirectory.dir("rime-libs"))
}

tasks.named("preBuild") { dependsOn(prepareRime) }
