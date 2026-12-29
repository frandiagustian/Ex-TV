import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.extv.player"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.extv.player"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = "1.0.9"
    }

    signingConfigs {
        create("release") {
            storeFile = file("../extv-release.jks")
            storePassword = "extv2026"
            keyAlias = "extv"
            keyPassword = "extv2026"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    androidResources {
        ignoreAssetsPattern = "channels.m3u"
    }

    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.leanback:leanback:1.0.0")

    // Media3 ExoPlayer for HLS / DASH / Live TV streams
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
}

val encryptBundledChannels = tasks.register("encryptBundledChannels") {
    val srcFile = file("src/main/assets/channels.m3u")
    val outFile = file("src/main/assets/channels.enc")
    inputs.file(srcFile)
    outputs.file(outFile)
    doLast {
        if (!srcFile.exists()) return@doLast
        val seed = "ExTv-Secret-Vault-2026!A"
        val cert = "cbdf4195997ba8f6bb6610f0af3edc5270c47aa6c2449aaeb4bc1bfcc4e2f7d8"
        val material = "$seed|com.extv.player|$cert"
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        val key = SecretKeySpec(keyBytes, "AES")
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(srcFile.readBytes())
        outFile.writeBytes(iv + encrypted)
    }
}

tasks.named("preBuild").configure {
    dependsOn(encryptBundledChannels)
}
