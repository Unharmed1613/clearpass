package eu.clearpass.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.w3c.dom.Element

/** Runs on the computer only, where the resource files are. */
class TranslationsTest {
    private val res = File("src/main/res")

    /** Folder to the plural forms the language needs. */
    private val languages = mapOf(
        "ar" to "zero one two few many other", "b+zh+Hans" to "other", "b+zh+Hant" to "other", "de" to "one other", "es" to "one many other",
        "fr" to "one many other", "hi" to "one other", "in" to "other", "it" to "one many other", "nl" to "one other", "pl" to "one few many other",
        "pt" to "one many other", "ru" to "one few many other", "sl" to "one two few other", "tr" to "one other", "uk" to "one few many other",
    ).mapValues { it.value.split(' ').toSet() }

    private class Texts(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>)

    private fun read(folder: String): Texts {
        val strings = mutableMapOf<String, String>()
        val plurals = mutableMapOf<String, Map<String, String>>()
        for (file in File(res, folder).listFiles { file -> file.name.startsWith("strings") }.orEmpty()) {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            for (node in root.all("string")) if (node.getAttribute("translatable") != "false") strings[node.getAttribute("name")] = node.textContent
            for (node in root.all("plurals")) plurals[node.getAttribute("name")] = node.all("item").associate { it.getAttribute("quantity") to it.textContent }
        }
        return Texts(strings, plurals)
    }

    private fun Element.all(tag: String): List<Element> = getElementsByTagName(tag).let { found -> List(found.length) { found.item(it) as Element } }
    private fun placeholders(text: String) = Regex("""%(\d\$)?[a-z]""").findAll(text).map { it.value }.sorted().toList()

    @Before fun onlyOnTheComputer() = assumeTrue(res.isDirectory)

    @Test fun everyLanguageIsThere() {
        val found = res.list().orEmpty().filter { it.startsWith("values-") }.map { it.removePrefix("values-") } - setOf("night")
        assertEquals(languages.keys.sorted(), found.sorted())
    }

    @Test fun everyTextIsTranslatedWithItsPlaceholders() {
        val english = read("values")
        val wrong = languages.keys.flatMap { language ->
            val own = read("values-$language")
            (english.strings.keys + own.strings.keys).filter { name -> english.strings[name]?.let(::placeholders) != own.strings[name]?.let(::placeholders) || own.strings[name].isNullOrBlank() }.map { "$language/$it" }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun everyPluralHasTheFormsOfItsLanguage() {
        val english = read("values").plurals.keys
        val wrong = languages.flatMap { (language, forms) ->
            val own = read("values-$language").plurals
            (english + own.keys).filter { own[it]?.keys != forms }.map { "$language/$it" }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Android would drop a bare apostrophe or quotation mark, or refuse to build. */
    @Test fun quotationMarksAreTypographic() {
        val wrong = (languages.keys.map { "values-$it" } + "values").flatMap { folder ->
            val own = read(folder)
            (own.strings + own.plurals.flatMap { (name, items) -> items.map { "$name/${it.key}" to it.value } }).filter { (_, text) -> '\'' in text || '"' in text }.map { "$folder/${it.key}" }
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
