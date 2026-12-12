import com.android.build.api.variant.ApplicationVariant

plugins {
    id("com.android.application")
    kotlin("plugin.serialization") version "2.4.0"
    kotlin("plugin.compose") version "2.4.0"
}

android {
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.aebrer.kleb"
        minSdk = 21
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1"
        ndk {
            abiFilters.clear()
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64"))
        }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
        }
        create("nouserlib") { // same as release, but does not allow the user to provide a library
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
        }
        debug {
            // "normal" debug has minify for smaller APK to fit the GitHub 25 MB limit when zipped
            // and for better performance in case users want to install a debug APK
            isMinifyEnabled = true
            isJniDebuggable = false
            applicationIdSuffix = ".debug"
        }
        create("runTests") { // build variant for running tests on CI that skips tests known to fail
            isMinifyEnabled = false
            isJniDebuggable = false
        }
        create("debugNoMinify") { // for faster builds in IDE
            isDebuggable = true
            isMinifyEnabled = false
            isJniDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".debug"
            //isDefault = true // would be nice as default, but breaks unit test handling in Android Studio
        }

        androidComponents.onVariants { variant: ApplicationVariant ->
            if (variant.buildType == "debug") {
                // got a little too big for GitHub after some dependency upgrades, so we remove the largest dictionary
                variant.androidResources.ignoreAssetsPatterns = listOf("main_ro.dict")
                variant.proguardFiles = emptyList()
                //noinspection ProguardAndroidTxtUsage we intentionally use the "normal" file here
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/dontoptimize.pro"))
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/proguard-rules.pro"))
            }
            variant.outputs.forEach { output ->
                if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                    output.outputFileName = "kleb_${defaultConfig.versionName}-${variant.buildType}.apk"
                }
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        compose = true
    }

    // kleb (issue 16): default model weights staged by tools/fetch_weights.py
    // (wired to preBuild below; the staging dir is gitignored). Shipped as the
    // asset "models/Qwen3-0.6B-Q4_K_M.gguf" plus the attribution package
    // (NOTICE + Apache-2.0 text), extracted to filesDir on first use.
    sourceSets {
        getByName("main") {
            assets.srcDir("weights")
        }
    }
    androidResources {
        // The GGUF is quantized weights — incompressible; storing it plain
        // avoids burning CPU on both sides of every build/install.
        noCompress += "gguf"
    }

    externalNativeBuild {
        ndkBuild {
            path = File("src/main/jni/Android.mk")
        }
    }
    ndkVersion = "28.2.13676358"

    packaging {
        jniLibs {
            // shrinks APK by 3 MB, zipped size unchanged
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // see https://github.com/HeliBorg/HeliBoard/issues/477
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    namespace = "helium314.keyboard.latin"
    lint {
        abortOnError = true
    }
}

// kleb: upstream marks known-failing tests (names ending in "Fails", documenting
// upstream bugs/limitations such as HeliBoard#214) and skips them in CI via the
// runTests build type's guard. AGP 9.1.1 generates no unit-test task for custom
// build types (testRunTestsUnitTest does not exist), so kleb excludes those
// tests from testDebugUnitTest instead, keeping vendored test files
// byte-identical to upstream.
// XLinkTest is a network-dependent checker of upstream's doc ecosystem: it
// scans ../README.md (kleb's research doc, whose prose trips its naive link
// regex), checks links in vendored upstream docs (one is dead:
// roccobot.github.io/HeliBoard-RLM), and hits Codeberg/GitHub on every run.
// It is not a check of kleb code — revisit if kleb adopts its own doc-link
// strategy.
// kleb (issue 16): fetch + verify the default model weights before any build
// consumes assets. The script self-skips when the staged file is present and
// its hash matches, and fails loudly otherwise (issue 12 decision record).
val fetchDefaultWeights by tasks.registering(Exec::class) {
    group = "kleb"
    description = "Fetch and verify the default model weights into app/weights (issue 16)"
    commandLine("python3", rootDir.resolve("tools/fetch_weights.py").absolutePath)
}
tasks.named("preBuild") {
    dependsOn(fetchDefaultWeights)
}

tasks.withType<Test>().configureEach {
    // The vendored async-dictionary coroutines throw NPEs on the test worker's
    // dispatcher threads at the 512m default heap — on CI that hung the test
    // task in silence for ~53 min (run 48858957088). 2g is free headroom on a
    // 16 GB runner and stabilized the suite locally (round-3 review).
    maxHeapSize = "2g"
    // Per-test progress: without it a hung test task is indistinguishable from
    // a slow one — the last "passed" line pinpoints the hang (three CI runs
    // ended in total silence).
    testLogging {
        events("passed", "failed", "skipped")
    }
    if (name == "testDebugUnitTest") {
        filter {
            excludeTestsMatching("helium314.keyboard.CharacterIteratorTest.lastGraphemeFails")
            excludeTestsMatching("helium314.keyboard.CharacterIteratorTest.firstGraphemeFails")
            excludeTestsMatching("helium314.keyboard.latin.StringUtilsTest.detectEmojiAtStartFails")
            excludeTestsMatching("helium314.keyboard.latin.InputLogicTest.insertLetterIntoWordHangulFails")
            excludeTestsMatching("helium314.keyboard.XLinkTest")
        }
    }
}

dependencies {
    // androidx
    implementation("androidx.core:core-ktx:1.17.0") // 1.18.0 requires minSdk 23
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.autofill:autofill:1.3.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    // kotlin
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    // compose
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.11.01")) // newer requires minSdk 23
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    "debugNoMinifyImplementation"("androidx.compose.ui:ui-tooling")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("sh.calvin.reorderable:reorderable:3.1.0") // for easier re-ordering
    implementation("com.github.skydoves:colorpicker-compose:1.1.3") // for user-defined colors, newer requires minSdk 23

    // test
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.mockito:mockito-core:5.23.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.test:runner:1.7.0")
    testImplementation("androidx.test:core:1.7.0")
}
