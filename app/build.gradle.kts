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

    val relKsFile = file("release.jks")
    val relStorePass = System.getenv("RELEASE_STORE_PASSWORD") ?: ""
    val relKeyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: ""
    val relKeyPass = System.getenv("RELEASE_KEY_PASSWORD") ?: ""
    val hasPrivateReleaseKey = relKsFile.exists() && relStorePass.isNotEmpty() && relKeyAlias.isNotEmpty() && relKeyPass.isNotEmpty()

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "rajplayer123"
            keyAlias = "rajplayer"
            keyPassword = "rajplayer123"
        }
        if (hasPrivateReleaseKey) {
            create("release") {
                storeFile = relKsFile
                storePassword = relStorePass
                keyAlias = relKeyAlias
                keyPassword = relKeyPass
            }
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
            signingConfig = if (hasPrivateReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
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
val sigRelFile = file("release.jks")
val sigRelPass = System.getenv("RELEASE_STORE_PASSWORD") ?: ""
val sigRelAlias = System.getenv("RELEASE_KEY_ALIAS") ?: ""
val usePrivateSigKey = sigRelFile.exists() && sigRelPass.isNotEmpty() && sigRelAlias.isNotEmpty()
val sigKsFile = if (usePrivateSigKey) sigRelFile else file("debug.keystore")
val sigKsPass = if (usePrivateSigKey) sigRelPass else "rajplayer123"
val sigKsAlias = if (usePrivateSigKey) sigRelAlias else "rajplayer"
val sigOutFile = file("src/main/java/com/raj/rajplayer/SigLockData.kt")
val generateSigLock = tasks.register("generateSigLock") {
    doLast {
        val bytes: IntArray = if (sigKsFile.exists()) {
            val ks: KeyStore = try {
                KeyStore.getInstance(sigKsFile, sigKsPass.toCharArray())
            } catch (_: Exception) {
                try {
                    KeyStore.getInstance("PKCS12").also { store ->
                        sigKsFile.inputStream().use { input -> store.load(input, sigKsPass.toCharArray()) }
                    }
                } catch (_: Exception) {
                    KeyStore.getInstance("JKS").also { store ->
                        sigKsFile.inputStream().use { input -> store.load(input, sigKsPass.toCharArray()) }
                    }
                }
            }
            val alias: String? = when {
                ks.containsAlias(sigKsAlias) -> sigKsAlias
                ks.aliases().hasMoreElements() -> ks.aliases().nextElement()
                else -> null
            }
            if (alias != null) {
                val cert = ks.getCertificate(alias)
                val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                println("SigLockData locked to ${sigKsFile.name} (alias=$alias)")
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
