import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("net.fabricmc.fabric-loom") version "1.17.20"
    `maven-publish`
    id("me.modmuss50.mod-publish-plugin") version "2.0.0"
    id("org.jetbrains.kotlin.jvm") version "2.4.10"
    id("com.gradleup.shadow") version "9.2.2"
    java
}

base {
    archivesName.set(property("mod.id").toString())
}

repositories {
    maven("https://pkgs.dev.azure.com/djtheredstoner/DevAuth/_packaging/public/maven/v1") {
        name = "Dev Auth"
    }
    maven("https://maven.meteordev.org/releases") {
        name = "meteor-maven"
    }
    maven("https://repo.hypixel.net/repository/Hypixel/") {
        name = "Hypixel"
    }
    maven("https://maven.teamresourceful.com/repository/maven-public/"){
        name = "Resourceful Config"
    }
    maven("https://maven.terraformersmc.com/") {
        name = "Terraformers (for gui)"
    }
    maven("https://maven.wispforest.io") {
        name = "Owo Lib"
    }
    maven("https://jitpack.io") {
        name = "Jit Pack"
    }
    maven("https://maven.fabricmc.net/") {
        name = "FabricMC"
    }
    maven("https://repo.nea.moe/releases"){
        name = "Nea Repo for Auto Update"
    }

    exclusiveContent {
        forRepository {
            maven {
                url = uri("https://cursemaven.com")
                name = "CurseMaven" // Repository name is often required for exclusiveContent
            }
        }
        filter {
            includeGroup("curse.maven")
        }
        forRepository {
            maven {
                url = uri("https://api.modrinth.com/maven")
                name = "Modrinth"
            }
        }
        filter {
            includeGroup("maven.modrinth")
        }
    }
    mavenCentral()
}

class ModDependencies {
    operator fun get(name: String) = property("deps.$name").toString()
}

val deps = ModDependencies()
val mcVersion = stonecutter.current.version
val maxMcVersion = deps["core.maxMcVersion"]
val fabricKotlinVersion = property("fabric_kotlin_version").toString().trim()
val modMenuVersion = deps["modmenu_version"]
val devAuthVersion = deps["devauth_version"]
val hypixelApiVersion = deps["hypixel_api_version"]
val apacheHttpClientVersion = deps["apache_httpclient_version"]
val apacheHttpCoreVersion = deps["apache_httpcore_version"]
val commonsLoggingVersion = deps["commons_logging_version"]
val commonsCodecVersion = deps["commons_codec_version"]
val lombokVersion = deps["lombok_version"]
val mixinConstraintsVersion = deps["mixinconstraints_version"]
val gsonExtrasVersion = deps["gson_extras_version"]
val hypixelModApiVersion = deps["hypixel_mod_api_version"]
val owoLibVersion = deps["owo_version"]
val resourcefulConfigVersion = deps["resourcefulconfig_version"]
val autoUpdateVersion = deps["autoupdate_version"]
val skyblockerVersion = deps["skyblocker_version"]

group = property("maven_group")!!
val versionNumber = property("mod_version").toString().trim()
val releaseChannel = property("mod_release_channel").toString().trim().ifEmpty { "stable" }.lowercase()

require(releaseChannel in setOf("stable", "rc", "beta", "alpha")) {
    "mod_release_channel must be one of: stable, rc, beta, alpha"
}
val preReleaseNumber = property("mod_prerelease_number").toString().trim().toIntOrNull()
    ?: error("mod_prerelease_number must be a valid integer")

require(preReleaseNumber >= 0) {
    "mod_prerelease_number must be >= 0, got $preReleaseNumber"
}
require(releaseChannel != "stable" || preReleaseNumber == 0) {
    "mod_prerelease_number must be 0 when mod_release_channel is stable, got $preReleaseNumber"
}

val prereleaseSuffix = if (preReleaseNumber == 0) "" else ".$preReleaseNumber"
val semverVersion = if (releaseChannel == "stable") {
    versionNumber
} else {
    "$versionNumber-$releaseChannel$prereleaseSuffix"
}
val jarVersion = "$semverVersion-mc$mcVersion"

