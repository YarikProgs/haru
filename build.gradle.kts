plugins {
    id("java")
    id("com.gradleup.shadow") version "9.0.0"
    `maven-publish`
}

group = "net.aros"
version = providers.gradleProperty("releaseVersion").getOrElse("1.0.2-beta.2")

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.jetbrains:annotations:26.0.2")
    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    implementation("info.picocli:picocli:4.7.7")
    implementation("com.google.code.gson:gson:2.11.0")
}

java.toolchain.languageVersion = JavaLanguageVersion.of(21)
java.withSourcesJar()

tasks.shadowJar {
    archiveBaseName = "haru"
    archiveClassifier.set("cli")
    manifest {
        attributes["Main-Class"] = "net.aros.haru.HaruCli"
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from({
        project.configurations.runtimeClasspath.get().map {
            if (it.isDirectory) it else zipTree(it)
        }
    })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }
}

val haruVersion = version.toString()
tasks.processResources {
    inputs.property("haruVersion", haruVersion)
    filesMatching("net/aros/haru/version.properties") {
        expand("version" to haruVersion)
    }
}

tasks.test {
    systemProperty("haru.version", haruVersion)
    useJUnitPlatform()
}