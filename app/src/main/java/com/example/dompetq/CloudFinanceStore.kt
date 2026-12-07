package com.example.dompetq

import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import java.time.LocalDate
import java.time.format.DateTimeParseException

class CloudFinanceStore(private val db: FirebaseFirestore) {
    fun saveProfile(uid: String, email: String): Task<Void> =
        user(uid).set(mapOf("email" to email))
    fun observe(
        uid: String,
        onData: (FinanceData, fromCache: Boolean, pending: Boolean) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration = records(uid).addSnapshotListener(MetadataChanges.INCLUDE) { result, error ->
        if (error != null) {
            onError(error)
        } else if (result != null) {
            val data = try {
                readData(result)
            } catch (invalidData: IllegalArgumentException) {
                onError(invalidData)
                return@addSnapshotListener
            } catch (invalidDate: DateTimeParseException) {
                onError(invalidDate)
                return@addSnapshotListener
            }
            onData(data, result.metadata.isFromCache, result.metadata.hasPendingWrites())
        }
    }

    fun save(uid: String, before: FinanceData, after: FinanceData): Task<Void> {
        val collection = records(uid)
        val previous = before.documents()
        val current = after.documents()
        val batch = db.batch()
        for (id in previous.keys - current.keys) {
            batch.delete(collection.document(id))
        }
        for ((id, record) in current) {
            if (record != previous[id]) batch.set(collection.document(id), record)
        }
        return batch.commit()
    }

    private fun user(uid: String) = db.collection("users").document(uid)

    private fun records(uid: String) = user(uid).collection("records")

    private fun FinanceData.documents(): Map<String, Map<String, Any>> = buildMap {
        for (category in categories) {
            put(category.id, mapOf(
                "kind" to "category", "name" to category.name, "type" to category.type.name
            ))
        }
        for (transaction in transactions) {
            put(transaction.id, mapOf(
                "kind" to "transaction",
                "name" to transaction.name,
                "amount" to transaction.amount,
                "categoryId" to transaction.categoryId,
                "date" to transaction.date
            ))
        }
    }

    private fun readData(result: QuerySnapshot): FinanceData {
        val categories = mutableListOf<Category>()
        val transactions = mutableListOf<Transaction>()
        for (record in result) {
            val name = record.required("name")
            when (record.required("kind")) {
                "category" -> categories += Category(
                    record.id, name, TransactionType.valueOf(record.required("type"))
                )
                "transaction" -> transactions += Transaction(
                    record.id,
                    name,
                    requireNotNull(record.get("amount") as? Long).also { require(it > 0) },
                    record.required("categoryId"),
                    LocalDate.parse(record.required("date")).toString()
                )
                else -> throw IllegalArgumentException("Jenis dokumen tidak dikenal")
            }
        }
        return FinanceData(categories, transactions)
    }

    private fun DocumentSnapshot.required(field: String): String =
        requireNotNull(get(field) as? String).also { require(it.isNotBlank()) }
}
