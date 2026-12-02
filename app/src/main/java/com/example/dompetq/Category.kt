package com.example.dompetq

import java.util.UUID

enum class TransactionType(val label: String) {
    INCOME("Pemasukan"),
    EXPENSE("Pengeluaran")
}

data class Category(
    val id: String,
    val name: String,
    val type: TransactionType
) {
    override fun toString(): String = name
}

object CategoryFeature {

    fun save(
        data: FinanceData,
        type: TransactionType,
        name: String,
        existing: Category?
    ): FinanceData {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Isi nama kategori." }

        val duplicate = data.categories.any {
            it.type == type &&
                    it.id != existing?.id &&
                    it.name.equals(cleanName, ignoreCase = true)
        }
        require(!duplicate) { "Nama kategori sudah ada." }

        val categories = if (existing == null) {
            data.categories + Category(UUID.randomUUID().toString(), cleanName, type)
        } else {
            data.categories.map {
                if (it.id == existing.id) it.copy(name = cleanName) else it
            }
        }

        return data.copy(categories = categories)
    }

    fun delete(data: FinanceData, category: Category): FinanceData {
        require(data.transactions.none { it.categoryId == category.id }) {
            "Kategori ini masih dipakai oleh transaksi."
        }

        return data.copy(
            categories = data.categories.filterNot { it.id == category.id }
        )
    }
}