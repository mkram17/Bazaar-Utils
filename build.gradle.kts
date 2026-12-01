plugins {
    id("net.fabricmc.fabric-loom") version "1.17.16"
    id("maven-publish")
    id("me.modmuss50.mod-publish-plugin") version "2.0.0"
    `maven-publish`
    java
}

base {
    archivesName.set(property("mod.id").toString())
}

repositories {
    maven {
        name = "Dev Auth"
        url = uri("https://pkgs.dev.azure.com/djtheredstoner/DevAuth/_packaging/public/maven/v1")
    }
    maven {
        name = "meteor-maven"
        url = uri("https://maven.meteordev.org/releases")
    }
    maven {
        name = "Hypixel"
        url = uri("https://repo.hypixel.net/repository/Hypixel/")
    }
    maven {
        name = "YACL"
        url = uri("https://maven.isxander.dev/releases")
    }
    maven {
        name = "Terraformers (for gui)"
        url = uri("https://maven.terraformersmc.com/")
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
group = property("maven_group")!!
val versionNumber = property("mod_version") as String
val releaseChannel = property("mod_release_channel") as String
val preReleaseNumber = property("mod_prerelease_number").toString().toInt()

version = if (preReleaseNumber == 0) {
    "$versionNumber-$releaseChannel+mc$mcVersion"
} else {
    "$versionNumber-$releaseChannel.$preReleaseNumber+mc$mcVersion"
}

dependencies {
    minecraft("com.mojang:minecraft:${mcVersion}")
    implementation("net.fabricmc:fabric-loader:${deps["fabricLoaderVersion"]}")

    implementation("net.fabricmc.fabric-api:fabric-api:${property("deps.fabric_api")}")

    runtimeOnly("me.djtheredstoner:DevAuth-fabric:1.2.1")

    implementation("meteordevelopment:orbit:0.2.4")
    include("meteordevelopment:orbit:0.2.4")

    implementation("net.hypixel:hypixel-api-transport-apache:4.4")
    include("net.hypixel:hypixel-api-transport-apache:4.4")
    include("net.hypixel:hypixel-api-core:4.4")

    // Apache HTTP Client + all transitive deps — no longer bundled as of 1.21.11
    include("org.apache.httpcomponents:httpclient:4.5.14")
    include("org.apache.httpcomponents:httpcore:4.4.16")
    include("commons-logging:commons-logging:1.2")
    include("commons-codec:commons-codec:1.16.0")

    // Config lib and settings screen
    implementation("dev.isxander:yet-another-config-lib:${deps["yacl_version"]}-fabric")

    compileOnly("maven.modrinth:modmenu:${property("modmenu_version")}")

    // Project Lombok
    compileOnly("org.projectlombok:lombok:1.18.46")
    annotationProcessor("org.projectlombok:lombok:1.18.46")
    // Mixin Constraints
    include(implementation("com.moulberry:mixinconstraints:1.0.8")!!)

    //gson extras for easy type adapters
    implementation("org.danilopianini:gson-extras:3.3.0")
    include("org.danilopianini:gson-extras:3.3.0")
    // Skyblocker for compatibility
    compileOnly("maven.modrinth:skyblocker-liap:v${deps["skyblocker_version"]}")
}

val buildtimeInjectionTask = tasks.register<com.github.mkram17.bazaarutils.build.BuildtimeInjectionTask>("processInitAnnotations") {
    group = "build"
    description = "Scans for @RunOnInit @RegisterWidget annotations and injects method calls into their respective methods."
    // This task should run after compileJava
    dependsOn(tasks.compileJava)
    // The input is the output directory of the compileJava task
    classesDir.set(tasks.compileJava.get().destinationDirectory)
}

tasks {
    classes {
        dependsOn(buildtimeInjectionTask)
    }

    processResources {
        inputs.property("version", project.version)
        inputs.property("mcVersion", mcVersion)
        inputs.property("maxMcVersion", maxMcVersion)
        inputs.property("fabricLoaderVersion", deps["fabricLoaderVersion"])
        inputs.property("major_update_notes", rootProject.property("major_update_notes") as String)

        filesMatching("fabric.mod.json") {
            expand(mapOf(
                "version" to project.version,
                "mod_version" to rootProject.property("mod_version"),
                "mcVersion" to mcVersion,
                "maxMcVersion" to maxMcVersion,
                "fabricLoaderVersion" to deps["fabricLoaderVersion"],
                "major_update_notes" to rootProject.property("major_update_notes")
            ))
        }
    }

    jar {
        from("LICENSE"){
            rename { "${it}_${archiveBaseName.get()}" }
        }
    }
}
loom {
    runConfigs.all {
        ideConfigGenerated(true) // Run configurations are not created for subprojects by default
        runDir = "../../run" // Use a shared run folder and create separate worlds
    }
}
java {
    withSourcesJar()
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

publishMods {
    version.set(project.version.toString())
    file.set(tasks.jar.get().archiveFile)
    type.set(if(releaseChannel == "alpha") ALPHA else STABLE)
    modLoaders.add("fabric")
    changelog.set(rootProject.file("UPDATES.MD").readText())
    displayName = if (preReleaseNumber == 0) {
        "Bazaar Utils v$versionNumber-$releaseChannel for $mcVersion"
    } else {
        "Bazaar Utils v$versionNumber-$releaseChannel.$preReleaseNumber for $mcVersion"
    }
    dryRun.set(providers.gradleProperty("publishDryRun").map(String::toBoolean).orElse(false))

    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "c4u7nzUZ"
        minecraftVersions.add(mcVersion)

        requires("fabric-api", "yacl")
        optional("modmenu")
    }
    github {
        accessToken = providers.environmentVariable("GITHUB_TOKEN")
        repository = "mkram17/Bazaar-Utils"
        commitish = providers.environmentVariable("RELEASE_COMMIT").getOrElse("modern")
        tagName = "v" + project.version.toString()
        type = STABLE
    }
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = "1342860"
        minecraftVersions.add(mcVersion)
        client = true
        server = false
    }
}

// Export resolved public release settings for the Actions summary, without credentials.
tasks.register("writePublishMetadata") {
    group = "publishing"
    description = "Writes release details for the GitHub Actions publishing summary."
    val publishing = project.extensions.getByType<me.modmuss50.mpp.ModPublishExtension>()
    val metadataFile = layout.buildDirectory.file("publish-metadata.json")
    outputs.file(metadataFile)
    outputs.upToDateWhen { false }

    doLast {
        val destinations = publishing.platforms.map { destination ->
            val details = linkedMapOf<String, Any?>(
                "name" to destination.name,
                "releaseType" to destination.type.get().name,
                "version" to destination.version.get(),
                "displayName" to destination.displayName.get(),
                "modLoaders" to destination.modLoaders.get(),
                "artifact" to destination.file.get().asFile.relativeTo(rootDir).invariantSeparatorsPath,
                "additionalFiles" to destination.additionalFiles.files.map { it.relativeTo(rootDir).invariantSeparatorsPath }
            )
            when (destination) {
                is me.modmuss50.mpp.platforms.github.GithubOptions -> {
                    details["repository"] = destination.repository.get()
                    details["tag"] = destination.tagName.get()
                    details["commit"] = destination.commitish.get()
                }
                is me.modmuss50.mpp.platforms.modrinth.ModrinthOptions -> {
                    details["projectId"] = destination.projectId.get()
                    details["minecraftVersions"] = destination.minecraftVersions.get()
                    details["dependencies"] = destination.dependencies.get().map {
                        mapOf("id" to it.id.orNull, "slug" to it.slug.orNull, "version" to it.version.orNull, "type" to it.type.get().name)
                    }
                }
                is me.modmuss50.mpp.platforms.curseforge.CurseforgeOptions -> {
                    details["projectId"] = destination.projectId.get()
                    details["minecraftVersions"] = destination.minecraftVersions.get()
                    details["client"] = destination.client.orNull
                    details["server"] = destination.server.orNull
                    details["dependencies"] = destination.dependencies.get().map {
                        mapOf("slug" to it.slug.get(), "type" to it.type.get().name)
                    }
                }
            }
            details
        }
        val metadata = mapOf(
            "minecraftVersion" to mcVersion.toString(),
            "version" to publishing.version.get(),
            "displayName" to publishing.displayName.get(),
            "channel" to releaseChannel,
            "javaVersion" to java.toolchain.languageVersion.get().asInt(),
            "changelog" to publishing.changelog.get(),
            "majorUpdateNotes" to rootProject.property("major_update_notes").toString(),
            "destinations" to destinations
        )
        metadataFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(metadata)))
        }
    }
}
