package com.example.weeklytotals.data

object Users {
    const val ADMIN_EMAIL = "tanmay.bhattacharya.smit@gmail.com"

    private val namesByEmail = mapOf(
        "sar.anwesha@gmail.com" to "Anu",
        ADMIN_EMAIL to "Tanu"
    )

    val allowedEmails: Set<String> = namesByEmail.keys

    fun nameFor(email: String?): String? = namesByEmail[email]

    fun otherName(email: String): String = namesByEmail.entries.first { it.key != email }.value
}
