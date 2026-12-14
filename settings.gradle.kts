@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenLocal()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenLocal()
        mavenCentral()
        maven("https://repo.opencollab.dev/maven-snapshots")
        maven("https://repo.opencollab.dev/maven-releases")
    }
}

rootProject.name = "PornoHaxRelay"
include(
    ":app",
    ":relay",
    ":pornohax",
    ":Network:codec-query",
    ":Network:codec-rcon",
    ":Network:transport-raknet",
    ":Protocol:bedrock-codec",
    ":Protocol:bedrock-connection",
    ":Protocol:common"
)

project(":relay").projectDir = file("relay")
project(":Network:codec-query").projectDir = file("relay/Network/codec-query")
project(":Network:codec-rcon").projectDir = file("relay/Network/codec-rcon")
project(":Network:transport-raknet").projectDir = file("relay/Network/transport-raknet")
project(":Protocol:bedrock-codec").projectDir = file("relay/Protocol/bedrock-codec")
project(":Protocol:bedrock-connection").projectDir = file("relay/Protocol/bedrock-connection")
project(":Protocol:common").projectDir = file("relay/Protocol/common")
