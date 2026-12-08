package com.analytics.flow

import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.ToolProvider

/**
 * Contract for optional custom per-row JVM transform scripts placed in `<project>/flow/`.
 * Compiled in-memory using the host JDK 21 javac (0 extra dependencies, native JIT speed on 5M+ rows).
 * Return `false` to skip/filter out a document; mutate `doc` in-place to add, update, or remove fields.
 */
interface RowTransform {
    fun transform(doc: MutableMap<String, Any?>): Boolean
}

object TransformCompiler {

    fun compile(sourceFile: Path): RowTransform {
        require(Files.exists(sourceFile)) { "Transform script not found: $sourceFile" }
        val compiler = ToolProvider.getSystemJavaCompiler()
            ?: error("Host JDK compiler (javac) not available. Ensure you are running with a full JDK 21 (not JRE).")

        val tempOutDir = Files.createTempDirectory("analytics-transform-")
        tempOutDir.toFile().deleteOnExit()

        val diagnostics = DiagnosticCollector<JavaFileObject>()
        val fileManager = compiler.getStandardFileManager(diagnostics, null, Charsets.UTF_8)
        fileManager.use { fm ->
            val units = fm.getJavaFileObjectsFromFiles(listOf(sourceFile.toFile()))
            val classpath = System.getProperty("java.class.path")
            val options = listOf("-d", tempOutDir.toAbsolutePath().toString(), "-cp", classpath)
            val ok = compiler.getTask(null, fm, diagnostics, options, null, units).call()
            if (!ok) {
                val errors = diagnostics.diagnostics.joinToString("\n") { d ->
                    "  Line ${d.lineNumber}: ${d.getMessage(null)}"
                }
                error("Failed to compile transform script '$sourceFile':\n$errors")
            }
        }

        // Find the compiled .class implementing RowTransform
        val classFiles = Files.walk(tempOutDir).use { stream ->
            stream.filter { it.toString().endsWith(".class") && !it.fileName.toString().contains('$') }.toList()
        }
        val loader = URLClassLoader(arrayOf(tempOutDir.toUri().toURL()), RowTransform::class.java.classLoader)
        for (cf in classFiles) {
            val rel = tempOutDir.relativize(cf).toString()
                .removeSuffix(".class")
                .replace('/', '.')
                .replace('\\', '.')
            val clazz = loader.loadClass(rel)
            if (RowTransform::class.java.isAssignableFrom(clazz)) {
                return clazz.getDeclaredConstructor().newInstance() as RowTransform
            }
        }
        error("No class implementing com.analytics.flow.RowTransform found in '$sourceFile'")
    }
}
