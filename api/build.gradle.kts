plugins {
    `java-library`
    `maven-publish`
}

base {
    archivesName.set("bazaarutils-api")
}

group = rootProject.property("maven_group")!!
version = rootProject.extra["modSemverVersion"] as String

repositories {
    mavenCentral()
}

dependencies {
    compileOnlyApi("org.jspecify:jspecify:1.0.0")
    compileOnlyApi("org.jetbrains:annotations:26.0.2")
}

java {
    withSourcesJar()

    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.processResources {
    val apiVersion = project.version.toString()
    inputs.property("version", apiVersion)

    filesMatching("fabric.mod.json") {
        expand(mapOf("version" to apiVersion))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            artifactId = "bazaarutils-api"
            from(components["java"])
        }
    }
}
