package com.example.weeklytotals

import com.example.weeklytotals.data.Users
import com.example.weeklytotals.util.EntryTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsersTest {

    private val anu = "sar.anwesha@gmail.com"
    private val tanu = "tanmay.bhattacharya.smit@gmail.com"

    @Test
    fun `names for both users`() {
        assertEquals("Anu", Users.nameFor(anu))
        assertEquals("Tanu", Users.nameFor(tanu))
    }

    @Test
    fun `unknown or missing email has no name`() {
        assertNull(Users.nameFor("someone@example.com"))
        assertNull(Users.nameFor(null))
    }

    @Test
    fun `allowed emails are exactly the two users`() {
        assertEquals(setOf(anu, tanu), Users.allowedEmails)
    }

    @Test
    fun `admin is Tanu`() {
        assertEquals(tanu, Users.ADMIN_EMAIL)
    }

    @Test
    fun `other name is the other user`() {
        assertEquals("Tanu", Users.otherName(anu))
        assertEquals("Anu", Users.otherName(tanu))
    }

    @Test
    fun `time line gets the creator name`() {
        assertEquals("Today · 4:00 PM · Anu", EntryTime.withCreator("Today · 4:00 PM", anu))
    }

    @Test
    fun `time line without a known creator is unchanged`() {
        assertEquals("Today · 4:00 PM", EntryTime.withCreator("Today · 4:00 PM", null))
        assertEquals("Today · 4:00 PM", EntryTime.withCreator("Today · 4:00 PM", "someone@example.com"))
    }
}
