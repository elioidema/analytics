import java.net.URI
import java.nio.file.Files

plugins {
    kotlin("jvm") version "2.1.20" apply false
    id("com.gradleup.shadow") version "8.3.6" apply false
}

val solrVersion = "9.11.0"
val solrArchiveName = "solr-$solrVersion-slim.tgz"
val solrDownloadUrl = "https://dlcdn.apache.org/solr/solr/$solrVersion/$solrArchiveName"
val cacheDir = layout.projectDirectory.dir(".cache")
val solrArchiveFile = cacheDir.file(solrArchiveName)
val distRoot = layout.buildDirectory.dir("dist/analytics-suite")

allprojects {
    group = "com.analytics"
    version = "0.1.0"

    repositories {
        mavenCentral()
    }
}

val downloadSolr by tasks.registering {
    group = "distribution"
    description = "Downloads Apache Solr $solrVersion slim into .cache/ if not already present."
    outputs.file(solrArchiveFile)
    doLast {
        val target = solrArchiveFile.asFile
        if (!target.exists()) {
            target.parentFile.mkdirs()
            logger.lifecycle("Downloading $solrDownloadUrl -> ${target.absolutePath}")
            URI(solrDownloadUrl).toURL().openStream().use { input ->
                Files.copy(input, target.toPath())
            }
        }
    }
}

