plugins {
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

val sarosVersion: String = (ext.get("sarosVersion") as String?) ?: "17.1.0"
val versionQualifier: String = (ext.get("versionQualifier") as String?) ?: ""
val intellijHome: String? = ext.get("intellijHome") as String?
val intellijSandboxDir: String? = ext.get("intellijSandboxDir") as String?

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

configurations {
    val testConfig by getting {}
    val testImplementation by getting {
        extendsFrom(testConfig)
    }
}

dependencies {
    implementation(project(path = ":saros.core", configuration = "plain"))
    testImplementation(project(path = ":saros.core", configuration = "testing"))

    intellijPlatform {
        if (!intellijHome.isNullOrBlank() && file(intellijHome).isDirectory) {
            local(intellijHome)
        } else {
            intellijIdea("2026.3")
        }
        pluginVerifier()
    }
}

sourceSets {
    main {
        java.srcDirs("src")
        resources.srcDirs("resources", "src")
        resources.exclude("**/*.java")
    }

    test {
        java.srcDirs("test/junit")
    }
}

intellijPlatform {
    projectName = "saros-intellij"
    buildSearchableOptions = false
    if (!intellijSandboxDir.isNullOrBlank()) {
        sandboxContainer = file(intellijSandboxDir)
    }
    pluginConfiguration {
        id = "saros.private"
        name = "Saros"
        version = "$sarosVersion$versionQualifier"
        ideaVersion {
            sinceBuild = "263"
            untilBuild = "263.*"
        }
    }
}

tasks {
    jar {
        manifest {
            attributes(
                mapOf(
                    "Created-By" to "IntelliJ IDEA",
                    "Manifest-Version" to "1.0"
                )
            )
        }
        archiveVersion.set("")

        from(rootProject.file("saros_log4j2.xml"))
        from(rootProject.file("log4j2.xml"))
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }

    test {
        jvmArgs("--add-opens=java.base/java.util.stream=ALL-UNNAMED")
    }

    runIde {
        // set heap size for the test JVM(s)
        minHeapSize = "128m"
        maxHeapSize = "2048m"
        jvmArgs("-Dsaros.debug=true")
    }
}
