plugins {
    java
}

group = "dev.regioninterception"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.enginehub.org/repo/")
    maven("https://repo.extendedclip.com/releases/")
}

dependencies {
    // Версия Paper API задаётся в gradle.properties
    compileOnly("io.papermc.paper:paper-api:${property("paperApiVersion")}")
    // WorldGuard/WorldEdit тянут жёсткие версии Guava/Gson/fastutil, которые конфликтуют
    // с Paper, поэтому подключаем их без транзитивных зависимостей.
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.14") { isTransitive = false }
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.14") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-bukkit:7.3.9") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-core:7.3.9") { isTransitive = false }
    compileOnly("me.clip:placeholderapi:2.11.6") { isTransitive = false }
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.processResources {
    filteringCharset = "UTF-8"
    // Подстановка версии только в plugin.yml (config.yml и messages.yml не трогаем)
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}
