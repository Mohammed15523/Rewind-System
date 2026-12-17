plugins {
    java
    id("xyz.jpenilla.run-paper") version "2.3.1" // gradle runServer = test server
}

group = "dev.redcoder"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.enginehub.org/repo/") // WorldEdit API
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    // Optional WorldEdit hook. Not transitive: WorldEdit pins Guava/Gson/FastUtil versions that
    // conflict with Paper's, and the server provides them at runtime anyway.
    compileOnly("com.sk89q.worldedit:worldedit-bukkit:7.3.9") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-core:7.3.9") { isTransitive = false }
}

tasks {
    withType<JavaCompile> {
        options.encoding = "UTF-8"
        // Uses whatever JDK runs Gradle (21, 25...) but produces Java 21 bytecode for Paper 1.21.11
        options.release.set(21)
    }

    processResources {
        filteringCharset = "UTF-8"
        filesMatching("plugin.yml") {
            expand("project" to mapOf("version" to project.version))
        }
    }

    jar {
        from("LICENSE")
        archiveFileName.set("RewindSystem-${project.version}.jar")
    }

    runServer {
        minecraftVersion("1.21.11")
    }
}