val distBundle by tasks.registering {
    group = "distribution"
    description = "Assembles the portable analytics-suite/{engine,projects} bundle."
    dependsOn(downloadSolr, ":flow:shadowJar")

    inputs.dir(layout.projectDirectory.dir("ui"))
    inputs.dir(layout.projectDirectory.dir("solr-config"))
    inputs.dir(layout.projectDirectory.dir("sample-projects"))
    outputs.dir(distRoot)

    doLast {
        val suiteDir = distRoot.get().asFile
        val engineDir = suiteDir.resolve("engine")
        val solrDestDir = engineDir.resolve("solr")
        val projectsDir = suiteDir.resolve("projects")

        engineDir.mkdirs()
        projectsDir.mkdirs()

        // 1. Extract Solr slim only if not already unpacked in dist/engine/solr
        if (!solrDestDir.resolve("server/start.jar").exists()) {
            logger.lifecycle("Extracting $solrArchiveName -> ${solrDestDir.absolutePath}")
            val tmpExtract = layout.buildDirectory.dir("tmp/solr-extract").get().asFile
            tmpExtract.deleteRecursively()
            tmpExtract.mkdirs()
            copy {
                from(tarTree(resources.gzip(solrArchiveFile.asFile)))
                into(tmpExtract)
            }
            val extractedRoot = tmpExtract.listFiles()?.firstOrNull { it.isDirectory }
                ?: error("Unexpected Solr archive structure in $solrArchiveFile")
            solrDestDir.deleteRecursively()
            copy {
                from(extractedRoot)
                into(solrDestDir)
            }
        }

        // 2. Copy Jetty context XMLs into engine/solr/server/contexts/
        copy {
            from(layout.projectDirectory.dir("solr-config/contexts"))
            into(solrDestDir.resolve("server/contexts"))
        }

        // 2b. Patch Solr's jetty.xml to disable root (/) -> /solr/ redirect so our SPA serves at /
        val jettyXml = solrDestDir.resolve("server/etc/jetty.xml")
        if (jettyXml.exists()) {
            val content = jettyXml.readText()
            val redirectBlock = Regex(
                """<!--\s*redirect root to solr\s*-->\s*<Call name="addRule">.*?</Call>""",
                setOf(RegexOption.DOT_MATCHES_ALL)
            )
            if (redirectBlock.containsMatchIn(content)) {
                jettyXml.writeText(
                    redirectBlock.replace(content, "<!-- Root / redirect disabled so Analytics SPA serves at / -->")
                )
            }
        }

        // 2c. Grant least-privilege FilePermissions in Solr's security.policy for ui/ and projects/
        val secPolicy = solrDestDir.resolve("server/etc/security.policy")
        if (secPolicy.exists()) {
            val policyText = secPolicy.readText()
            if (!policyText.contains("analytics.ui.dir")) {
                secPolicy.appendText(
                    """

                    // Analytics Engine portable directories
                    grant {
                      permission java.io.FilePermission "${'$'}{analytics.ui.dir}", "read,readlink";
                      permission java.io.FilePermission "${'$'}{analytics.ui.dir}${'$'}{/}-", "read,readlink";
                      permission java.io.FilePermission "${'$'}{analytics.projects.dir}", "read,write,delete,readlink";
                      permission java.io.FilePermission "${'$'}{analytics.projects.dir}${'$'}{/}-", "read,write,delete,readlink";
                      permission java.io.FilePermission "${'$'}{analytics.engine.dir}", "read,readlink";
                      permission java.io.FilePermission "${'$'}{analytics.engine.dir}${'$'}{/}-", "read,readlink";
                    };
                    """.trimIndent() + "\n"
                )
            }
        }

        // 3. Copy runtime (solr.xml, configsets/analytics_default) & bin scripts & config.yaml
        copy {
            from(layout.projectDirectory.dir("solr-config/runtime"))
            into(engineDir.resolve("runtime"))
        }
        engineDir.resolve("runtime/pids").mkdirs()

        copy {
            from(layout.projectDirectory.dir("solr-config/bin"))
            into(engineDir.resolve("bin"))
        }
        // Mark .sh scripts executable
        engineDir.resolve("bin").listFiles { f -> f.extension == "sh" }?.forEach { it.setExecutable(true) }

        copy {
            from(layout.projectDirectory.file("solr-config/config.yaml"))
            into(engineDir)
        }

        // 4. Copy analytics-flow.jar & create shared JDBC drivers/ folder
        val flowJar = project(":flow").layout.buildDirectory.file("libs/analytics-flow.jar").get().asFile
        copy {
            from(flowJar)
            into(engineDir.resolve("app"))
        }
        val driversDir = engineDir.resolve("app/drivers")
        driversDir.mkdirs()
        val driversReadme = driversDir.resolve("README.txt")
        if (!driversReadme.exists()) {
            driversReadme.writeText(
                "Drop any vendor JDBC driver JARs here (e.g., postgresql, mysql, mssql, ojdbc, sqlite, duckdb).\n" +
                "All JARs in engine/app/drivers/ and projects/<name>/flow/drivers/ are loaded automatically by flow.\n"
            )
        }

        // 5. Copy zero-build ESM UI
        val uiDest = engineDir.resolve("ui")
        uiDest.deleteRecursively()
        copy {
            from(layout.projectDirectory.dir("ui"))
            into(uiDest)
        }

        // 6. Seed sample projects (preserving any existing ingested data/index inside dist!)
        val demoSrc = layout.projectDirectory.dir("sample-projects").asFile
        demoSrc.listFiles { f -> f.isDirectory }?.forEach { proj ->
            val targetProj = projectsDir.resolve(proj.name)
            copy {
                from(proj)
                into(targetProj)
            }
            targetProj.resolve("data").mkdirs()
            targetProj.resolve("flow").mkdirs()
            targetProj.resolve("dashboards").mkdirs()
        }

        logger.lifecycle("Portable bundle ready at: ${suiteDir.absolutePath}")
    }
}

val distZip by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Packages the portable analytics-suite/ folder into a zip archive."
    dependsOn(distBundle)
    archiveBaseName.set("analytics-suite")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    from(layout.buildDirectory.dir("dist")) {
        exclude("analytics-suite/engine/runtime/pids/**")
        exclude("analytics-suite/engine/solr/server/logs/**")
        exclude("analytics-suite/projects/*/data/index/**")
        exclude("analytics-suite/projects/*/flow/sources/*.csv")
    }
}
