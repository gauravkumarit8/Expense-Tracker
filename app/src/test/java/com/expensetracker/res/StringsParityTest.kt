package com.autoexpensetracker.res

import com.autoexpensetracker.Checks
import org.junit.Test
import java.io.File

/** Every English string must have a Hindi one (a missing one fails release lint), and the other way round. */
class StringsParityTest {
    private val checks = Checks()

    private fun names(file: File): Set<String> =
        Regex("<string\\s+name=\"([^\"]+)\"").findAll(file.readText(Charsets.UTF_8)).map { it.groupValues[1] }.toSet()

    private fun res(): File =
        listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    @Test
    fun allChecks() {
        val en = File(res(), "values/strings.xml")
        val hi = File(res(), "values-hi/strings.xml")
        checks.check("english file exists", en.isFile)
        checks.check("hindi file exists", hi.isFile)
        val missing = names(en) - names(hi)
        val extra = names(hi) - names(en)
        checks.check("Hindi is missing: $missing", missing.isEmpty())
        checks.check("Hindi has names English lacks: $extra", extra.isEmpty())
        val empty = Regex("<string[^>]*>\\s*</string>").findAll(hi.readText(Charsets.UTF_8)).count()
        checks.check("no empty Hindi strings", empty == 0)
        checks.assertAll()
    }
}
