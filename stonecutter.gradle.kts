plugins {
    id("dev.kikugie.stonecutter")
}
stonecutter active "26.2"

val modVersion = property("mod_version").toString().trim()
val modReleaseChannel = property("mod_release_channel").toString().trim().ifEmpty { "stable" }.lowercase()
require(modReleaseChannel in setOf("stable", "rc", "beta", "alpha")) {
    "mod_release_channel must be one of: stable, rc, beta, alpha"
}
val modPrereleaseNumber = property("mod_prerelease_number").toString().trim().toIntOrNull()
    ?: error("mod_prerelease_number must be a valid integer")
require(modPrereleaseNumber >= 0) {
    "mod_prerelease_number must be >= 0, got $modPrereleaseNumber"
}
require(modReleaseChannel != "stable" || modPrereleaseNumber == 0) {
    "mod_prerelease_number must be 0 when mod_release_channel is stable, got $modPrereleaseNumber"
}

val prereleaseSuffix = if (modPrereleaseNumber == 0) "" else ".$modPrereleaseNumber"
val modSemverVersion = if (modReleaseChannel == "stable") {
    modVersion
} else {
    "$modVersion-$modReleaseChannel$prereleaseSuffix"
}

extra["modReleaseChannel"] = modReleaseChannel
extra["modSemverVersion"] = modSemverVersion
