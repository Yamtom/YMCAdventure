plugins {
    java
}

group = "me.yamtom"
version = "1.0.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Paper 26.3 API (includes Adventure, SnakeYAML, Gson)
    compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")
    // Bundled in paper-26.3-277.jar (META-INF/libraries/org/xerial/sqlite-jdbc/3.49.1.0/)
    compileOnly("org.xerial:sqlite-jdbc:3.49.1.0")

    testImplementation("io.papermc.paper:paper-api:26.3.build.277-stable")
    testImplementation("org.xerial:sqlite-jdbc:3.49.1.0")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25)
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
}

tasks.processResources {
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = false
    }
}

tasks.jar {
    archiveFileName.set("YMCAdventure.jar")
}
