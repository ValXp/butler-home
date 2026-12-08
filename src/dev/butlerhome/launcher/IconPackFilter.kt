package dev.butlerhome.launcher

import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import org.xmlpull.v1.XmlPullParser

/** Parsed rules from an Android icon pack's appfilter.xml. */
internal class IconPackFilter(
    val components: Map<String, String>,
    val calendars: Map<String, String>,
    val iconBacks: List<String>,
    val iconMask: String?,
    val iconUpon: String?,
    val scale: Float
) {
    val hasMasking: Boolean
        get() = iconBacks.isNotEmpty() || iconMask != null || iconUpon != null || scale != 1f

    fun drawableCandidates(packageName: String, className: String, dayOfMonth: Int): List<String> {
        val key = componentKey(packageName, className) ?: return emptyList()
        val results = ArrayList<String>(2)
        val prefix = calendars[key]
        if (prefix != null && dayOfMonth in 1..31) {
            results.add(prefix + dayOfMonth)
        }
        val mapped = components[key]
        if (mapped != null) {
            results.add(mapped)
        }
        return results
    }

    internal class Builder {
        private val components = HashMap<String, String>()
        private val calendars = HashMap<String, String>()
        private val iconBacks = ArrayList<String>()
        private var iconMask: String? = null
        private var iconUpon: String? = null
        private var scale = 1f

        fun onStartElement(
            tag: String,
            attributeCount: Int,
            nameAt: (Int) -> String,
            valueAt: (Int) -> String
        ) {
            when (tag) {
                "item" -> {
                    var component: String? = null
                    var drawable: String? = null
                    for (i in 0 until attributeCount) {
                        when (nameAt(i)) {
                            "component" -> component = valueAt(i)
                            "drawable" -> drawable = valueAt(i)
                        }
                    }
                    val key = parseComponentInfo(component)
                    val target = drawable?.trim().orEmpty()
                    if (key != null && target.isNotEmpty()) {
                        components[key] = target
                    }
                }

                "calendar" -> {
                    var component: String? = null
                    var prefix: String? = null
                    for (i in 0 until attributeCount) {
                        when (nameAt(i)) {
                            "component" -> component = valueAt(i)
                            "prefix" -> prefix = valueAt(i)
                        }
                    }
                    val key = parseComponentInfo(component)
                    val target = prefix?.trim().orEmpty()
                    if (key != null && target.isNotEmpty()) {
                        calendars[key] = target
                    }
                }

                "iconback" -> {
                    for (i in 0 until attributeCount) {
                        val attr = nameAt(i)
                        if (attr == "img" || attr.startsWith("img")) {
                            val value = valueAt(i).trim()
                            if (value.isNotEmpty()) {
                                iconBacks.add(value)
                            }
                        }
                    }
                }

                "iconmask" -> {
                    for (i in 0 until attributeCount) {
                        val attr = nameAt(i)
                        if (attr == "img1" || attr == "img") {
                            val value = valueAt(i).trim()
                            if (value.isNotEmpty()) {
                                iconMask = value
                                break
                            }
                        }
                    }
                }

                "iconupon" -> {
                    for (i in 0 until attributeCount) {
                        val attr = nameAt(i)
                        if (attr == "img1" || attr == "img") {
                            val value = valueAt(i).trim()
                            if (value.isNotEmpty()) {
                                iconUpon = value
                                break
                            }
                        }
                    }
                }

                "scale" -> {
                    for (i in 0 until attributeCount) {
                        if (nameAt(i) == "factor") {
                            val parsed = valueAt(i).trim().toFloatOrNull()
                            if (parsed != null && parsed.isFinite() && parsed in 0.1f..2.0f) {
                                scale = parsed
                            }
                        }
                    }
                }
            }
        }

        fun build(): IconPackFilter = IconPackFilter(
            components = HashMap(components),
            calendars = HashMap(calendars),
            iconBacks = ArrayList(iconBacks),
            iconMask = iconMask,
            iconUpon = iconUpon,
            scale = scale
        )
    }

    companion object {
        val EMPTY = IconPackFilter(emptyMap(), emptyMap(), emptyList(), null, null, 1f)

        fun componentKey(packageName: String, className: String): String? {
            val pkg = packageName.trim()
            val cls = className.trim()
            if (pkg.isEmpty() || cls.isEmpty()) return null
            val fullClass = if (cls.startsWith(".")) pkg + cls else cls
            return "$pkg/$fullClass"
        }

        fun parseComponentInfo(raw: String?): String? {
            val trimmed = raw?.trim() ?: return null
            if (!trimmed.startsWith("ComponentInfo{") || !trimmed.endsWith("}")) return null
            val inner = trimmed.substring("ComponentInfo{".length, trimmed.length - 1).trim()
            val slash = inner.indexOf('/')
            if (slash <= 0 || slash >= inner.lastIndex) return null
            return componentKey(inner.substring(0, slash), inner.substring(slash + 1))
        }

        fun parsePull(parser: XmlPullParser): IconPackFilter {
            val builder = Builder()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    builder.onStartElement(
                        parser.name.orEmpty(),
                        parser.attributeCount,
                        { i -> parser.getAttributeName(i).orEmpty() },
                        { i -> parser.getAttributeValue(i).orEmpty() }
                    )
                }
                event = parser.next()
            }
            return builder.build()
        }

        fun parseStream(input: InputStream): IconPackFilter {
            val builder = Builder()
            val factory = SAXParserFactory.newInstance()
            runCatching {
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            }
            runCatching {
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            runCatching {
                factory.setFeature(
                    "http://apache.org/xml/features/nonvalidating/load-external-dtd",
                    false
                )
            }
            factory.newSAXParser().parse(
                input,
                object : DefaultHandler() {
                    override fun startElement(
                        uri: String?,
                        localName: String?,
                        qName: String?,
                        attributes: Attributes
                    ) {
                        val tag = if (!localName.isNullOrEmpty()) localName else qName.orEmpty()
                        builder.onStartElement(
                            tag,
                            attributes.length,
                            { i -> attributes.getLocalName(i).ifEmpty { attributes.getQName(i) } },
                            { i -> attributes.getValue(i).orEmpty() }
                        )
                    }
                }
            )
            return builder.build()
        }
    }
}
