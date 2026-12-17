package com.tzerone.tzphotoedit.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectNamingTest {

    @Test
    fun `recognizes default placeholder project names`() {
        assertTrue(AppStorageManager.isDefaultProjectName(""))
        assertTrue(AppStorageManager.isDefaultProjectName("  "))
        assertTrue(AppStorageManager.isDefaultProjectName("Default"))
        assertTrue(AppStorageManager.isDefaultProjectName("Untitled Design"))
        assertTrue(AppStorageManager.isDefaultProjectName("Default project"))
        assertTrue(AppStorageManager.isDefaultProjectName("New Project"))
        assertFalse(AppStorageManager.isDefaultProjectName("My project 1"))
        assertFalse(AppStorageManager.isDefaultProjectName("YouTube Thumbnail"))
    }

    @Test
    fun `auto increments My project 1 2 3 sequentially`() {
        assertEquals(
            "My project 1",
            AppStorageManager.suggestNextDefaultProjectName(emptyList())
        )
        assertEquals(
            "My project 2",
            AppStorageManager.suggestNextDefaultProjectName(listOf("My project 1"))
        )
        assertEquals(
            "My project 3",
            AppStorageManager.suggestNextDefaultProjectName(listOf("Poster", "My project 1", "My project 2"))
        )
        assertEquals(
            "My project 6",
            AppStorageManager.suggestNextDefaultProjectName(listOf("my project 2", "My Project 5"))
        )
    }
}
