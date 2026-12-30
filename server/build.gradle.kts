val versionQualifier = ext.get("versionQualifier")
val sarosVersion = ext.get("sarosVersion") as String

configurations {
    val testConfig by getting {}
    val testImplementation by getting {
        extendsFrom(testConfig)
    }
}

dependencies {
    implementation(project(":saros.core"))
    implementation("org.apache.commons:commons-collections4:4.2")
}

sourceSets {
    main {
        java.srcDirs("src")
    }
    test {
        java.srcDirs("test/junit")
    }
}

tasks.jar {
    val jarVersion = "$sarosVersion$versionQualifier"
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes(mutableMapOf(
                "Main-Class" to "saros.server.SarosServer",
                "Implementation-Version" to jarVersion
        ))
    }
    from(
            configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }
    )
    from("src/log4j.properties")

    /**
     * Temporary workaround for Log4J
     * upstream issue: https://issues.apache.org/jira/browse/LOG4J2-673
     */
    exclude("**/Log4j2Plugins.dat")

    exclude("**/*.jar")
}
