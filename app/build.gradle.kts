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
        versionCode = 11
        versionName = "0.2.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { compose = true; buildConfig = true }
    testOptions.unitTests.all { test ->
        System.getProperty("robolectric.dependency.dir")?.let { test.systemProperty("robolectric.dependency.dir", it) }
        test.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    }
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
    testImplementation("org.robolectric:robolectric:4.16.1")
}

val prepareRime by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine("bash", "scripts/build-rime.sh")
    inputs.files(fileTree("src/main/cpp"), rootProject.file("scripts/build-rime.sh"), rootProject.file("scripts/rime-sources.sha256"))
    outputs.dirs(layout.buildDirectory.dir("rime-assets"), layout.buildDirectory.dir("rime-libs"))
}

tasks.configureEach {
    if (name.startsWith("merge") && (name.endsWith("Assets") || name.endsWith("JniLibFolders"))) {
        dependsOn(prepareRime)
    }
    if (name.contains("Lint") || name.startsWith("lint")) {
        mustRunAfter(prepareRime)
    }
}
