package com.example.dompetq

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.example.dompetq.databinding.ActivityMainBinding
import com.example.dompetq.databinding.ItemTransactionBinding
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: FinanceStore
    private lateinit var data: FinanceData

    private val locale = Locale.forLanguageTag("id-ID")
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    private val rupiahFormat = NumberFormat.getIntegerInstance(locale)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        store = FinanceStore(this)
        data = store.load()

        binding.btnCategories.setOnClickListener { showCategoryTypes() }
        binding.btnIncome.setOnClickListener {
            showTransactionForm(TransactionType.INCOME)
        }
        binding.btnExpense.setOnClickListener {
            showTransactionForm(TransactionType.EXPENSE)
        }

        renderTransactions()
    }

    private fun saveData(updated: FinanceData) {
        store.save(updated)
        data = updated
        renderTransactions()
    }

    private fun renderTransactions() {
        val categories = data.categories.associateBy { it.id }
        val transactions = data.transactions.asReversed().sortedByDescending { it.date }

        binding.transactionList.removeAllViews()
        binding.tvEmpty.isVisible = transactions.isEmpty()

        for (transaction in transactions) {
            val category = categories.getValue(transaction.categoryId)
            val isIncome = category.type == TransactionType.INCOME
            val sign = if (isIncome) "+" else "−"
            val color = "#62486D"
            val date = LocalDate.parse(transaction.date).format(dateFormat)

            val row = ItemTransactionBinding.inflate(
                layoutInflater,
                binding.transactionList,
                false
            )

            row.tvName.text = transaction.name
            row.tvDetail.text = "${category.name} · $date"
            row.tvAmount.text = "${sign}Rp${rupiahFormat.format(transaction.amount)}"
            row.tvAmount.setTextColor(Color.parseColor(color))
            row.btnActions.contentDescription = "Aksi ${transaction.name}"
            row.btnActions.setOnClickListener {
                showTransactionActions(transaction, category.type)
            }

            binding.transactionList.addView(row.root)
        }
    }

    private fun showCategoryTypes() {
        val types = TransactionType.values()

        AlertDialog.Builder(this)
            .setTitle("Jenis kategori")
            .setItems(types.map { it.label }.toTypedArray()) { _, index ->
                showCategories(types[index])
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showCategories(type: TransactionType) {
        val categories = data.categories.filter { it.type == type }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Kategori ${type.label.lowercase()}")
            .setPositiveButton("Tambah kategori") { _, _ ->
                showCategoryForm(type) { showCategories(type) }
            }
            .setNegativeButton("Kembali") { _, _ -> showCategoryTypes() }

        if (categories.isEmpty()) {
            dialog.setMessage("Belum ada kategori.")
        } else {
            dialog.setItems(categories.map { it.name }.toTypedArray()) { _, index ->
                showCategoryActions(categories[index])
            }
        }

        dialog.show()
    }

    private fun showCategoryActions(category: Category) {
        AlertDialog.Builder(this)
            .setTitle(category.name)
            .setItems(arrayOf("Ubah nama", "Hapus")) { _, index ->
                if (index == 0) {
                    showCategoryForm(category.type, category) {
                        showCategories(category.type)
                    }
                } else {
                    confirmDelete(category.name) {
                        val updated = try {
                            CategoryFeature.delete(data, category)
                        } catch (error: IllegalArgumentException) {
                            Toast.makeText(this, error.message, Toast.LENGTH_SHORT).show()
                            showCategories(category.type)
                            return@confirmDelete
                        }

                        saveData(updated)
                        showCategories(category.type)
                    }
                }
            }
            .setNegativeButton("Kembali") { _, _ -> showCategories(category.type) }
            .show()
    }

    private fun showCategoryForm(
        type: TransactionType,
        existing: Category? = null,
        onSaved: () -> Unit
    ) {
        val input = EditText(this).apply {
            hint = "Nama kategori"
            setSingleLine()
            setText(existing?.name.orEmpty())
        }
        val action = if (existing == null) "Tambah" else "Ubah"

        showForm(
            title = "$action kategori ${type.label.lowercase()}",
            form = formLayout().apply { addView(input) },
            onSave = save@{
                val updated = try {
                    CategoryFeature.save(data, type, input.text.toString(), existing)
                } catch (error: IllegalArgumentException) {
                    input.error = error.message
                    return@save false
                }

                saveData(updated)
                true
            },
            onSaved = onSaved
        )
    }

    private fun showTransactionForm(
        type: TransactionType,
        existing: Transaction? = null
    ) {
        val categories = data.categories.filter { it.type == type }
        if (categories.isEmpty()) {
            showCategoryForm(type) { showTransactionForm(type, existing) }
            return
        }

        var date = existing?.let { LocalDate.parse(it.date) } ?: LocalDate.now()

        val nameInput = EditText(this).apply {
            hint = "Nama transaksi"
            setSingleLine()
            setText(existing?.name.orEmpty())
        }

        val amountInput = EditText(this).apply {
            hint = "Nominal rupiah"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(existing?.amount?.toString().orEmpty())
        }

        val selectedIndex = categories.indexOfFirst { it.id == existing?.categoryId }
        val categoryInput = Spinner(this).apply {
            contentDescription = "Kategori transaksi"
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                categories
            ).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(selectedIndex.coerceAtLeast(0))
        }

        val dateButton = Button(this).apply {
            isAllCaps = false
            text = date.format(dateFormat)
            setOnClickListener {
                DatePickerDialog(
                    this@MainActivity,
                    { _, year, month, day ->
                        date = LocalDate.of(year, month + 1, day)
                        text = date.format(dateFormat)
                    },
                    date.year,
                    date.monthValue - 1,
                    date.dayOfMonth
                ).show()
            }
        }

        val action = if (existing == null) "Catat" else "Ubah"

        showForm(
            title = "$action ${type.label.lowercase()}",
            form = formLayout().apply {
                addView(nameInput)
                addView(amountInput)
                addView(categoryInput)
                addView(dateButton)
            },
            onSave = save@{
                val name = nameInput.text.toString().trim()
                if (name.isEmpty()) {
                    nameInput.error = "Isi nama transaksi."
                    return@save false
                }

                val amount = amountInput.text.toString().trim().toLongOrNull()
                if (amount == null || amount <= 0L) {
                    amountInput.error = "Isi nominal rupiah lebih dari 0."
                    return@save false
                }

                val category = categoryInput.selectedItem as? Category
                    ?: return@save false

                val transaction = Transaction(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = name,
                    amount = amount,
                    categoryId = category.id,
                    date = date.toString()
                )

                val transactions = if (existing == null) {
                    data.transactions + transaction
                } else {
                    data.transactions.map {
                        if (it.id == transaction.id) transaction else it
                    }
                }

                saveData(data.copy(transactions = transactions))
                true
            }
        )
    }

    private fun showTransactionActions(transaction: Transaction, type: TransactionType) {
        AlertDialog.Builder(this)
            .setTitle(transaction.name)
            .setItems(arrayOf("Ubah", "Hapus")) { _, index ->
                if (index == 0) {
                    showTransactionForm(type, transaction)
                } else {
                    confirmDelete(transaction.name) {
                        val transactions = data.transactions.filterNot {
                            it.id == transaction.id
                        }
                        saveData(data.copy(transactions = transactions))
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDelete(name: String, onConfirm: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("Hapus $name?")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ -> onConfirm() }
            .show()
    }

    private fun showForm(
        title: String,
        form: LinearLayout,
        onSave: () -> Boolean,
        onSaved: () -> Unit = {}
    ) {
        val scroll = ScrollView(this).apply { addView(form) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan", null)
            .show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (onSave()) {
                dialog.dismiss()
                onSaved()
            }
        }
    }

    private fun formLayout(): LinearLayout {
        val padding = (20 * resources.displayMetrics.density).toInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, padding / 2)
        }
    }
}