package eu.clearpass.app.generate

import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test

class PasswordGeneratorTest {
    private val generator = PasswordGenerator()

    @Test fun hasRequestedLengthAndEveryChosenKind() {
        for (length in listOf(8, 20, 128)) repeat(1000) {
            val password = generator.password(PasswordOptions(length))
            assertEquals(length, password.length)
            assertTrue(password, password.any { it in 'A'..'Z' } && password.any { it in 'a'..'z' })
            assertTrue(password, password.any { it in '0'..'9' } && password.any { !it.isLetterOrDigit() })
        }
    }

    @Test fun usesOnlyChosenKinds() {
        val digits = generator.password(PasswordOptions(50, upper = false, lower = false, symbols = false))
        assertTrue(digits, digits.all { it in '0'..'9' })
    }

    @Test fun avoidsLookalikes() = repeat(1000) {
        val password = generator.password(PasswordOptions(avoidLookalikes = true))
        assertTrue(password, password.none { it in "O0Il1|" })
    }

    @Test fun noKindChosenIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            generator.password(PasswordOptions(upper = false, lower = false, digits = false, symbols = false))
        }
    }

    @Test fun lengthOutOfRangeIsRejected() {
        for (length in listOf(7, 129)) assertThrows(IllegalArgumentException::class.java) { generator.password(PasswordOptions(length)) }
        for (words in listOf(3, 13)) assertThrows(IllegalArgumentException::class.java) { generator.passphrase(PassphraseOptions(words), listOf("a")) }
    }

    @Test fun usesAllCharactersEvenly() {
        // Long passwords, because every kind must appear and that shifts short ones a little.
        val counts = (1..1000).joinToString("") { generator.password(PasswordOptions(100)) }.groupingBy { it }.eachCount()
        val mean = 100_000.0 / counts.size
        assertTrue(counts.size > 80)
        for ((char, count) in counts) assertTrue("$char: $count, mean $mean", abs(count - mean) < mean * 0.2)
    }

    @Test fun passphraseUsesListAndSeparator() {
        val list = listOf("apfel", "birne", "kirsche")
        val words = generator.passphrase(PassphraseOptions(words = 5, separator = " "), list).split(" ")
        assertEquals(5, words.size)
        assertTrue(words.all { it in list })
        val capital = generator.passphrase(PassphraseOptions(words = 4, separator = ".", capitalize = true), list).split(".")
        assertTrue(capital.all { it.first().isUpperCase() && it.lowercase() in list })
    }

    @Test fun wordListsAreComplete() {
        assumeFalse("The project folder is only there on the PC", System.getProperty("java.vm.name") == "Dalvik")
        for (name in listOf("words_en", "words_de")) {
            val words = File("src/main/res/raw/$name.txt").readText().trimEnd('\n').split("\n")
            assertEquals(name, 7776, words.size)
            assertEquals(name, 7776, words.toSet().size)
            assertTrue(name, words.all { word -> word.isNotEmpty() && word.all { it in 'a'..'z' || it == '-' } })
        }
    }
}
