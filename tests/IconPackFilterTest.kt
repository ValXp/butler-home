package dev.butlerhome.launcher

import java.io.ByteArrayInputStream

/** Host unit tests for Android icon pack appfilter.xml parsing. */
fun main() {
    val xml =
        """
        <?xml version="1.0" encoding="utf-8"?>
        <resources>
            <iconback img1="icon_back_1" img2="icon_back_2" />
            <iconmask img1="icon_mask" />
            <iconupon img1="icon_upon" />
            <scale factor="0.78" />
            <item
                component="ComponentInfo{com.example.mail/com.example.mail.MainActivity}"
                drawable="ic_mail" />
            <item
                component="ComponentInfo{com.example.short/.LaunchActivity}"
                drawable="ic_short" />
            <calendar
                component="ComponentInfo{com.example.calendar/.MonthActivity}"
                prefix="calendar_day_" />
            <item
                component="ComponentInfo{com.example.calendar/com.example.calendar.MonthActivity}"
                drawable="ic_calendar_fallback" />
            <item component="malformed" drawable="ignored" />
            <item component="ComponentInfo{com.example.empty/}" drawable="ignored" />
            <item component="ComponentInfo{com.example.nodrawable/.Main}" drawable="" />
        </resources>
        """.trimIndent()

    val filter = IconPackFilter.parseStream(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
    check(filter.iconBacks == listOf("icon_back_1", "icon_back_2"))
    check(filter.iconMask == "icon_mask")
    check(filter.iconUpon == "icon_upon")
    check(filter.scale == 0.78f)
    check(filter.hasMasking)

    check(
        filter.drawableCandidates("com.example.mail", "com.example.mail.MainActivity", 7) ==
            listOf("ic_mail")
    )
    check(
        filter.drawableCandidates("com.example.mail", ".MainActivity", 7) ==
            listOf("ic_mail")
    )
    check(
        filter.drawableCandidates("com.example.short", "com.example.short.LaunchActivity", 7) ==
            listOf("ic_short")
    )
    check(
        filter.drawableCandidates(
            "com.example.calendar",
            "com.example.calendar.MonthActivity",
            15
        ) == listOf("calendar_day_15", "ic_calendar_fallback")
    )
    check(
        filter.drawableCandidates("com.example.calendar", ".MonthActivity", 0) ==
            listOf("ic_calendar_fallback")
    )
    check(filter.drawableCandidates("com.example.unknown", ".Main", 7).isEmpty())
    check(filter.components.size == 3)
    check(filter.calendars.size == 1)

    val minimalXml =
        """
        <resources>
            <scale factor="not-a-number" />
            <item component="ComponentInfo{com.foo/com.foo.Bar}" drawable="foo_bar" />
        </resources>
        """.trimIndent()
    val minimal =
        IconPackFilter.parseStream(ByteArrayInputStream(minimalXml.toByteArray(Charsets.UTF_8)))
    check(minimal.scale == 1f)
    check(!minimal.hasMasking)
    check(minimal.drawableCandidates("com.foo", ".Bar", 1) == listOf("foo_bar"))

    val outOfRangeScaleXml =
        """
        <resources>
            <scale factor="5.0" />
        </resources>
        """.trimIndent()
    val outOfRange =
        IconPackFilter.parseStream(
            ByteArrayInputStream(outOfRangeScaleXml.toByteArray(Charsets.UTF_8))
        )
    check(outOfRange.scale == 1f)
    check(!outOfRange.hasMasking)

    println("Passed IconPackFilter XML parsing, calendar, normalization, and masking tests.")
}
