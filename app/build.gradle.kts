plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.alideniz.adtfiles"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.alideniz.adtfiles"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "2.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("int", "BUILD_NUMBER", System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("ADT_KEYSTORE_PATH") ?: "adtfiles.jks")
            storePassword = System.getenv("ADT_KEYSTORE_PASSWORD") ?: "adtmusic123"
            keyAlias = System.getenv("ADT_KEY_ALIAS") ?: "adtmusic"
            keyPassword = System.getenv("ADT_KEY_PASSWORD") ?: "adtmusic123"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        // Asıl uygulamanın yanına ayrı kurulan deneme sürümü: verisi ve adı ayrıdır, hiçbir yerde yayınlanmaz.
        create("deneme") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".deneme"
            versionNameSuffix = "-TEST"
        }
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
            )
        }
        jniLibs { useLegacyPackaging = true }
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.maxHeapSize = "3g"
                // Ekran testleri PNG'leri app/build/shots altına yazar (yalnızca kayıt, karşılaştırma yok).
                it.systemProperty("roborazzi.test.record", "true")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                // Robolectric'in ve 7-Zip'in yerel kitaplıkları aynı süreçte çakışıyor: her sınıf ayrı JVM'de.
                it.setForkEvery(1)
                it.testLogging {
                    events("passed", "failed", "skipped", "standardOut")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
            }
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.3")

    // Compose (Material yok: tüm bileşenler ADT tasarım diliyle sıfırdan çizildi)
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Görsel/video küçük resimleri
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")

    // Arşiv motorları
    // 7-Zip (p7zip 16.02): 7z, zip, rar, rar5, iso, cab, arj, lzh, chm, wim, dmg, cpio, rpm, deb, xar, img… aç; 7z/zip/tar/gz/bz2 oluştur
    implementation("com.sorrowblue.sevenzipjbinding:7-Zip-JBinding-4Android:16.02-2.03.1")
    // ZIP: AES-256 şifreleme, bölünmüş zip, düzenleme
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    // tar, gz, bz2, xz, lz4, zstd, lzma, Z, ar, cpio
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
    implementation("com.github.luben:zstd-jni:1.5.6-9@aar")

    // ------------------------------------------------------------------ testler (APK'ya girmez)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.40.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.40.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    // Android sürümlerinin .so dosyaları JVM'de yüklenmez: aynı motorların masaüstü sürümleri.
    testImplementation("com.github.luben:zstd-jni:1.5.6-9")
    testRuntimeOnly("net.sf.sevenzipjbinding:sevenzipjbinding:16.02-2.01")
    testRuntimeOnly("net.sf.sevenzipjbinding:sevenzipjbinding-all-linux:16.02-2.01")
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.sorrowblue.sevenzipjbinding")
}
