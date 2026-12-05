package com.appwork.mandisamiti

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Spec 7.2: repositories own the revision bump. No caller in commonMain may write `revision + 1`. */
class NoCallerRevisionBumpTest {
    @Test
    fun productionSourcesNeverBumpRevisionThemselves() {
        // jvmTest runs with the composeApp module dir as working directory.
        val root = File("src/commonMain")
        assertTrue(root.isDirectory, "missing source dir ${root.absolutePath}")
        val pattern = Regex("""revision\s*\+\s*1""")
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines().withIndex()
                    .filter { pattern.containsMatchIn(it.value) }
                    .map { "${file.path}:${it.index + 1}" }
            }
            .toList()
        assertTrue(offenders.isEmpty(), "caller revision bump found at: $offenders")
    }
}
