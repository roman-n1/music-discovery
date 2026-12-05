pluginManagement {
    repositories {
        // The Portal redirects these KSP artifacts to Central. Avoid the extra hop on fresh runners.
        exclusiveContent {
            forRepository { mavenCentral() }
            filter {
                includeModule("com.google.devtools.ksp", "com.google.devtools.ksp.gradle.plugin")
                includeModule("com.google.devtools.ksp", "symbol-processing-gradle-plugin")
            }
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("androidx(\\..*)?")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "music-discovery"
