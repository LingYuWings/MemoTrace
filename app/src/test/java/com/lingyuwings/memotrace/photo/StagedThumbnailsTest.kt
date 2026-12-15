package com.lingyuwings.memotrace.photo

import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StagedThumbnailsTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun cancellingAfterParallelPreparationKeepsCommittedFilesAndAllowsRetry() = runBlocking {
        val saved = directory.newFile()
        val progress = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = launch(Dispatchers.IO) {
            StagedThumbnails().use { pending ->
                pending.track(saved)
                pending.publish(saved.name)
                coroutineScope {
                    repeat(32) { launch { pending.track(directory.newFile()) } }
                }
                progress.complete(Unit)
                awaitCancellation()
            }
        }
        progress.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(listOf(saved), directory.root.listFiles()!!.toList())
        val retry = directory.newFile()
        StagedThumbnails().use {
            it.track(retry)
            it.publish(retry.name)
        }
        assertTrue(retry.isFile)
    }

    @Test fun exceptionalExitDoesNotDeleteUnrelatedFiles() {
        val other = directory.newFile()
        try {
            StagedThumbnails().use {
                it.track(directory.newFile())
                throw CancellationException()
            }
        } catch (_: CancellationException) {
            assertEquals(listOf(other), directory.root.listFiles()!!.toList())
        }
    }
}
