package com.example.dompetq

import android.app.DatePickerDialog
import android.os.Bundle
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.Log
import android.util.Patterns
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.example.dompetq.databinding.ActivityMainBinding
import com.example.dompetq.databinding.ItemTransactionBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import java.math.BigInteger
import java.text.NumberFormat
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    private data class Totals(
        val income: BigInteger,
        val expense: BigInteger
    ) {
        val balance: BigInteger
            get() = income - expense
    }

    private data class TransactionFilter(
        val label: String,
        val type: TransactionType? = null,
        val categoryId: String? = null
    )

    private enum class TransactionSort(val label: String) {
        NEWEST("Terbaru"),
        OLDEST("Terlama"),
        HIGHEST("Nominal terbesar"),
        LOWEST("Nominal terkecil")
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: FinanceStore
    private lateinit var data: FinanceData
    private val auth by lazy {
        FirebaseApp.getApps(this).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            ?.let { FirebaseAuth.getInstance(it) }
    }
    private val cloud by lazy { CloudFinanceStore(FirebaseFirestore.getInstance()) }
    private val authListener = FirebaseAuth.AuthStateListener { active ->
        if (active.currentUser?.uid != account?.uid) useAccount(active.currentUser)
    }
    private var account: FirebaseUser? = null
    private var cloudListener: ListenerRegistration? = null
    private var cloudReady = false
    private var authInProgress = false
    private val accountBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setAccountPageVisible(false)
    }

    private val locale = Locale.forLanguageTag("id-ID")
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
    private val rupiahFormat = NumberFormat.getIntegerInstance(locale)

    private val allTransactions = TransactionFilter("Semua transaksi")
    private var selectedFilter = allTransactions
    private var selectedSort = TransactionSort.NEWEST

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            binding.actionBar.isVisible = !accountBack.isEnabled &&
                !insets.isVisible(WindowInsetsCompat.Type.ime())
            insets
        }

        store = FinanceStore(this)
        onBackPressedDispatcher.addCallback(this, accountBack)
        bindAccountPage()
        binding.btnAccount.setOnClickListener { setAccountPageVisible(true) }
        binding.btnCategories.setOnClickListener { showCategoryTypes() }
        binding.btnIncome.setOnClickListener {
            showTransactionForm(TransactionType.INCOME)
        }
        binding.btnExpense.setOnClickListener {
            showTransactionForm(TransactionType.EXPENSE)
        }
        binding.btnReport.setOnClickListener { showMonthlyReportForm() }
        binding.btnFilter.setOnClickListener { showTransactionFilter() }
        binding.btnSort.setOnClickListener { showTransactionSort() }
        binding.etSearch.doAfterTextChanged { renderTransactions() }

        useAccount(auth?.currentUser)
        binding.accountPanel.authMode.check(savedInstanceState?.getInt("authMode") ?: R.id.btnSignInMode)
        if (savedInstanceState?.getBoolean("accountPage") == true) setAccountPageVisible(true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("accountPage", accountBack.isEnabled)
        outState.putInt("authMode", binding.accountPanel.authMode.checkedButtonId)
    }

    override fun onStart() {
        super.onStart()
        auth?.addAuthStateListener(authListener)
    }

    override fun onStop() {
        auth?.removeAuthStateListener(authListener)
        super.onStop()
    }

    override fun onDestroy() {
        cloudListener?.remove()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        renderDashboard()
    }

    private fun saveData(updated: FinanceData) {
        val user = account
        if (user == null) {
            store.save(updated)
        } else {
            cloud.save(user.uid, data, updated)
                .addOnSuccessListener(this) {
                    if (account?.uid == user.uid) toast(getString(R.string.cloud_write_confirmed))
                }
                .addOnFailureListener(this) {
                    if (account?.uid == user.uid) cloudError("Gagal menyimpan perubahan ke Firestore.", it)
                }
        }
        displayData(updated)
    }

    private fun displayData(updated: FinanceData) {
        data = updated
        renderDashboard()
        renderTransactions()
    }

    private fun useAccount(user: FirebaseUser?) {
        cloudListener?.remove()
        cloudListener = null
        account = user
        binding.btnFilter.isVisible = user == null
        binding.btnAccount.setText(if (user == null) R.string.account_entry else R.string.account)
        cloudReady = false
        selectedFilter = allTransactions
        selectedSort = TransactionSort.NEWEST
        displayData(if (user == null) store.load() else FinanceData())
        binding.etSearch.text?.clear()
        updateCloudControls()

        setCloudStatus(if (user == null) R.string.local_mode else R.string.cloud_loading)
        renderAccountPage()
        if (user == null) return

        observeAccount(user.uid)
        user.email?.let { email ->
            cloud.saveProfile(user.uid, email).addOnFailureListener(this) {
                if (account?.uid == user.uid) cloudError("Profil belum tersimpan di Firestore.", it)
            }
        }
    }

    private fun observeAccount(uid: String) {
        cloudListener = cloud.observe(uid, onData = { updated, fromCache, pending ->
            if (account?.uid == uid && !isDestroyed) {
                cloudReady = cloudReady || !fromCache ||
                    updated.categories.isNotEmpty() || updated.transactions.isNotEmpty()
                setCloudStatus(when {
                    pending -> R.string.cloud_pending
                    fromCache -> R.string.cloud_cached
                    else -> R.string.cloud_synced
                })
                displayData(updated)
                updateCloudControls()
            }
        }, onError = {
            if (account?.uid == uid && !isDestroyed) {
                cloudListener?.remove()
                cloudListener = null
                cloudReady = false
                updateCloudControls()
                setCloudStatus(R.string.cloud_failed)
                cloudError("Gagal membaca transaksi dari Firestore.", it)
            }
        })
    }

    private fun updateCloudControls() {
        val editable = account == null || cloudReady
        binding.btnCategories.isEnabled = editable
        binding.btnIncome.isEnabled = editable
        binding.btnExpense.isEnabled = editable
        binding.btnReport.isEnabled = editable
        binding.accountPanel.btnSyncDevice.isEnabled = cloudReady
    }

    private fun setCloudStatus(message: Int) {
        binding.tvCloudStatus.setText(message)
        if (account != null) binding.accountPanel.tvAccountSubtitle.setText(message)
    }

    private fun bindAccountPage() = with(binding.accountPanel) {
        btnAccountBack.setOnClickListener { setAccountPageVisible(false) }
        btnRefreshAccount.setOnClickListener { account?.uid?.let { refreshAccount(it) } }
        btnSyncDevice.setOnClickListener { account?.uid?.let { showLocalSync(it) } }
        btnSignOut.setOnClickListener {
            auth?.signOut()
            authMode.check(R.id.btnSignInMode)
            useAccount(null)
            setAccountPageVisible(false)
        }
        authMode.addOnButtonCheckedListener { _, _, checked ->
            if (checked) {
                passwordField.error = null
                tvAuthError.isVisible = false
                renderAuthControls()
            }
        }
        etAccountEmail.doAfterTextChanged {
            emailField.error = null
            tvAuthError.isVisible = false
        }
        etAccountPassword.doAfterTextChanged {
            passwordField.error = null
            tvAuthError.isVisible = false
        }
        btnSubmitAuth.setOnClickListener { submitAuth() }
        etAccountPassword.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                submitAuth()
                true
            } else {
                false
            }
        }
    }

    private fun setAccountPageVisible(visible: Boolean) {
        accountBack.isEnabled = visible
        binding.accountPanel.root.isVisible = visible
        binding.dashboard.isVisible = !visible
        val keyboardVisible = ViewCompat.getRootWindowInsets(binding.root)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        binding.actionBar.isVisible = !visible && !keyboardVisible
        if (!visible) clearAccountPassword()
        WindowCompat.getInsetsController(window, binding.root).hide(WindowInsetsCompat.Type.ime())
    }

    private fun clearAccountPassword() = with(binding.accountPanel.etAccountPassword) {
        transformationMethod = PasswordTransformationMethod.getInstance()
        text?.clear()
    }

    private fun renderAccountPage() = with(binding.accountPanel) {
        val signedIn = account != null
        signedInContent.isVisible = signedIn
        authCard.isVisible = !signedIn && auth != null
        tvAuthUnavailable.isVisible = auth == null
        tvAccountTitle.text = account?.email ?: getString(R.string.app_name)
        tvAccountSubtitle.text = if (signedIn) binding.tvCloudStatus.text
            else getString(R.string.account_intro)
        renderAuthControls()
    }

    private fun renderAuthControls() = with(binding.accountPanel) {
        val register = authMode.checkedButtonId == R.id.btnSignUpMode
        btnSubmitAuth.setText(when {
            authInProgress -> R.string.auth_processing
            register -> R.string.sign_up_submit
            else -> R.string.sign_in_submit
        })
        btnSubmitAuth.isEnabled = !authInProgress
        btnSignInMode.isEnabled = !authInProgress
        btnSignUpMode.isEnabled = !authInProgress
        emailField.isEnabled = !authInProgress
        passwordField.isEnabled = !authInProgress
        etAccountPassword.setAutofillHints(if (register) "newPassword" else "password")
    }

    private fun submitAuth() {
        val firebaseAuth = auth ?: return
        if (authInProgress) return

        val panel = binding.accountPanel
        val register = panel.authMode.checkedButtonId == R.id.btnSignUpMode
        val email = panel.etAccountEmail.text.toString().trim()
        val password = panel.etAccountPassword.text.toString()
        panel.tvAuthError.isVisible = false

        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            panel.emailField.error = getString(R.string.auth_invalid_email)
            return
        }
        if (password.isEmpty() || (register && password.length < 6)) {
            panel.passwordField.error = getString(
                if (register) R.string.auth_short_password else R.string.auth_empty_password
            )
            return
        }

        authInProgress = true
        renderAuthControls()
        WindowCompat.getInsetsController(window, binding.root).hide(WindowInsetsCompat.Type.ime())
        val request = if (register) {
            firebaseAuth.createUserWithEmailAndPassword(email, password)
        } else {
            firebaseAuth.signInWithEmailAndPassword(email, password)
        }
        request.addOnCompleteListener { result ->
            if (isDestroyed) return@addOnCompleteListener

            authInProgress = false
            if (result.isSuccessful) {
                panel.etAccountEmail.text?.clear()
                clearAccountPassword()
                val user = result.result.user
                if (account?.uid != user?.uid) useAccount(user)
            } else {
                val message = when {
                    result.exception is FirebaseNetworkException -> R.string.auth_network_error
                    register -> R.string.auth_sign_up_error
                    else -> R.string.auth_sign_in_error
                }
                panel.tvAuthError.setText(message)
                panel.tvAuthError.isVisible = true
                Log.w("DompetQ", getString(message), result.exception)
            }
            renderAuthControls()
        }
    }

    private fun refreshAccount(uid: String, transaction: Transaction? = null) {
        val refreshed = if (transaction == null) {
            cloud.refreshAll(uid)
        } else {
            cloud.refreshOne(uid, transaction.id)
        }
        refreshed.addOnSuccessListener(this) { snapshot ->
            if (account?.uid == uid) {
                if (cloudListener == null) observeAccount(uid)
                val pending = when (snapshot) {
                    is QuerySnapshot -> snapshot.metadata.hasPendingWrites()
                    is DocumentSnapshot -> snapshot.metadata.hasPendingWrites()
                    else -> false
                }
                toast(if (pending) "Perubahan masih menunggu sinkronisasi." else "Data akun diperbarui.")
            }
        }.addOnFailureListener(this) {
            if (account?.uid == uid) cloudError("Gagal mengambil data dari Firestore.", it)
        }
    }

    private fun showLocalSync(uid: String) {
        if (!cloudReady) {
            toast("Muat transaksi akun sebelum menyalin data lokal.")
            return
        }
        val local = store.load()
        val transactions = local.transactions.asReversed()
        if (transactions.isEmpty()) {
            toast("Belum ada transaksi lokal untuk disinkronkan.")
            return
        }
        val labels = listOf("Semua transaksi lokal (${transactions.size})") + transactions.map {
            "${it.name} · ${LocalDate.parse(it.date).format(dateFormat)} · ${formatRupiah(BigInteger.valueOf(it.amount))}"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.account_sync_device)
            .setItems(labels.toTypedArray()) { _, index ->
                val selected = if (index == 0) transactions else listOf(transactions[index - 1])
                confirmLocalSync(uid, local.categories, selected)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmLocalSync(uid: String, categories: List<Category>, transactions: List<Transaction>) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Sinkronkan ${transactions.size} transaksi?")
            .setMessage("Transaksi lokal disalin ke akun ini. Transaksi dengan ID yang sama akan diperbarui.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Sinkronkan") { _, _ ->
                if (account?.uid == uid) {
                    cloud.importLocal(uid, categories, transactions, data.categories)
                        .addOnSuccessListener(this) {
                            if (account?.uid == uid) {
                                toast(getString(R.string.cloud_import_confirmed, transactions.size))
                            }
                        }
                        .addOnFailureListener(this) {
                            if (account?.uid == uid) cloudError("Sinkronisasi belum selesai. Coba lagi.", it)
                        }
                }
            }
            .show()
    }

    private fun cloudError(message: String, error: Exception?) {
        Log.w("DompetQ", message, error)
        toast(message)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun calculateTotals(
        period: YearMonth? = null,
        throughDate: LocalDate? = null
    ): Totals {
        val categoryTypes = data.categories.associate { it.id to it.type }
        var income = BigInteger.ZERO
        var expense = BigInteger.ZERO

        for (transaction in data.transactions) {
            val date = LocalDate.parse(transaction.date)
            if (period != null && YearMonth.from(date) != period) continue
            if (throughDate != null && date.isAfter(throughDate)) continue

            val amount = BigInteger.valueOf(transaction.amount)
            when (categoryTypes[transaction.categoryId]) {
                TransactionType.INCOME -> income += amount
                TransactionType.EXPENSE -> expense += amount
                null -> Unit
            }
        }

        return Totals(income, expense)
    }

    private fun formatRupiah(amount: BigInteger): String {
        val sign = if (amount.signum() < 0) "−" else ""
        return "${sign}Rp${rupiahFormat.format(amount.abs())}"
    }

    private fun renderDashboard() {
        val today = LocalDate.now()
        val period = YearMonth.from(today)
        val monthly = calculateTotals(period = period)
        val current = calculateTotals(throughDate = today)

        binding.tvBalance.text = formatRupiah(current.balance)
        binding.tvDashboardMonth.text = period.format(monthFormat)
        binding.tvDashboardIncome.text = formatRupiah(monthly.income)
        binding.tvDashboardExpense.text = formatRupiah(monthly.expense)
    }

    private fun renderTransactions() {
        val categories = data.categories.associateBy { it.id }
        val query = binding.etSearch.text.toString().trim()

        selectedFilter.categoryId?.let { id ->
            val category = categories[id]
            selectedFilter = if (category == null) {
                allTransactions
            } else {
                selectedFilter.copy(label = "${category.type.label} · ${category.name}")
            }
        }

        val filter = selectedFilter
        binding.btnFilter.text = if (filter.type == null) getString(R.string.filter_transactions) else filter.label
        binding.btnSort.text = selectedSort.label

        val matches = data.transactions.asReversed().filter { transaction ->
            val category = categories[transaction.categoryId] ?: return@filter false
            val matchesQuery = transaction.name.contains(query, ignoreCase = true) ||
                    category.name.contains(query, ignoreCase = true)
            val matchesType = filter.type == null || category.type == filter.type
            val matchesCategory = filter.categoryId == null || category.id == filter.categoryId

            matchesQuery && matchesType && matchesCategory
        }

        val transactions = when (selectedSort) {
            TransactionSort.NEWEST -> matches.sortedByDescending { it.date }
            TransactionSort.OLDEST -> matches.sortedBy { it.date }
            TransactionSort.HIGHEST -> matches.sortedByDescending { it.amount }
            TransactionSort.LOWEST -> matches.sortedBy { it.amount }
        }

        binding.transactionList.removeAllViews()
        binding.tvEmpty.isVisible = transactions.isEmpty()
        binding.tvEmpty.text = if (data.transactions.isEmpty()) {
            getString(R.string.empty_transactions)
        } else {
            "Tidak ada transaksi yang cocok."
        }

        for (transaction in transactions) {
            val category = categories.getValue(transaction.categoryId)
            val isIncome = category.type == TransactionType.INCOME
            val sign = if (isIncome) "+" else "−"
            val amount = formatRupiah(BigInteger.valueOf(transaction.amount))
            val date = LocalDate.parse(transaction.date).format(dateFormat)
            val row = ItemTransactionBinding.inflate(
                layoutInflater,
                binding.transactionList,
                false
            )

            row.tvName.text = transaction.name
            row.tvDetail.text = "${category.name} · $date"
            row.tvAmount.text = "$sign$amount"
            row.tvAmount.setTextColor(getColor(if (isIncome) R.color.income else R.color.expense))
            row.ivTransactionType.setImageResource(if (isIncome) R.drawable.ic_incoming else R.drawable.ic_outgoing)
            row.btnActions.contentDescription = "Aksi ${transaction.name}"
            row.btnActions.setOnClickListener {
                showTransactionActions(transaction, category.type)
            }

            binding.transactionList.addView(row.root)
        }
    }

    private fun showTransactionFilter() {
        val filters = mutableListOf(
            allTransactions,
            TransactionFilter("Pemasukan", type = TransactionType.INCOME),
            TransactionFilter("Pengeluaran", type = TransactionType.EXPENSE)
        )

        for (category in data.categories.sortedBy { it.name.lowercase(locale) }) {
            filters.add(
                TransactionFilter(
                    label = "${category.type.label} · ${category.name}",
                    type = category.type,
                    categoryId = category.id
                )
            )
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Filter transaksi")
            .setSingleChoiceItems(
                filters.map { it.label }.toTypedArray(),
                filters.indexOf(selectedFilter)
            ) { dialog, index ->
                selectedFilter = filters[index]
                dialog.dismiss()
                renderTransactions()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showTransactionSort() {
        val options = TransactionSort.values()

        MaterialAlertDialogBuilder(this)
            .setTitle("Urutkan transaksi")
            .setSingleChoiceItems(
                options.map { it.label }.toTypedArray(),
                selectedSort.ordinal
            ) { dialog, index ->
                selectedSort = options[index]
                dialog.dismiss()
                renderTransactions()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showMonthlyReportForm(initialPeriod: YearMonth = YearMonth.now()) {
        val months = Month.values().map { it.getDisplayName(TextStyle.FULL, locale) }
        val monthLabel = TextView(this).apply { text = "Bulan" }

        val monthInput = Spinner(this).apply {
            contentDescription = "Bulan laporan"
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                months
            ).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(initialPeriod.monthValue - 1)
        }

        val yearInput = TextInputEditText(this).apply {
            hint = "Tahun"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            setText(initialPeriod.year.toString())
        }

        var selectedPeriod = initialPeriod

        showForm(
            title = "Periode laporan",
            form = formLayout().apply {
                addView(monthLabel)
                addView(monthInput)
                addView(outlinedField(yearInput))
            },
            buttonLabel = "Lihat laporan",
            onSave = save@{
                val year = yearInput.text.toString().trim().toIntOrNull()
                if (year == null || year !in 1..9999) {
                    yearInput.error = "Masukkan tahun yang valid."
                    return@save false
                }

                val month = monthInput.selectedItemPosition + 1
                if (month !in 1..12) return@save false

                selectedPeriod = YearMonth.of(year, month)
                true
            },
            onSaved = { showMonthlyReport(selectedPeriod) }
        )
    }

    private fun showMonthlyReport(period: YearMonth) {
        val totals = calculateTotals(period = period)
        val summary = """
            Pemasukan  ${formatRupiah(totals.income)}
            Pengeluaran  ${formatRupiah(totals.expense)}

            Selisih  ${formatRupiah(totals.balance)}
        """.trimIndent()

        MaterialAlertDialogBuilder(this)
            .setTitle(period.format(monthFormat))
            .setMessage(summary)
            .setNeutralButton("Ubah periode") { _, _ -> showMonthlyReportForm(period) }
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showCategoryTypes() {
        val types = TransactionType.values()

        MaterialAlertDialogBuilder(this)
            .setTitle("Jenis kategori")
            .setItems(types.map { it.label }.toTypedArray()) { _, index ->
                showCategories(types[index])
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showCategories(type: TransactionType) {
        val categories = data.categories.filter { it.type == type }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Kategori ${type.label.lowercase(locale)}")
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
        MaterialAlertDialogBuilder(this)
            .setTitle(category.name)
            .setItems(arrayOf("Ubah nama", "Hapus")) { _, index ->
                if (index == 0) {
                    showCategoryForm(category.type, category) {
                        showCategories(category.type)
                    }
                } else {
                    confirmDelete(category.name) {
                        try {
                            saveData(CategoryFeature.delete(data, category))
                        } catch (error: IllegalArgumentException) {
                            Toast.makeText(this, error.message, Toast.LENGTH_SHORT).show()
                        }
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
        val input = TextInputEditText(this).apply {
            hint = "Nama kategori"
            setSingleLine()
            setText(existing?.name.orEmpty())
        }
        val action = if (existing == null) "Tambah" else "Ubah"

        showForm(
            title = "$action kategori ${type.label.lowercase(locale)}",
            form = formLayout().apply { addView(outlinedField(input)) },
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

        val nameInput = TextInputEditText(this).apply {
            hint = "Nama transaksi"
            setSingleLine()
            setText(existing?.name.orEmpty())
        }

        val amountInput = TextInputEditText(this).apply {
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

        val dateButton = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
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
            title = "$action ${type.label.lowercase(locale)}",
            form = formLayout().apply {
                addView(outlinedField(nameInput))
                addView(outlinedField(amountInput))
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

                val category = categoryInput.selectedItem as? Category ?: return@save false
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
        val user = account
        if (user != null && !cloudReady) {
            toast("Muat ulang transaksi akun terlebih dahulu.")
            return
        }
        val actions = if (user == null) {
            arrayOf("Ubah", "Hapus")
        } else {
            arrayOf("Ubah", "Hapus", getString(R.string.account_refresh))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(transaction.name)
            .setItems(actions) { _, index ->
                when (index) {
                    0 -> showTransactionForm(type, transaction)
                    1 -> confirmDelete(transaction.name) {
                        val transactions = data.transactions.filterNot {
                            it.id == transaction.id
                        }
                        saveData(data.copy(transactions = transactions))
                    }
                    2 -> if (user != null) refreshAccount(user.uid, transaction)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDelete(name: String, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Hapus $name?")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ -> onConfirm() }
            .show()
    }

    private fun showForm(
        title: String,
        form: LinearLayout,
        onSave: () -> Boolean,
        buttonLabel: String = "Simpan",
        onSaved: () -> Unit = {}
    ) {
        val scroll = ScrollView(this).apply { addView(form) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Batal", null)
            .setPositiveButton(buttonLabel, null)
            .show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (onSave()) {
                dialog.dismiss()
                onSaved()
            }
        }
    }

    private fun formLayout(): LinearLayout {
        val spacing = (20 * resources.displayMetrics.density).toInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(spacing, spacing / 2, spacing, spacing / 2)
        }
    }

    private fun outlinedField(input: TextInputEditText): TextInputLayout {
        val density = resources.displayMetrics.density
        val spacing = (12 * density).toInt()
        input.background = null
        input.minHeight = (56 * density).toInt()
        input.setPaddingRelative(spacing, input.paddingTop, spacing, input.paddingBottom)
        return TextInputLayout(
            this,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = spacing
            }
            addView(input)
        }
    }
}
