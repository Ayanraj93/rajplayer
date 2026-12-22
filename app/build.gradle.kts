import java.security.KeyStore
import java.security.MessageDigest
plugins {
    id("com.android.application")
}

android {
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    namespace = "com.raj.rajplayer"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.raj.rajplayer"
        minSdk = 28
        targetSdk = 35
        versionCode = 18
        versionName = "1.4-media3"
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "rajplayer123"
            keyAlias = "rajplayer"
            keyPassword = "rajplayer123"
        }
    }


    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        prefab = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    ndkVersion = "27.2.12479018"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation("com.google.android.gms:play-services-ads:23.6.0")
    implementation("androidx.work:work-runtime:2.9.1")
    val media3Version = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-decoder-av1:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3Version")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    // LGPL LAME 3.100 Prefab package; built for Android native ABIs.
    implementation("com.fpliu.ndk.pkg.prefab.android.21:lame:3.100")
    implementation("com.google.mlkit:translate:17.0.3")
}


// Auto-inject XOR-obfuscated SHA-256 of active signing keystore into SigLockData.kt before compile
val sigKsFile = file("debug.keystore")
val sigOutFile = file("src/main/java/com/raj/rajplayer/SigLockData.kt")
val generateSigLock = tasks.register("generateSigLock") {
    doLast {
        val bytes: IntArray = if (sigKsFile.exists()) {
            val ks: KeyStore = try {
                KeyStore.getInstance(sigKsFile, "rajplayer123".toCharArray())
            } catch (_: Exception) {
                KeyStore.getInstance("JKS").also { store ->
                    sigKsFile.inputStream().use { input ->
                        store.load(input, "rajplayer123".toCharArray())
                    }
                }
            }
            val alias: String? = when {
                ks.containsAlias("rajplayer") -> "rajplayer"
                ks.aliases().hasMoreElements() -> ks.aliases().nextElement()
                else -> null
            }
            if (alias != null) {
                val cert = ks.getCertificate(alias)
                val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                IntArray(digest.size) { i -> (digest[i].toInt() and 0xFF) xor ((0x5A + i * 13) and 0xFF) }
            } else IntArray(0)
        } else IntArray(0)
        val arrLiteral = bytes.joinToString(", ")
        sigOutFile.writeText(
            "package com.raj.rajplayer\n\n" +
            "internal object SigLockData {\n" +
            "    val MASKED: IntArray = intArrayOf($arrLiteral)\n" +
            "    const val BASE: Int = 0x5A\n" +
            "    const val STEP: Int = 13\n" +
            "}\n"
        )
    }
}
tasks.matching { it.name == "preBuild" || (it.name.startsWith("compile") && it.name.endsWith("Kotlin")) }.configureEach {
    dependsOn(generateSigLock)
}
