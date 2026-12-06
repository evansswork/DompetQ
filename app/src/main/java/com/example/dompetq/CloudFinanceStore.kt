package com.example.dompetq

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestore

class CloudFinanceStore(private val db: FirebaseFirestore) {
    fun saveProfile(uid: String, email: String): Task<Void> =
        db.collection("users").document(uid).set(mapOf("email" to email))
}
