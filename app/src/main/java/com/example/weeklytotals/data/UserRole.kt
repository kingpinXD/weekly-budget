package com.example.weeklytotals.data

import com.google.firebase.auth.FirebaseAuth

object UserRole {
    fun isAdmin(): Boolean {
        return FirebaseAuth.getInstance().currentUser?.email == Users.ADMIN_EMAIL
    }
}
