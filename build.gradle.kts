import java.io.File
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import xyz.wagyourtail.jvmdg.gradle.task.files.DowngradeFiles

plugins {
    id("com.gtnewhorizons.gtnhconvention")
}

minecraft {
    extraRunJvmArguments.addAll("-Xmx8G", "-Xms8G", "-Dgtnhlib.dumpkeys=true")
}

tasks.withType<JavaCompile>().configureEach {
    options.annotationProcessorPath = configurations.annotationProcessor.get()
}

tasks.named<Jar>("jar") {
    from(files("LICENSE.txt", "LICENSE-ADDITIONAL-TERMS.md", "ADDITIONAL_TERMS.zh_CN.md")) { into("META-INF") }
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        docEncoding = "UTF-8"
        charSet = "UTF-8"
        // Resolve dependencies from bytecode instead of source files bundled in their JARs.
        addStringOption("sourcepath", sourceSets.main.get().allJava.srcDirs.joinToString(File.pathSeparator))
    }
}

sourceSets.test {
    compileClasspath += sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().compileClasspath
}

for (taskName in listOf("downgradeMainClasses", "downgradeTestClasses")) {
    tasks.named<DowngradeFiles>(taskName) {
        outputMap.values.forEach { outputs.dir(it) }
    }
}

tasks.test {
    useJUnitPlatform()
}

val runConfigs = listOf(
    "runClient" to "run/client",
    "runClient17" to "run/client_new",
    "runClient21" to "run/client_new",
    "runClient25" to "run/client_new",
    "runServer" to "run/server",
    "runServer17" to "run/server_new",
    "runServer21" to "run/server_new",
    "runServer25" to "run/server_new"
)

runConfigs.forEach { (taskName, path) ->
    tasks.named<JavaExec>(taskName) {
        workingDir = file("${projectDir}/$path")
        doFirst {
            workingDir.mkdirs()
        }
    }
}
