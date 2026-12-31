plugins {
    `java-library`
}

group = rootProject.property("maven_group")!!
val versionNumber = rootProject.property("mod_version").toString().trim()
val releaseChannel = rootProject.property("mod_release_channel").toString().trim().ifEmpty { "stable" }.lowercase()
require(releaseChannel in setOf("stable", "rc", "beta", "alpha")) {
    "mod_release_channel must be one of: stable, rc, beta, alpha"
}
val preReleaseNumber = rootProject.property("mod_prerelease_number").toString().trim().toIntOrNull()
    ?: error("mod_prerelease_number must be a valid integer")
require(preReleaseNumber >= 0) {
    "mod_prerelease_number must be >= 0, got $preReleaseNumber"
}
require(releaseChannel != "stable" || preReleaseNumber == 0) {
    "mod_prerelease_number must be 0 when mod_release_channel is stable, got $preReleaseNumber"
}
val prereleaseSuffix = if (preReleaseNumber == 0) "" else ".$preReleaseNumber"
version = if (releaseChannel == "stable") versionNumber else "$versionNumber-$releaseChannel$prereleaseSuffix"

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/")
}

dependencies {
    compileOnly("org.jspecify:jspecify:1.0.0")
    implementation("com.google.guava:guava:33.4.0-jre")
    implementation("net.fabricmc:fabric-loader:${rootProject.property("deps.fabricLoaderVersion")}")

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.google.testing.compile:compile-testing:0.21.0")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

tasks.test {
    useJUnitPlatform()
}
