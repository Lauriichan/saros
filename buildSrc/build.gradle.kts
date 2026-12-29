plugins {
    `java-gradle-plugin`
}

gradlePlugin {
    plugins {
        create("eclipsePlugin") {
            id = "saros.gradle.eclipse.plugin"
            implementationClass = "saros.gradle.eclipse.SarosEclipsePlugin"
        }
    }
}
