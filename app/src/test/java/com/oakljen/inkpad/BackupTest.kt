package com.oakljen.inkpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupTest {
    private fun tempFolder(): Pair<File, DirFolder> {
        val dir = Files.createTempDirectory("inkpad-backup").toFile().apply { deleteOnExit() }
        return dir to DirFolder({ dir }, "Test", { true })
    }

    private fun notebookFile(bytes: String): File =
        File.createTempFile("notebook", ".inkpad").apply { writeText(bytes); deleteOnExit() }

    @Test
    fun mirrorWritesTheCopyAndDropsTheOldNameAfterARename() {
        val (dir, folder) = tempFolder()
        val id = "1a252f0ed1aaf7a"
        mirrorInto(folder, id, "Maths", notebookFile("v1"))
        mirrorInto(folder, "1a252f964d98171", "Other", notebookFile("other"))
        assertEquals("v1", File(dir, "Maths ($id).inkpad").readText())

        mirrorInto(folder, id, "Maths 2", notebookFile("v2"))
        assertFalse(File(dir, "Maths ($id).inkpad").exists())
        assertEquals("v2", File(dir, "Maths 2 ($id).inkpad").readText())
        assertTrue("another notebook's copy stays", File(dir, "Other (1a252f964d98171).inkpad").exists())
        assertEquals(listOf("Maths 2 ($id).inkpad", "Other (1a252f964d98171).inkpad"), folder.list().map { it.name }.sorted())
    }

    @Test
    fun listSkipsHalfWrittenFilesAndFolders() {
        val (dir, folder) = tempFolder()
        File(dir, "A (1a252f0ed1aaf7a).inkpad").writeText("a")
        File(dir, "B (1a252f964d98171).inkpad.tmp").writeText("b")
        File(dir, "notes.txt").writeText("c")
        File(dir, "Deleted").mkdirs()
        assertEquals(listOf("A (1a252f0ed1aaf7a).inkpad"), folder.list().map { it.name })
    }

    @Test
    fun moveToDeletedReplacesAnOlderDeletedCopy() {
        val (dir, folder) = tempFolder()
        val name = "A (1a252f0ed1aaf7a).inkpad"
        File(dir, "Deleted").mkdirs()
        File(dir, "Deleted/$name").writeText("old")
        File(dir, name).writeText("new")
        folder.moveToDeleted(name)
        assertFalse(File(dir, name).exists())
        assertEquals("new", File(dir, "Deleted/$name").readText())
        assertTrue(folder.list().isEmpty())
    }

    @Test
    fun copyIsCurrentOnlyWhenSameSizeAndNotOlder() {
        assertFalse(backupIsCurrent(null, 10, 100))
        assertTrue(backupIsCurrent(BackupEntry("a", 10, 100), 10, 100))
        assertTrue(backupIsCurrent(BackupEntry("a", 10, 200), 10, 100))
        assertFalse(backupIsCurrent(BackupEntry("a", 10, 99), 10, 100))
        assertFalse(backupIsCurrent(BackupEntry("a", 11, 200), 10, 100))
    }
}
