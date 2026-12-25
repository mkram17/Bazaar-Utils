plugins {
    `java-library`
}

group = rootProject.property("maven_group")!!
version = rootProject.property("mod_version").toString().trim()

repositories {
    mavenCentral()
}

dependencies {
    compileOnlyApi("org.jspecify:jspecify:1.0.0")
}

java {
    withSourcesJar()

    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}
