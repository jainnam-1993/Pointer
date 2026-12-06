package com.dailypointer

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Launchers inflate widget layouts through RemoteViews, which refuses any class outside its
 * allowlist ("Class not allowed to be inflated android.view.View") and shows "Can't load widget".
 * Gradle compiles such layouts without complaint, so check the tags here.
 */
class WidgetLayoutTest {

    private val allowed = setOf(
        "FrameLayout", "LinearLayout", "RelativeLayout", "GridLayout",
        "AnalogClock", "Button", "Chronometer", "ImageButton", "ImageView", "ProgressBar", "TextView", "TextClock",
        "ViewFlipper", "ListView", "GridView", "StackView", "AdapterViewFlipper", "ViewStub",
        "CheckBox", "Switch", "RadioButton", "RadioGroup",
    )

    private fun widgetLayouts(): List<File> =
        listOf("src/main/res/layout", "src/main/res/layout-night")
            .map(::File)
            .filter { it.isDirectory }
            .flatMap { dir -> dir.listFiles { f -> f.name.startsWith("pointer_widget") && f.extension == "xml" }!!.toList() }

    private fun tags(file: File): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = mutableListOf<String>()
        fun walk(e: Element) {
            out += e.tagName
            val kids = e.childNodes
            for (i in 0 until kids.length) (kids.item(i) as? Element)?.let(::walk)
        }
        walk(doc.documentElement)
        return out
    }

    /** Every layout the renderer or the picker inflates; each must exist and pass the allowlist. */
    private val required = listOf("pointer_widget.xml", "pointer_widget_small.xml", "pointer_widget_large.xml", "pointer_widget_preview.xml")

    @Test
    fun everyWidgetLayoutExists() {
        val names = widgetLayouts().map { it.name }.toSet()
        assertEquals("missing widget layouts", emptyList<String>(), required.filter { it !in names })
    }

    /** The renderer sets these ids on every size, so each live layout must declare all of them. */
    @Test
    fun liveLayoutsDeclareEveryRenderedId() {
        val ids = listOf("widget_frost_bg", "widget_content_area", "widget_content", "widget_header", "widget_tradition", "widget_teacher", "widget_action_bar")
        val missing = required.filter { it != "pointer_widget_preview.xml" }.flatMap { name ->
            val text = File("src/main/res/layout/$name").readText()
            ids.filter { "@+id/$it\"" !in text }.map { "$name: $it" }
        }
        assertEquals(emptyList<String>(), missing)
    }

    /**
     * A long quote must never push the teacher line out: the quote takes only the space left over
     * (0dp height, weight 1) and the teacher line sits outside the quote's growing area.
     */
    @Test
    fun quoteNeverDisplacesTheTeacherLine() {
        val problems = mutableListOf<String>()
        for (name in listOf("pointer_widget.xml", "pointer_widget_large.xml")) {
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File("src/main/res/layout/$name"))
            val ns = "http://schemas.android.com/apk/res/android"
            fun find(e: Element, id: String): Element? {
                if (e.getAttributeNS(ns, "id") == "@+id/$id") return e
                val kids = e.childNodes
                for (i in 0 until kids.length) (kids.item(i) as? Element)?.let { k -> find(k, id)?.let { return it } }
                return null
            }
            val root = doc.documentElement
            val content = find(root, "widget_content")!!
            if (content.getAttributeNS(ns, "layout_height") != "0dp" || content.getAttributeNS(ns, "layout_weight") != "1") problems += "$name: quote is not 0dp/weight 1"
            val area = find(root, "widget_content_area")!!
            if (find(area, "widget_teacher") != null) problems += "$name: teacher line is inside the quote area"
        }
        assertEquals(emptyList<String>(), problems)
    }

    /**
     * The quote is sized to its card: autosize between a readable floor and a large ceiling, so a
     * short pointing fills the card (about the Google bar's text height or more) and a long one
     * steps down instead of clipping. Guards against the quote shrinking back to a third of the card.
     */
    @Test
    fun quoteAutosizesToItsCard() {
        val floors = mapOf("pointer_widget_small.xml" to 26, "pointer_widget.xml" to 30, "pointer_widget_large.xml" to 36)
        for ((name, ceiling) in floors) {
            val t = File("src/main/res/layout/$name").readText().replace("\n", " ")
            val q = Regex("""widget_content"[^>]*""").find(t)!!.value
            assertTrue("$name autosize", "android:autoSizeTextType=\"uniform\"" in q)
            val max = Regex("""autoSizeMaxTextSize="(\d+)sp"""").find(q)!!.groupValues[1].toInt()
            val min = Regex("""autoSizeMinTextSize="(\d+)sp"""").find(q)!!.groupValues[1].toInt()
            assertTrue("$name ceiling $max", max >= ceiling)
            // 18 sp floor: the quote is WCAG large text, so its contrast floor is 4.5:1 rather than 7:1.
            assertTrue("$name floor $min", min >= 18)
        }
    }

    /** The app look draws the quote as a Newsreader bitmap; each live layout has the tinted image slot for it. */
    @Test
    fun quoteBitmapSlotIsTintedByTheLauncher() {
        for (name in listOf("pointer_widget.xml", "pointer_widget_small.xml", "pointer_widget_large.xml")) {
            val t = File("src/main/res/layout/$name").readText().replace("\n", " ")
            assertTrue("$name: quote image tinted with the app ink", Regex("""widget_quote_img"[^>]*android:tint="@color/widget_app_ink"""").containsMatchIn(t))
        }
    }

    @Test
    fun widgetLayoutsUseOnlyRemoteViewsClasses() {
        val layouts = widgetLayouts()
        assertTrue("no widget layouts found from ${File(".").absolutePath}", layouts.any { it.name == "pointer_widget.xml" })
        val bad = layouts.flatMap { f -> tags(f).filter { it !in allowed }.map { "${f.path}: <$it>" } }
        assertEquals("RemoteViews cannot inflate these tags", emptyList<String>(), bad)
    }

    /** A maxResize attribute stops the launcher's resize handles there; 600x420 dp fell short of a Fold's inner screen. */
    @Test
    fun widgetResizesToTheLauncherGridEdge() {
        val ns = "http://schemas.android.com/apk/res/android"
        val info = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(File("src/main/res/xml/pointer_widget_info.xml")).documentElement
        assertEquals("maxResizeWidth", "", info.getAttributeNS(ns, "maxResizeWidth"))
        assertEquals("maxResizeHeight", "", info.getAttributeNS(ns, "maxResizeHeight"))
        assertEquals(setOf("horizontal", "vertical"), info.getAttributeNS(ns, "resizeMode").split("|").toSet())
    }
}
