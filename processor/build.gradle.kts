plugins {
    `java-library`
}

group = rootProject.property("maven_group")!!
version = rootProject.property("mod_version").toString().trim()

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/")
}

dependencies {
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
