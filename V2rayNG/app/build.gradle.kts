import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.FilterConfiguration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.jaredsburrows.license")
}

android {
    namespace = "com.v2ray.ang"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    // Match CI by default: the NDK strips jniLibs, so its version affects APK bytes.
    // Keep the override for builds that intentionally select a different NDK.
    ndkVersion = providers.gradleProperty("NDK_VERSION").getOrElse("30.0.16248370")

    defaultConfig {
        applicationId = "com.v2ray.ang"
        minSdk = 26
        targetSdk = 37
        versionCode = 765
        versionName = "2.4.5"

        val abiFilterList = providers.gradleProperty("ABI_FILTERS").orNull?.split(';')
        splits {
            abi {
                isEnable = true
                reset()
                if (!abiFilterList.isNullOrEmpty()) {
                    include(*abiFilterList.toTypedArray())
                } else {
                    include(
                        "arm64-v8a",
                        "armeabi-v7a",
                        "x86_64",
                        "x86"
                    )
                }
                isUniversalApk = abiFilterList.isNullOrEmpty()
            }
        }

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

    flavorDimensions.add("distribution")
    productFlavors {
        create("fdroid") {
            dimension = "distribution"
            applicationIdSuffix = ".fdroid"
        }
        create("playstore") {
            dimension = "distribution"
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add("libs")
        }
    }

    // Every Netty module jar carries its own META-INF/INDEX.LIST and
    // META-INF/io.netty.versions.properties. Neither is used at runtime on Android, and keeping
    // more than one copy of either aborts mergePlaystoreDebugJavaResource.
    packaging {
        resources {
            excludes += listOf(
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties"
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf(
            "en",
            "zh-rCN",
            "zh-rTW",
            "vi",
            "ru",
            "fa",
            "ar",
            "az",
            "bn",
            "bqi-rIR",
            "pt-rBR"
        )
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
            // Treat Jupiter discovery warnings as failures: JUnit 4 failed on an invalid @Test
            // method, such as one that returns a value, while Jupiter only warns and skips it.
            // The key is @API(status = EXPERIMENTAL) in JUnit 6; after a JUnit upgrade, check
            // that a temporary `@Test fun probe() = 1` still fails the unit test task.
            it.systemProperty("junit.platform.discovery.issue.severity.critical", "WARNING")
        }
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

androidComponents {
    onVariants { variant ->
        val isFdroid = variant.productFlavors.any { it.first == "distribution" && it.second == "fdroid" }
        val distribution = if (isFdroid) "F-Droid" else "Play Store"
        checkNotNull(variant.buildConfigFields) { "BuildConfig must be enabled for ${variant.name}" }.put(
            "DISTRIBUTION",
            BuildConfigField("String", "\"$distribution\"", null)
        )
        val distributionSuffix = if (isFdroid) "-fdroid" else ""
        val abiVersionCodes = mapOf(
            "armeabi-v7a" to 2, "arm64-v8a" to 1, "x86" to 4, "x86_64" to 3, "universal" to 0
        )

        variant.outputs.forEach { output ->
            val abi = output.filters.firstOrNull { it.filterType == FilterConfiguration.FilterType.ABI }
                ?.identifier ?: "universal"
            output.outputFileName.set(output.versionName.map { versionName ->
                "v2rayNG_${versionName}${distributionSuffix}_${abi}.apk"
            })

            val abiVersionCode = abiVersionCodes[abi] ?: return@forEach
            val baseVersionCode = output.versionCode.get()
            // Preserve the published version-code ranges for in-place updates.
            output.versionCode.set(
                if (isFdroid) 5_000_000 + 100 * baseVersionCode + abiVersionCode
                else 4_000_000 + baseVersionCode
            )
        }
    }
}

dependencies {
    // Core Libraries
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    // Bundled netty-websocket-proxy client, compiled into the app and driven in process by
    // com.v2ray.ang.core.WebSocketProxyManager for the SOCKS-N protocol. Android has no java
    // launcher, so the jars listed in the distribution manifest Class-Path are added here
    // instead of being run by bin/start-local-wc-proxy.sh.
    // gson-2.8.9 is dropped because libs.versions.toml provides a newer gson, and
    // junit-4.13.1 / hamcrest-core-1.3 because the test source set owns JUnit.
    // log4j-core is dropped because its DateTypeConverter uses MethodHandle.invoke, which cannot
    // be dexed below API 26 while this app declares a lower minSdk. The bundled client is
    // switched to Netty's java.util.logging backend, routed to logcat, so log4j-api,
    // log4j-slf4j-impl, and the LMAX Disruptor they need are dropped with it, as is slf4j-api:
    // the client logs only through Netty's InternalLogger, and nothing else in this app uses
    // slf4j. The two netty-transport-native-epoll jars ship glibc Linux .so files that Android
    // cannot load, so they are dropped and the transport falls back to NIO.
    implementation(
        fileTree(
            mapOf(
                "dir" to "libs/netty-websocket-proxy",
                "include" to listOf(
                    "netty-websocket-proxy-1.3.5.jar",
                    "netty-common-4.2.19.Final.jar",
                    "netty-buffer-4.2.19.Final.jar",
                    "netty-transport-4.2.19.Final.jar",
                    "netty-resolver-4.2.19.Final.jar",
                    "netty-codec-base-4.2.19.Final.jar",
                    "netty-codec-http-4.2.19.Final.jar",
                    "netty-codec-compression-4.2.19.Final.jar",
                    "netty-codec-socks-4.2.19.Final.jar",
                    "netty-handler-4.2.19.Final.jar",
                    "netty-transport-native-unix-common-4.2.19.Final.jar",
                    "netty-transport-classes-epoll-4.2.19.Final.jar",
                    "bcprov-jdk18on-1.86.jar",
                    "tink-1.18.0.jar",
                    "protobuf-java-4.28.2.jar",
                    "jsr305-3.0.2.jar",
                    "commons-cli-1.4.jar"
                )
            )
        )
    )

    // AndroidX Core Libraries
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)

    // Compose Libraries
    implementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coil.compose)

    debugImplementation(libs.androidx.compose.ui.tooling)

    // Data and Storage Libraries
    implementation(libs.mmkv.static)
    implementation(libs.gson)
    implementation(libs.okhttp)

    // Reactive and Utility Libraries
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    // QR Code: CameraX + ZXing
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.compose)
    implementation(libs.core) // zxing core

    // AndroidX Lifecycle and Architecture Components
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.compose)

    // Background Task Libraries
    implementation(libs.work.runtime.ktx)
    implementation(libs.work.multiprocess)

    // Reorderable list
    implementation(libs.reorderable)

    // Testing Libraries
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
}
