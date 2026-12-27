package io.echomuse.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneId
import java.time.ZonedDateTime

class NoticeSchedulerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("Europe/Madrid")

    @Test
    fun addListRemove_persistsAcrossInstances() {
        val dir = tempFolder.newFolder("notices")
        val scheduler = NoticeScheduler(dir)

        val added = scheduler.add(
            ScheduledNotice(
                name = "morning_brief",
                prompt = "  Summarize today's weather and calendar  ",
                showHour = 8,
                showMinute = 30,
                durationMinutes = 120,
                days = setOf(1, 2, 3, 4, 5),
            ),
        )
        assertEquals("Summarize today's weather and calendar", added.prompt)
        assertEquals(1, scheduler.list().size)

        val reloaded = NoticeScheduler(dir)
        assertEquals(1, reloaded.list().size)
        assertEquals(added, reloaded.list().first())

        assertTrue(reloaded.remove("morning_brief"))
        assertFalse(reloaded.remove("morning_brief"))
        assertTrue(NoticeScheduler(dir).list().isEmpty())
    }

    @Test
    fun nameValidation_enforcesRegex() {
        val scheduler = NoticeScheduler(tempFolder.newFolder("validate"))

        assertTrue(NoticeScheduler.isValidName("a"))
        assertTrue(NoticeScheduler.isValidName("morning_brief-01"))
        assertTrue(NoticeScheduler.isValidName("a".repeat(32)))

        val invalidNames = listOf("", "Upper", "has space", "bad.dot", "a".repeat(33), "café")
        for (bad in invalidNames) {
            assertFalse("expected invalid: $bad", NoticeScheduler.isValidName(bad))
            var threw = false
            try {
                scheduler.add(ScheduledNotice(bad, "Prompt", 9, 0))
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("expected IllegalArgumentException for '$bad'", threw)
        }
    }

    @Test
    fun maxSchedules_capsAtEightButAllowsUpdates() {
        val scheduler = NoticeScheduler(tempFolder.newFolder("cap"))
        for (i in 1..8) {
            scheduler.add(ScheduledNotice("notice_$i", "Prompt $i", 8, i))
        }
        assertEquals(8, scheduler.list().size)

        // Updating an existing schedule succeeds even when at capacity.
        scheduler.add(ScheduledNotice("notice_1", "Updated prompt", 7, 45))
        assertEquals(8, scheduler.list().size)
        assertEquals("Updated prompt", scheduler.list().first { it.name == "notice_1" }.prompt)

        // Adding a 9th distinct schedule fails.
        var threw = false
        try {
            scheduler.add(ScheduledNotice("notice_9", "Overflow", 10, 0))
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue("expected IllegalStateException on 9th schedule", threw)
    }

    @Test
    fun dueNotices_respectsLeadTimeGraceWindowDaysAndLastSentDate() {
        val scheduler = NoticeScheduler(tempFolder.newFolder("due"))
        // 2026-12-28 is a Monday (ISO dayOfWeek = 1)
        scheduler.add(
            ScheduledNotice(
                name = "weekday_standup",
                prompt = "Prepare standup summary",
                showHour = 9,
                showMinute = 0,
                days = setOf(1, 2, 3, 4, 5),
            ),
        )

        // 08:49 -> too early (lead time is 10 min -> 08:50)
        assertTrue(scheduler.dueNotices(ZonedDateTime.of(2026, 12, 28, 8, 49, 0, 0, zone)).isEmpty())

        // 08:50 -> due
        val atTrigger = ZonedDateTime.of(2026, 12, 28, 8, 50, 0, 0, zone)
        assertEquals(listOf("weekday_standup"), scheduler.dueNotices(atTrigger).map { it.name })

        // 10:00 -> still due (exactly 60 min after 09:00)
        val atDeadline = ZonedDateTime.of(2026, 12, 28, 10, 0, 0, 0, zone)
        assertEquals(listOf("weekday_standup"), scheduler.dueNotices(atDeadline).map { it.name })

        // 10:01 -> missed by > 60 min
        val pastDeadline = ZonedDateTime.of(2026, 12, 28, 10, 1, 0, 0, zone)
        assertTrue(scheduler.dueNotices(pastDeadline).isEmpty())

        // Sunday 2026-12-27 at 08:55 -> not in Mon-Fri
        val sunday = ZonedDateTime.of(2026, 12, 27, 8, 55, 0, 0, zone)
        assertTrue(scheduler.dueNotices(sunday).isEmpty())

        // Mark sent for Monday -> no longer due on Monday, still due on Tuesday
        assertTrue(scheduler.markSent("weekday_standup", atTrigger))
        assertTrue(scheduler.dueNotices(ZonedDateTime.of(2026, 12, 28, 9, 5, 0, 0, zone)).isEmpty())
        assertEquals(
            listOf("weekday_standup"),
            scheduler.dueNotices(ZonedDateTime.of(2026, 12, 29, 8, 50, 0, 0, zone)).map { it.name },
        )
    }

    @Test
    fun dueNotices_handlesMidnightWrapAround() {
        val scheduler = NoticeScheduler(tempFolder.newFolder("midnight"))
        scheduler.add(
            ScheduledNotice(
                name = "midnight_check",
                prompt = "New day summary",
                showHour = 0,
                showMinute = 5,
            ),
        )
        scheduler.add(
            ScheduledNotice(
                name = "late_night",
                prompt = "Late night wrap",
                showHour = 23,
                showMinute = 50,
            ),
        )

        // 23:55 on Dec 27 -> triggers midnight_check (00:05 on Dec 28) AND late_night (23:50 on Dec 27)
        val preMidnight = ZonedDateTime.of(2026, 12, 27, 23, 55, 0, 0, zone)
        assertEquals(
            setOf("midnight_check", "late_night"),
            scheduler.dueNotices(preMidnight).map { it.name }.toSet(),
        )

        // Mark midnight_check sent at 23:55 -> records target date 2026-12-28, so it doesn't refire at 00:05
        scheduler.markSent("midnight_check", preMidnight)
        val postMidnight = ZonedDateTime.of(2026, 12, 28, 0, 10, 0, 0, zone)
        assertEquals(listOf("late_night"), scheduler.dueNotices(postMidnight).map { it.name })
    }
}
