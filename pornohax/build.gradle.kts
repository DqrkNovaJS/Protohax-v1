plugins {
    id("java-library")
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    implementation(project(":relay"))
    api(project(":Protocol:bedrock-codec"))
    api(project(":Protocol:bedrock-connection"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.github._0x9fff00.leveldb:leveldb:0.10.2")
}

kotlin { jvmToolchain(17) }
