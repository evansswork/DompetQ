package com.example.dompetq

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Transaction(
    val id: String,
    val name: String,
    val amount: Long,
    val categoryId: String,
    val date: String
)

data class FinanceData(
    val categories: List<Category> = emptyList(),
    val transactions: List<Transaction> = emptyList()
)

class FinanceStore(context: Context) {

    private val preferences = context.getSharedPreferences(
        "dompet_harian",
        Context.MODE_PRIVATE
    )

    fun load(): FinanceData {
        val saved = preferences.getString("finance_data", null)
            ?: return FinanceData()

        val json = JSONObject(saved)
        val categoryArray = json.getJSONArray("categories")
        val transactionArray = json.getJSONArray("transactions")

        val categories = List(categoryArray.length()) { index ->
            val item = categoryArray.getJSONObject(index)
            Category(
                id = item.getString("id"),
                name = item.getString("name"),
                type = TransactionType.valueOf(item.getString("type"))
            )
        }

        val transactions = List(transactionArray.length()) { index ->
            val item = transactionArray.getJSONObject(index)
            Transaction(
                id = item.getString("id"),
                name = item.getString("name"),
                amount = item.getLong("amount"),
                categoryId = item.getString("categoryId"),
                date = item.getString("date")
            )
        }

        return FinanceData(categories, transactions)
    }

    fun save(data: FinanceData) {
        val categoryArray = JSONArray()
        for (category in data.categories) {
            categoryArray.put(
                JSONObject()
                    .put("id", category.id)
                    .put("name", category.name)
                    .put("type", category.type.name)
            )
        }

        val transactionArray = JSONArray()
        for (transaction in data.transactions) {
            transactionArray.put(
                JSONObject()
                    .put("id", transaction.id)
                    .put("name", transaction.name)
                    .put("amount", transaction.amount)
                    .put("categoryId", transaction.categoryId)
                    .put("date", transaction.date)
            )
        }

        val json = JSONObject()
            .put("categories", categoryArray)
            .put("transactions", transactionArray)

        preferences.edit().putString("finance_data", json.toString()).apply()
    }
}