// Valid SemVer 2.0.0 with MC build metadata (ignored in Fabric SemanticVersion precedence)
version = "$semverVersion+mc$mcVersion"

val mockitoAgent by configurations.creating

dependencies {
    // Mojang Minecraft dependency (no mappings required for 26.1+)
    minecraft("com.mojang:minecraft:${mcVersion}")

    implementation(project(":api"))
    shadow(project(":api"))
    annotationProcessor(project(":processor"))

    implementation("net.fabricmc:fabric-loader:${deps["fabricLoaderVersion"]}")
    implementation("net.fabricmc.fabric-api:fabric-api:${deps["fabric_api"]}")

    localRuntime("maven.modrinth:hypixel-mod-api:$hypixelModApiVersion")
    runtimeOnly("me.djtheredstoner:DevAuth-fabric:$devAuthVersion")

    implementation("tech.thatgravyboat:skyblock-api:${deps["skyblock_api_version"]}") {
        capabilities { requireCapability("tech.thatgravyboat:skyblock-api-${deps["skyblock_api_platform"]}") }
    }
    include("tech.thatgravyboat:skyblock-api:${deps["skyblock_api_version"]}") {
        capabilities { requireCapability("tech.thatgravyboat:skyblock-api-${deps["skyblock_api_platform"]}") }
    }

    compileOnly("org.jetbrains.kotlin:kotlin-stdlib")
    implementation("net.fabricmc:fabric-language-kotlin:$fabricKotlinVersion")

    implementation("net.hypixel:hypixel-api-transport-apache:$hypixelApiVersion")
    include("net.hypixel:hypixel-api-transport-apache:$hypixelApiVersion")
    include("net.hypixel:hypixel-api-core:$hypixelApiVersion")

    // Apache HTTP Client + all transitive deps — no longer bundled as of 1.21.11
    include("org.apache.httpcomponents:httpclient:$apacheHttpClientVersion")
    include("org.apache.httpcomponents:httpcore:$apacheHttpCoreVersion")
    include("commons-logging:commons-logging:$commonsLoggingVersion")
    include("commons-codec:commons-codec:$commonsCodecVersion")

    implementation("com.teamresourceful.resourcefulconfig:resourcefulconfig-fabric-$resourcefulConfigVersion")

    // Project Lombok
    compileOnly("org.projectlombok:lombok:$lombokVersion")
    annotationProcessor("org.projectlombok:lombok:$lombokVersion")
    testCompileOnly("org.projectlombok:lombok:$lombokVersion")
    testAnnotationProcessor("org.projectlombok:lombok:$lombokVersion")
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockito:mockito-core:5.20.0")
    mockitoAgent("org.mockito:mockito-core:5.20.0") { isTransitive = false }
    testImplementation("org.mockito:mockito-junit-jupiter:5.20.0")
    testRuntimeOnly("org.jetbrains.kotlin:kotlin-stdlib")

    include(implementation("com.moulberry:mixinconstraints:$mixinConstraintsVersion")!!)

    //gson extras for easy type adapters
    implementation("org.danilopianini:gson-extras:$gsonExtrasVersion")
    include("org.danilopianini:gson-extras:$gsonExtrasVersion")

    // Owo Lib for lang features
    implementation("io.wispforest:owo-lib:$owoLibVersion")

    // Auto Update Library
    implementation("moe.nea:libautoupdate:$autoUpdateVersion") {
        exclude(group = "com.google.code.gson")
    }
    shadow("moe.nea:libautoupdate:$autoUpdateVersion") {
        exclude(group = "com.google.code.gson")
    }
}

val compatSkyblocker by sourceSets.creating {
    java.srcDir(rootProject.file("src/compat/skyblocker/java"))
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += output + compileClasspath
}

val compatModmenu by sourceSets.creating {
    java.srcDir(rootProject.file("src/compat/modmenu/java"))
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += output + compileClasspath
}

