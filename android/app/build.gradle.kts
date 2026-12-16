import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.krul.idlebox"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.krul.idlebox"
        minSdk = 26
        targetSdk = 35
        // a versão vem da tag do GitHub (ex.: v0.4.0 -> 0.4.0 / código 400)
        val appVersion = (project.findProperty("appVersion") as String?) ?: "0.4.0"
        val (ma, mi, pa) = (appVersion.split(".") + listOf("0", "0", "0")).map { p -> p.filter { it.isDigit() }.ifEmpty { "0" }.toInt() }
        versionCode = ma * 10000 + mi * 100 + pa
        versionName = appVersion
    }

    signingConfigs {
        // chave fixa (secret do GitHub). Toda versão precisa da MESMA chave, senão o Android recusa a atualização.
        create("idlebox") {
            val ks = System.getenv("IDLEBOX_KEYSTORE")
            if (ks != null && File(ks).exists()) {
                storeFile = File(ks)
                storePassword = System.getenv("IDLEBOX_KEYSTORE_PASS")
                keyAlias = "krulidle" // apelido gravado dentro da chave: não mudar
                keyPassword = System.getenv("IDLEBOX_KEYSTORE_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = if (System.getenv("IDLEBOX_KEYSTORE") != null) signingConfigs.getByName("idlebox") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false }
    testOptions { unitTests.isReturnDefaultValues = true }
    // o changelog/changelog.json do repositório vai junto no APK (tela de Novidades)
    sourceSets { getByName("main") { assets.srcDirs("../../changelog") } }
}

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
    testImplementation("junit:junit:4.13.2")
}
