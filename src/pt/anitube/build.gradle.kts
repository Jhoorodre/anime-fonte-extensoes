import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "Anitube"
    versionCode = 35
    contentWarning = ContentWarning.MIXED
    libVersion = "16"

    source {
        id = 9152952750171112510L
        lang = "pt-BR"
        baseUrl {
            custom("https://www.gashita.info")
        }
    }

    deeplink {
        host("gashita.info")
        host("www.gashita.info")
        host("anitube.vip")
        host("www.anitube.vip")
        path("/..*/..*")
    }
}

android {
    sourceSets {
        named("test") {
            java.directories.clear()
            java.directories.add("test")
            kotlin.directories.clear()
            kotlin.directories.add("test")
        }
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.bundles.common)
    testImplementation(project(":extensions-lib"))
}

tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("UnitTestKotlin") }.configureEach {
    enabled = false
}
