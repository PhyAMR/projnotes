pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Onyx's pen SDK. Its HTTPS endpoint uses a Diffie-Hellman key too small for current
        // TLS, so plain HTTP is the only way in; only the three onyxsdk artifacts come from it.
        maven {
            url = uri("http://repo.boox.com/repository/maven-public/")
            isAllowInsecureProtocol = true
            content { includeGroup("com.onyx.android.sdk") }
        }
    }
}
rootProject.name = "projnotes-boox"
include(":app")
