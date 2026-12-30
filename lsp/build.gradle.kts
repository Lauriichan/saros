import com.github.jengelman.gradle.plugins.shadow.transformers.Log4j2PluginsCacheFileTransformer

plugins {
    id("com.gradleup.shadow")
}

val versionQualifier = ext.get("versionQualifier")
val sarosVersion = ext.get("sarosVersion") as String
val log4j2ApiVersion = ext.get("log4j2ApiVersion") as String
val log4j2CoreVersion = ext.get("log4j2CoreVersion") as String
val log4j2BridgeVersion = ext.get("log4j2BridgeVersion") as String

configurations {
    val testConfig by getting {}
    val testImplementation by getting {
        extendsFrom(testConfig)
    }
}

dependencies {
    implementation(project(":saros.core"))
    implementation("org.apache.commons:commons-collections4:4.4")
    implementation("org.eclipse.lsp4j:org.eclipse.lsp4j:0.24.0")
    implementation("org.eclipse.lsp4j:org.eclipse.lsp4j.jsonrpc:0.24.0")
    implementation(log4j2ApiVersion)
    implementation(log4j2CoreVersion)
    implementation(log4j2BridgeVersion)
}

sourceSets {
    main {
        java.srcDirs("src")
        resources.srcDirs("resources")
    }
    test {
        java.srcDirs("test/junit")
    }
}

tasks.jar {
    val jarVersion = "$sarosVersion$versionQualifier"
    manifest {
        attributes(
            mapOf(
                "Main-Class" to "saros.lsp.SarosLauncher",
                "Implementation-Version" to jarVersion
            )
        )
    }
}

tasks.shadowJar {
    val jarVersion = "$sarosVersion$versionQualifier"
    archiveBaseName.set("saros.lsp")
    archiveClassifier.set("")
    archiveVersion.set("")
    duplicatesStrategy = DuplicatesStrategy.INCLUDE

    manifest {
        attributes(
            mapOf(
                "Main-Class" to "saros.lsp.SarosLauncher",
                "Implementation-Version" to jarVersion
            )
        )
    }

    mergeServiceFiles()
    transform(Log4j2PluginsCacheFileTransformer::class.java)

    // Exclude signature files that prevent the fat jar from starting
    exclude("META-INF/*.RSA", "META-INF/*.SF", "META-INF/*.DSA")
}

// Suppress PMD violations in legacy/generated code style only if needed; keep ruleset clean.
tasks.named("pmdMain") {
    enabled = true
}
tasks.named("pmdTest") {
    enabled = true
}
