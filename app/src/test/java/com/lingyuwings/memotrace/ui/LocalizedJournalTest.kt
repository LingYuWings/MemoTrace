package com.lingyuwings.memotrace.ui

import android.content.res.Configuration
import android.content.res.Resources
import com.lingyuwings.memotrace.R
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35])
class LocalizedJournalTest {
    private fun resources(locale: Locale): Resources = RuntimeEnvironment.getApplication()
        .createConfigurationContext(Configuration().apply { setLocale(locale) }).resources

    private val day = LocalDate.of(2026, 10, 18)

    @Test fun chineseDayHeadingsAndRangesRetainTheLocalCalendarDate() {
        val dates = JournalDates(resources(Locale.SIMPLIFIED_CHINESE), use24Hour = true)
        val today = LocalDate.of(2026, 12, 6)
        assertEquals("今天", dates.galleryHeading(today, today))
        assertEquals("昨天", dates.galleryHeading(today.minusDays(1), today))
        assertEquals("12月1日 周二", dates.galleryHeading(LocalDate.of(2026, 12, 1), today))
        assertEquals("2025年10月18日 周六", dates.galleryHeading(LocalDate.of(2025, 10, 18), today))
        assertEquals("2026年10月18日 周日", dates.heading(day))
        assertEquals("2026年12月3日 周四", dates.heading(LocalDate.of(2026, 12, 3)))
        assertEquals("2026年10月18日 09:42", dates.capture("2026-10-18 09:42:15"))
        assertEquals("2026年10月18日", dates.capture("2026-10-18"))
        assertNull(dates.capture(null))
        assertNull(dates.range(null, null))
        assertEquals("2026年10月18日", dates.range(day, day))
        assertEquals("2026年10月18日 – 10月22日", dates.range(day, day.plusDays(4)))
        assertEquals(
            "2025年12月30日 – 2026年1月3日",
            dates.range(LocalDate.of(2025, 12, 30), LocalDate.of(2026, 1, 3)),
        )
    }

    @Test fun englishFormatsCaptureTimeWithoutConvertingItToTheDeviceZone() {
        val en = resources(Locale.US)
        val dates = JournalDates(en, use24Hour = false)
        assertEquals("Today", dates.galleryHeading(day, day))
        assertEquals("Yesterday", dates.galleryHeading(day, day.plusDays(1)))
        assertEquals("Sun, Oct 18, 2026", dates.heading(day))
        assertEquals("18 Oct 2026", JournalDates(resources(Locale.UK), true).date(day))
        assertEquals("Oct 18 – Oct 22, 2026", dates.range(day, day.plusDays(4)))
        val stamp = "2026-10-18 23:42:15"
        val title = dates.capture(stamp, seconds = true).orEmpty()
        assertTrue(title, title.contains("Oct 18, 2026") && title.contains("11:42:15") && title.endsWith("PM"))
        assertEquals("Oct 18, 2026 23:42", JournalDates(en, true).capture(stamp))
        assertEquals("Oct 18, 2026", dates.capture("2026-10-18 25:00:00"))
        assertEquals("Camera", friendlyAlbumName("Camera", en::getString))
        assertEquals("Screenshots", friendlyAlbumName("screenshots", en::getString))
        assertEquals("家人", friendlyAlbumName("家人", en::getString))
        assertEquals(en.getString(R.string.album_other_folder), friendlyAlbumName(null, en::getString))
    }

    @Test fun formatsDurationAndDistanceUsingResourceLocale() {
        val zh = resources(Locale.SIMPLIFIED_CHINESE)
        assertEquals("1 分钟", zh.formatRouteDuration(20))
        assertEquals("25 分钟", zh.formatRouteDuration(1_500))
        assertEquals("1 小时", zh.formatRouteDuration(3_600))
        assertEquals("1 小时 15 分钟", zh.formatRouteDuration(4_500))
        assertEquals("420 米", zh.formatRouteDistance(420))
        assertEquals("3.5 公里", zh.formatRouteDistance(3_500))
        val en = resources(Locale.US)
        assertEquals("1 hr 15 min", en.formatRouteDuration(4_500))
        assertEquals("420 m", en.formatRouteDistance(420))
        assertEquals("3.5 km", en.formatRouteDistance(3_500))
    }
}
