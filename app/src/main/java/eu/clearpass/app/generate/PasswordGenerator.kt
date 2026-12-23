package eu.clearpass.app.generate

import java.security.SecureRandom
import java.util.Locale

data class PasswordOptions(
    val length: Int = 20,
    val upper: Boolean = true,
    val lower: Boolean = true,
    val digits: Boolean = true,
    val symbols: Boolean = true,
    /** Leaves out characters that are easily mixed up, such as O and 0. */
    val avoidLookalikes: Boolean = false,
)

data class PassphraseOptions(val words: Int = 6, val separator: String = "-", val capitalize: Boolean = false)

class PasswordGenerator(private val random: SecureRandom = SecureRandom()) {

    fun password(options: PasswordOptions): String {
        require(options.length in LENGTHS) { "Length must be in $LENGTHS" }
        val kinds = listOfNotNull(UPPER.takeIf { options.upper }, LOWER.takeIf { options.lower }, DIGITS.takeIf { options.digits }, SYMBOLS.takeIf { options.symbols })
            .map { kind -> if (options.avoidLookalikes) kind.filter { it !in LOOKALIKES } else kind }
        require(kinds.isNotEmpty()) { "Choose at least one kind of character" }
        val all = kinds.joinToString("")
        // Drawing the whole password again keeps every valid password equally likely.
        while (true) {
            val password = String(CharArray(options.length) { all[random.nextInt(all.length)] })
            if (kinds.all { kind -> password.any { it in kind } }) return password
        }
    }

    fun passphrase(options: PassphraseOptions, wordList: List<String>): String {
        require(options.words in WORDS) { "Number of words must be in $WORDS" }
        require(wordList.isNotEmpty()) { "The word list is empty" }
        return List(options.words) { wordList[random.nextInt(wordList.size)] }
            .joinToString(options.separator) { if (options.capitalize) it.replaceFirstChar { c -> c.titlecase(Locale.ROOT) } else it }
    }

    companion object {
        val LENGTHS = 8..128
        val WORDS = 4..12
        private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
        private const val DIGITS = "0123456789"
        private const val SYMBOLS = "!#$%&()*+,-./:;<=>?@[]^_{|}~"
        private const val LOOKALIKES = "O0Il1|"
    }
}
