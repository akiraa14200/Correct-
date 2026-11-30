import org.gradle.api.tasks.Copy

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

// Stage upstream Kotlin sources into a generated directory while excluding its
// original @HiltAndroidApp Application. The host app supplies the Hilt subclass.
val veluneKotlinSources = layout.buildDirectory.dir("generated/velune-kotlin")
val prepareVeluneKotlinSources by tasks.registering(Copy::class) {
    from(rootProject.file("third_party/Velune/app/src/main/kotlin"))
    into(veluneKotlinSources)
    // The host project does not provide replacements for Velune's stream utilities.
    // Keep both upstream utilities in this module; only exclude Velune's Application,
    // because the host app supplies its own Hilt application subclass.
    exclude("com/nikhil/yt/App.kt")
}

android {
    namespace = "com.nikhil.yt"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "ARCHITECTURE", "\"universal\"")
        buildConfigField("String", "LASTFM_API_KEY", "\"\"")
        buildConfigField("String", "LASTFM_SECRET", "\"\"")
        buildConfigField("int", "VERSION_CODE", "10")
        buildConfigField("String", "VERSION_NAME", "\"1.1.2\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    sourceSets {
        getByName("main") {
            java.srcDir(veluneKotlinSources)
            res.srcDir(rootProject.file("third_party/Velune/app/src/main/res"))
            assets.srcDir(rootProject.file("third_party/Velune/app/src/main/assets"))
            jniLibs.srcDir(rootProject.file("third_party/Velune/app/src/main/jniLibs"))
        }
    }
    packaging { resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/DEPENDENCIES", "META-INF/NOTICE*", "META-INF/LICENSE*") }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

kotlin { jvmToolchain(21) }
// Reuse the complete upstream Room history so every declared auto-migration can be generated.
ksp { arg("room.schemaLocation", rootProject.file("third_party/Velune/app/schemas").absolutePath) }

dependencies {
    implementation(libs.guava)
    implementation(libs.coroutines.guava)
    implementation(libs.concurrent.futures)
    implementation(libs.activity)
    implementation(libs.navigation)
    implementation(libs.hilt.navigation)
    implementation(libs.datastore)
    implementation(libs.work.runtime)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.util)
    implementation(libs.compose.animation)
    implementation(libs.compose.reorderable)
    compileOnly("androidx.compose.ui:ui-tooling-preview:${libs.versions.compose.get()}")
    debugImplementation("androidx.compose.ui:ui-tooling-preview:${libs.versions.compose.get()}")
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.viewmodel)
    implementation(libs.viewmodel.compose)
    implementation(libs.material3)
    implementation(libs.palette)
    implementation(libs.multiplatform.markdown)
    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)
    implementation(libs.shimmer)
    implementation(libs.media3)
    implementation("androidx.media3:media3-exoplayer-hls:${libs.versions.media3.get()}")
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)
    implementation("androidx.media3:media3-ui:${libs.versions.media3.get()}")
    implementation(libs.squigglyslider)
    implementation(libs.room.runtime)
    implementation(libs.kuromoji.ipadic)
    ksp(libs.room.compiler)
    implementation(libs.room.ktx)
    implementation(libs.apache.lang3)
    implementation("com.google.dagger:hilt-android:2.58")
    ksp("com.google.dagger:hilt-android-compiler:2.58")
    implementation(libs.jsoup)
    implementation(libs.re2j)
    implementation(project(":innertube"))
    implementation(project(":kugou"))
    implementation(project(":lrclib"))
    implementation(project(":lastfm"))
    implementation(project(":betterlyrics"))
    implementation(project(":kizzy"))
    implementation(project(":simpmusic"))
    implementation(project(":canvas"))
    implementation("com.github.Kyant0:m3color:2025.4")
    implementation(libs.backdrop)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.server.content.negotiation)
    coreLibraryDesugaring(libs.desugaring)
    implementation(libs.timber)
    implementation("com.github.therealbush:translator:1.1.1")
    implementation("androidx.lifecycle:lifecycle-process:2.10.0")
    implementation("androidx.compose.material3.adaptive:adaptive:1.2.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    testImplementation(libs.junit)
}

// KSP reads the same staged source directory; declare the producer dependency explicitly.
tasks.matching { it.name.startsWith("ksp") }.configureEach {
    dependsOn(prepareVeluneKotlinSources)
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    dependsOn(prepareVeluneKotlinSources)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
        freeCompilerArgs.addAll("-opt-in=kotlin.RequiresOptIn", "-Xcontext-receivers")
    }
}
