plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.pornohax.client"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.pornohax.client"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.4.5"
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            // R8: quita codigo/recursos que no se usan (Compose icons, netty, log4j, jackson...)
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Firmado con la clave debug para poder instalarlo directo
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Solo idiomas que usa la app (las librerias traen ~80 idiomas)
    androidResources {
        localeFilters += listOf("en", "es")
    }

    packaging {
        resources {
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
            excludes += "META-INF/DEPENDENCIES"
            excludes += "META-INF/LICENSE*"
            excludes += "META-INF/NOTICE*"
            excludes += "META-INF/License*"
            excludes += "META-INF/NOTICE"
            excludes += "META-INF/AL2.0"
            excludes += "META-INF/LGPL2.1"
            excludes += "META-INF/licenses/**"
            excludes += "META-INF/versions/**"
            excludes += "META-INF/*.md"
            excludes += "META-INF/*.txt"
            excludes += "**/module-info.class"
            excludes += "DebugProbesKt.bin"
            excludes += "kotlin-tooling-metadata.json"
            excludes += "META-INF/*.kotlin_module"
            excludes += "META-INF/maven/**"
            excludes += "META-INF/proguard/**"
            excludes += "META-INF/native-image/**"
            excludes += "**/*.proto"
            excludes += "**/*.kotlin_builtins"
            excludes += "**/*.kotlin_metadata"
            pickFirsts += "META-INF/**"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.minecraft.auth)
    implementation(libs.okhttp)
    implementation(project(":relay"))
    implementation(project(":pornohax"))
    implementation(project(":Protocol:bedrock-codec"))
}
