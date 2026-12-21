package com.lingyuwings.memotrace.ui

import androidx.room.Room
import com.google.gson.JsonParser
import com.lingyuwings.memotrace.backup.BackupResult
import com.lingyuwings.memotrace.backup.ExportFormat
import com.lingyuwings.memotrace.backup.JournalBackup
import com.lingyuwings.memotrace.trip.MAX_NOTE_LENGTH
import com.lingyuwings.memotrace.trip.Trip
import com.lingyuwings.memotrace.trip.TripDatabase
import com.lingyuwings.memotrace.trip.TripNote
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripNotesTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun newDatabase() = Room.inMemoryDatabaseBuilder(app, TripDatabase::class.java)
        .allowMainThreadQueries().build()
    private val db = newDatabase()
    private val dao = db.tripNoteDao()
    private val day = LocalDate.of(2024, 2, 29)

    @After fun close() = db.close()

    @Test fun upgradeFromPublishedVersionSixPreservesTripAndSupportsNoteCascade() = runBlocking {
        val file = "notes-migration.db"
        val schema = File("schemas/com.lingyuwings.memotrace.trip.TripDatabase/6.json")
        val entities = JsonParser.parseString(schema.readText()).asJsonObject
            .getAsJsonObject("database").getAsJsonArray("entities")
        app.openOrCreateDatabase(file, 0, null).use { sql ->
            for (item in entities) {
                val entity = item.asJsonObject
                fun execute(statement: String) = sql.execSQL(
                    statement.replace("\${TABLE_NAME}", entity["tableName"].asString),
                )
                execute(entity["createSql"].asString)
                entity.getAsJsonArray("indices")?.forEach { execute(it.asJsonObject["createSql"].asString) }
            }
            sql.execSQL("INSERT INTO trips (title,note,backupId) VALUES ('trip','intro','stable')")
            sql.version = 6
        }
        val migrated = Room.databaseBuilder(app, TripDatabase::class.java, file)
            .addMigrations(TripDatabase.migration6To7).build()
        try {
            val trip = migrated.tripDao().snapshot().single()
            assertEquals("intro", trip.note)
            assertEquals("stable", trip.backupId)
            migrated.tripNoteDao().insert(TripNote(trip.id, day.toString(), "memo"))
            migrated.tripDao().deleteById(trip.id)
            assertTrue(migrated.tripNoteDao().snapshot(trip.id).isEmpty())
        } finally {
            migrated.close()
        }
    }

    @Test fun daysAndCreationOrderAreStableAndEditsStayInOneTrip() = runBlocking {
        val trip = db.tripDao().insert(Trip("甲", note = "简介"))
        val other = db.tripDao().insert(Trip("乙"))
        val first = dao.insert(TripNote(trip, day.toString(), "1"))
        dao.insert(TripNote(trip, day.plusDays(1).toString(), "2"))
        dao.insert(TripNote(trip, day.toString(), "3"))
        dao.insert(TripNote(other, day.toString(), "4"))
        suspend fun texts() = dao.observe(trip).first().map { it.body }
        assertEquals(listOf("2", "3", "1"), texts())
        assertEquals(0, dao.edit(other, first, day.toString(), "overwrite"))
        assertEquals(0, dao.delete(other, first))
        assertEquals(1, dao.edit(trip, first, day.plusDays(2).toString(), "5"))
        assertEquals(listOf("5", "2", "3"), texts())
        assertEquals("简介", db.tripDao().findById(trip)!!.note)
    }

    @Test fun cardCountsNotesWithoutLoadingBodiesAndFallsBackToJournalDates() = runBlocking {
        val trip = db.tripDao().insert(Trip("笔记"))
        val other = db.tripDao().insert(Trip("相册"))
        val first = dao.insert(TripNote(trip, day.toString(), "文".repeat(MAX_NOTE_LENGTH)))
        dao.insert(TripNote(trip, day.plusDays(4).toString(), "另一篇"))
        dao.insert(TripNote(other, day.plusDays(5).toString(), "笔记"))
        val photos = TripCardSummary(2, listOf("cover"), day, day.plusDays(1))
        suspend fun cards() = mergeTripSummaries(mapOf(other to photos), dao.observeSummaries().first())

        assertEquals(TripCardSummary(0, emptyList(), day, day.plusDays(4), 2), cards()[trip])
        assertEquals(photos.copy(noteCount = 1), cards()[other])
        dao.edit(trip, first, day.plusDays(6).toString(), "新日期")
        assertEquals(day.plusDays(6), cards()[trip]?.lastDate)
        dao.delete(trip, first)
        assertEquals(1, cards()[trip]?.noteCount)
        db.tripDao().deleteById(trip)
        assertNull(cards()[trip])
    }

    @Test fun editingProtectsDraftHandlesWriteFailureAndRequiresConfirmation() = runBlocking {
        val id = db.tripDao().insert(Trip("独立笔记"))
        val editor = NoteEditor(id, dao, this)
        editor.create(day)
        editor.changeBody(" \n ")
        assertFalse(editor.panel!!.canSave)
        editor.changeBody("x".repeat(MAX_NOTE_LENGTH + 1))
        assertFalse(editor.panel!!.canSave)
        val text = "  旅行\n\n🌻  "
        editor.changeBody(text)
        editor.back()
        assertEquals(NotePrompt.DISCARD, editor.panel!!.prompt)
        editor.cancelPrompt()
        assertEquals(text, editor.panel!!.body)
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail BEFORE INSERT ON trip_notes BEGIN SELECT RAISE(ABORT, 'test'); END")
        editor.save()!!.join()
        assertTrue(editor.panel!!.failed)
        assertEquals(text, editor.panel!!.body)
        sql.execSQL("DROP TRIGGER fail")
        val save = editor.save()!!
        assertNull(editor.save())
        save.join()
        assertNull(editor.panel)
        editor.open(dao.snapshot(id).single())
        editor.edit()
        editor.changeDay(day.plusDays(1))
        editor.back()
        assertEquals(NotePrompt.DISCARD, editor.panel!!.prompt)
        editor.cancelPrompt()
        editor.save()!!.join()
        val updated = dao.snapshot(id).single()
        assertEquals(day.plusDays(1).toString(), updated.day)
        assertEquals(text, updated.body)
        editor.open(updated)
        editor.requestDelete()
        editor.cancelPrompt()
        assertEquals(1, dao.snapshot(id).size)
        editor.requestDelete()
        editor.confirm()!!.join()
        assertTrue(dao.snapshot(id).isEmpty())
    }

    @Test fun plainAndEncryptedJournalsKeepMultilineNotesAndDoNotOverwriteOnRepeat() = runBlocking {
        val id = db.tripDao().insert(Trip("无照片", note = "简介"))
        val text = "  {\"游记\"} 🌏\n\n" + "长文".repeat(40000)
        dao.insert(TripNote(id, day.toString(), text))
        dao.insert(TripNote(id, day.toString(), "第二篇"))
        db.tripDao().insert(Trip("空旅行"))
        for (secret in listOf(null, "example".toCharArray())) {
            val file = File(app.cacheDir, "with-notes.json")
            JournalBackup(app, db).export(file.outputStream(), secret, ExportFormat.JSON)
            val json = file.readText()
            assertTrue(json.contains("\"version\":2"))
            assertEquals(secret == null, json.contains("第二篇"))
            val target = newDatabase()
            try {
                val backup = JournalBackup(app, target)
                if (secret == null) {
                    for (invalid in listOf(
                        json.replace("第二篇", "第三篇"),
                        json.replace("2024-02-29", "2024-02-30"),
                        json.replace("\"noteCount\":2", "\"noteCount\":1"),
                    )) {
                        file.writeText(invalid)
                        assertTrue(runCatching { backup.restore(file, secret) }.isFailure)
                        assertTrue(target.tripDao().snapshot().isEmpty())
                    }
                    file.writeText(json)
                }
                assertEquals(BackupResult(2, 0), backup.restore(file, secret))
                val trip = target.tripDao().snapshot().first()
                val notes = target.tripNoteDao()
                assertEquals(listOf("第二篇", text), notes.observe(trip.id).first().map { it.body })
                val first = notes.snapshot(trip.id).first()
                notes.edit(trip.id, first.id, first.day, "本机修改")
                assertEquals(BackupResult(0, 0, 2), backup.restore(file, secret))
                assertEquals("本机修改", notes.snapshot(trip.id).first().body)
            } finally {
                target.close()
            }
        }
    }
}
