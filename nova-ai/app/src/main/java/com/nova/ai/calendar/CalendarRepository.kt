package com.nova.ai.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

data class CalendarEvent(val eventId: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean, val location: String?, val calendarName: String?)
data class WritableCalendar(val id: Long, val name: String, val account: String, val primary: Boolean)

object Conflicts {
    fun overlaps(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long) = aStart < bEnd && bStart < aEnd
    fun find(start: Long, end: Long, events: List<CalendarEvent>) = events.filter { !it.allDay && overlaps(start, end, it.begin, it.end) }
}

@Singleton
class CalendarRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private fun require(p: String) { if (ContextCompat.checkSelfPermission(context, p) != PackageManager.PERMISSION_GRANTED) throw SecurityException(p) }

    suspend fun events(from: Long, to: Long): List<CalendarEvent> = withContext(Dispatchers.IO) {
        require(Manifest.permission.READ_CALENDAR)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        val out = mutableListOf<CalendarEvent>()
        context.contentResolver.query(uri, arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        ), null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) out += CalendarEvent(c.getLong(0), c.getString(1) ?: "", c.getLong(2), c.getLong(3), c.getInt(4) == 1, c.getString(5), c.getString(6))
        }
        out
    }

    suspend fun writableCalendars(): List<WritableCalendar> = withContext(Dispatchers.IO) {
        require(Manifest.permission.READ_CALENDAR)
        val out = mutableListOf<WritableCalendar>()
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, arrayOf(
            CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        ), "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?", arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null)?.use { c ->
            while (c.moveToNext()) out += WritableCalendar(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getInt(3) == 1)
        }
        out.sortedByDescending { it.primary }
    }

    /** Inserts an event (optionally recurring via RRULE and with attendees) and verifies it by reading it back. */
    suspend fun createEvent(title: String, start: Long, end: Long, description: String?, location: String?, rrule: String?, reminderMinutes: Int?, attendees: List<String>): Long =
        withContext(Dispatchers.IO) {
            require(Manifest.permission.WRITE_CALENDAR)
            val cal = writableCalendars().firstOrNull() ?: error("No writable calendar on this device")
            val v = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, cal.id)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                description?.let { put(CalendarContract.Events.DESCRIPTION, it) }
                location?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
                if (rrule != null) { put(CalendarContract.Events.RRULE, rrule); put(CalendarContract.Events.DURATION, "PT${(end - start) / 60000}M") }
                else put(CalendarContract.Events.DTEND, end)
                if (attendees.isNotEmpty()) put(CalendarContract.Events.HAS_ATTENDEE_DATA, 1)
            }
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: error("Insert failed")
            val id = ContentUris.parseId(uri)
            reminderMinutes?.let {
                context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, id); put(CalendarContract.Reminders.MINUTES, it)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                })
            }
            attendees.forEach { email ->
                context.contentResolver.insert(CalendarContract.Attendees.CONTENT_URI, ContentValues().apply {
                    put(CalendarContract.Attendees.EVENT_ID, id); put(CalendarContract.Attendees.ATTENDEE_EMAIL, email)
                    put(CalendarContract.Attendees.ATTENDEE_TYPE, CalendarContract.Attendees.TYPE_REQUIRED)
                    put(CalendarContract.Attendees.ATTENDEE_RELATIONSHIP, CalendarContract.Attendees.RELATIONSHIP_ATTENDEE)
                })
            }
            val verified = context.contentResolver.query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                arrayOf(CalendarContract.Events.TITLE), null, null, null)?.use { it.moveToFirst() && it.getString(0) == title } ?: false
            check(verified) { "Event could not be verified" }
            id
        }
}
