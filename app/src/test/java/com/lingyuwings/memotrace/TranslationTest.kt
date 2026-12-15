package com.lingyuwings.memotrace

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Reading source resources catches silent fallback to Chinese, even when the APK would run. */
class TranslationTest {
    private val format = Regex("""%[0-9$.]*[dsf]""")

    private fun strings(folder: String): Map<String, Map<String, List<String>>> {
        val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        fun params(element: Element): List<String> {
            assertTrue(element.textContent.isNotBlank())
            return format.findAll(element.textContent).map { it.value }.sorted().toList()
        }
        return buildMap {
            for (file in File("src/main/res", folder).listFiles().orEmpty().filter { it.extension == "xml" }) {
                val nodes = builder.parse(file).documentElement.childNodes
                for (i in 0 until nodes.length) {
                    val entry = nodes.item(i) as? Element ?: continue
                    if (entry.getAttribute("translatable") == "false") continue
                    val name = entry.getAttribute("name")
                    when (entry.tagName) {
                        "string" -> put(name, mapOf("string" to params(entry)))
                        "plurals" -> {
                            val items = entry.getElementsByTagName("item")
                            put(name, (0 until items.length).associate {
                                val form = items.item(it) as Element
                                form.getAttribute("quantity") to params(form)
                            })
                        }
                    }
                }
            }
        }
    }

    @Test fun allEnglishStringsAndPluralFormsMatchDefaultArguments() {
        val defaults = strings("values")
        val english = strings("values-en")
        assertTrue(defaults.isNotEmpty())
        assertEquals(defaults.keys, english.keys)
        defaults.forEach { (key, forms) ->
            val translated = english.getValue(key)
            val expected = if ("string" in forms) setOf("string") else setOf("one", "other")
            assertEquals(key, expected, translated.keys)
            translated.forEach { (form, placeholders) ->
                assertEquals("$key ($form)", forms[form] ?: forms.getValue("other"), placeholders)
            }
        }
    }
}
