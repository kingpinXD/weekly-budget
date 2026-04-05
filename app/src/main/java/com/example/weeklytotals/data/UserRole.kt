package com.example.weeklytotals.data

import com.google.firebase.auth.FirebaseAuth

object UserRole {
    private const val ADMIN_EMAIL = "tanmay.bhattacharya.smit@gmail.com"

    fun isAdmin(): Boolean {
        return FirebaseAuth.getInstance().currentUser?.email == ADMIN_EMAIL
    }
}
