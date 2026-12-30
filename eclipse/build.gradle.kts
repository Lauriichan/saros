import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

plugins {
    id("saros.gradle.eclipse.plugin")
}

val versionQualifier = ext.get("versionQualifier") as String
val eclipseVersionNr = ext.get("eclipseVersion") as String

configurations {
    val testConfig = getByName("testConfig")
    getByName("testImplementation") {
        extendsFrom(testConfig)
    }
}

sarosEclipse {
    manifest = file("META-INF/MANIFEST.MF")
    excludeManifestDependencies = listOf("saros.core", "org.junit", "org.eclipse.gef")
    isAddPdeNature = true
    isCreateBundleJar = true
    isAddDependencies = true
    pluginVersionQualifier = versionQualifier
    eclipseVersion = eclipseVersionNr
}

sourceSets {
    main {
        java.srcDirs("src", "ext-src")
        resources.srcDirs("src")
        resources.exclude("**/*.java")
    }
    test {
        java.srcDirs("test/junit")
    }
}

dependencies {
    implementation(project(":saros.core"))

    testImplementation(project(path = ":saros.core", configuration = "testing"))
}

tasks {

    test {
        jvmArgs("--add-opens=java.base/java.nio.charset=ALL-UNNAMED")
    }

    val buildTimestampQualifier =
        ZonedDateTime.now(ZoneOffset.UTC)
            .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))

    val manifestVersionRegex =
        Regex("(?m)^(Bundle-Version:\\s*([0-9]+\\.[0-9]+\\.[0-9]+))(?:\\.[^\\r\\n]+)?\\s*$")
    val baseBundleVersion =
        manifestVersionRegex.find(file("META-INF/MANIFEST.MF").readText(Charsets.UTF_8))
            ?.groupValues?.get(2)
            ?: error("Could not determine Bundle-Version from eclipse/META-INF/MANIFEST.MF")
    val stampedBundleVersion = "$baseBundleVersion.$buildTimestampQualifier"

    val stampedManifestFile = layout.buildDirectory.file("generated-manifest/MANIFEST.MF")

    val generateStampedManifest =
        register("generateStampedManifest") {
            inputs.file("META-INF/MANIFEST.MF")
            outputs.file(stampedManifestFile)
            outputs.upToDateWhen { false }
            doLast {
                val outFile = stampedManifestFile.get().asFile
                outFile.parentFile.mkdirs()
                val text = file("META-INF/MANIFEST.MF").readText(Charsets.UTF_8)
                val replaced = text.replace(manifestVersionRegex, "Bundle-Version: $stampedBundleVersion")
                outFile.writeText(replaced, Charsets.UTF_8)
            }
        }

    jar {
        isPreserveFileTimestamps = true
        dependsOn(generateStampedManifest)
        inputs.file(stampedManifestFile)
        outputs.upToDateWhen { false }
        doFirst {
            manifest.from(stampedManifestFile.get().asFile)
        }
        into("assets") {
            from("assets")
        }
        into("icons") {
            from("icons")
        }
        from(".") {
            include("*.properties")
            include("readme.html")
            include("plugin.xml")
            include("LICENSE")
            include("CHANGELOG")
        }
        from(rootProject.file("saros_log4j2.xml"))
        from(rootProject.file("log4j2.xml"))
    }

    val testJar = register<Jar>("testJar") {
        archiveClassifier.set("tests")
        from(sourceSets["test"].output)
    }

    artifacts {
        add("testing", testJar)
    }

    /*
     * Copy the log4j2 files into the eclipse project dir
     * to make them available for PDE.
     */
    register("copyLogFiles", Copy::class) {
        into("${project.projectDir}/")
        from(rootProject.file("log4j2.xml"))
        from(rootProject.file("saros_log4j2.xml"))
    }

    /*
     * Creates a local Eclipse dropin zip (standard dropins/plugins/ layout)
     * without p2 or update-site publishing.
     */
    register<Zip>("dropin") {
        dependsOn(":saros.core:jar", "jar")

        isPreserveFileTimestamps = true
        outputs.upToDateWhen { false }
        archiveFileName.set("saros-eclipse-dropin.zip")
        destinationDirectory.set(project.file("build/dropin"))

        into("plugins") {
            from(project.tasks.named("jar")) {
                rename { "saros.eclipse_$stampedBundleVersion.jar" }
            }
            from(project(":saros.core").tasks.named("jar"))
        }
    }
}