dependencies {
    "compatSkyblockerCompileOnly"("maven.modrinth:skyblocker-liap:v$skyblockerVersion")
    "compatSkyblockerAnnotationProcessor"(project(":processor"))
    "compatModmenuCompileOnly"("com.terraformersmc:modmenu:$modMenuVersion")
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_25
    }
}

java {
    withSourcesJar()

    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25

    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.processResources {
    inputs.property("version", project.version)
    inputs.property("mcVersion", mcVersion)
    inputs.property("minor_update_notes", rootProject.property("minor_update_notes") as String)

    filesMatching("fabric.mod.json") {
        expand(mapOf(
            "version" to project.version,
            "mod_version" to rootProject.property("mod_version"),
            "mcVersion" to mcVersion,
            "maxMcVersion" to maxMcVersion,
            "minor_update_notes" to rootProject.property("minor_update_notes")
        ))
    }
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("-javaagent:${mockitoAgent.asPath}")
    workingDir = layout.buildDirectory.dir("test-work").get().asFile
    doFirst { workingDir.mkdirs() }
}

tasks.register<Test>("testUnit") {
    useJUnitPlatform {
        includeTags("unit")
    }
    jvmArgs("-javaagent:${mockitoAgent.asPath}")
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    workingDir = layout.buildDirectory.dir("test-work").get().asFile
    doFirst { workingDir.mkdirs() }
}

tasks.jar {
    archiveVersion.set(jarVersion)
    archiveClassifier.set("plain")
}

tasks.named<Jar>("sourcesJar") {
    archiveVersion.set(jarVersion)
}

tasks.shadowJar {
    archiveVersion.set(jarVersion)
    archiveClassifier.set("")

    configurations = listOf(project.configurations.shadow.get())
    from(compatSkyblocker.output, compatModmenu.output)

    relocate("moe.nea.libautoupdate", "com.github.mkram17.bazaarutils.deps.libautoupdate")

    filesMatching("META-INF/services/**") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
    mergeServiceFiles()

    from(rootProject.file("LICENSE")) {
        rename { "${it}_${archiveBaseName.get()}" }
    }
}

tasks.check {
    dependsOn(tasks.named("compatSkyblockerClasses"), tasks.named("compatModmenuClasses"))
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

loom {
    mods {
        maybeCreate("bazaarutils").apply {
            sourceSet(sourceSets.main.get())
            sourceSet(compatSkyblocker)
            sourceSet(compatModmenu)
        }
    }
    runs {
        remove(getByName("server"))
    }
    runConfigs.all {
        generateRunConfig.set(true)
        runDirectory.set(layout.projectDirectory.dir("../../run"))
    }
    nestJars(tasks.shadowJar, configurations.named("include"))
}

publishMods {
    file.set(tasks.shadowJar.get().archiveFile)
    version.set(project.version.toString())

    type = when (releaseChannel) {
        "alpha" -> ALPHA
        "beta", "rc" -> BETA
        else -> STABLE
    }
    modLoaders.add("fabric")
    changelog = rootProject.file("UPDATES.MD").readText()
    displayName = "Bazaar Utils v$semverVersion for $mcVersion"
    dryRun.set(providers.gradleProperty("publishDryRun").map(String::toBoolean).orElse(true))

    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "c4u7nzUZ"
        minecraftVersions.add(mcVersion)

        requires("fabric-api", "resourceful-config", "fabric-language-kotlin", "owo-lib")
        optional("modmenu")
    }
    github {
        accessToken = providers.environmentVariable("GITHUB_TOKEN")
        repository = "mkram17/Bazaar-Utils"
        commitish = "v1.0.0"
        tagName = "v" + project.version.toString()
        type = when (releaseChannel) {
            "alpha" -> ALPHA
            "beta", "rc" -> BETA
            else -> STABLE
        }
    }
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = "1342860"
        minecraftVersions.add(mcVersion)
        // fabric.mod.json declares "environment": "client"
        clientRequired = true
        serverRequired = false
    }
}
