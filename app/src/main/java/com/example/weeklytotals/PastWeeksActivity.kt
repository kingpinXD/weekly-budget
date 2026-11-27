package com.example.weeklytotals

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.weeklytotals.data.AppDatabase
import com.example.weeklytotals.data.BudgetPreferences
import com.example.weeklytotals.data.CategoryTotal
import com.example.weeklytotals.data.Transaction
import com.example.weeklytotals.data.WeekCalculator
import com.example.weeklytotals.data.WeekSummary
import com.google.android.material.chip.Chip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Read-only view of the last completed weeks, computed from the stored entries. */
class PastWeeksActivity : AppCompatActivity() {

    private val weekCalculator = WeekCalculator()
    private lateinit var adapter: TransactionAdapter
    private lateinit var weekStarts: List<String>
    private var transactionsByWeek: Map<String, List<Transaction>> = emptyMap()
    private var categoryColors: Map<String, String> = emptyMap()
    private var categoryDisplayNames: Map<String, String> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_past_weeks)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.past_weeks_title)

        val currentWeekStart = weekCalculator.getCurrentWeekStart()
        weekStarts = weekCalculator.previousWeeks(currentWeekStart, WEEKS_SHOWN)

        adapter = TransactionAdapter(onItemClick = {}, onItemLongClick = {})
        findViewById<RecyclerView>(R.id.recyclerViewEntries).apply {
            layoutManager = LinearLayoutManager(this@PastWeeksActivity)
            adapter = this@PastWeeksActivity.adapter
        }

        val chips = listOf(R.id.chipWeek0, R.id.chipWeek1, R.id.chipWeek2, R.id.chipWeek3)
            .map { findViewById<Chip>(it) }
        chips.zip(weekStarts).forEach { (chip, weekStart) ->
            chip.text = weekCalculator.getWeekName(weekStart)
            chip.setOnCheckedChangeListener { _, isChecked -> if (isChecked) showWeek(weekStart) }
        }

        val db = AppDatabase.getInstance(this)
        lifecycleScope.launch {
            // The current week is loaded too: its adjustment is what the newest past week carried into it.
            val (categories, transactions) = withContext(Dispatchers.IO) {
                db.categoryDao().getAllCategoriesSync() to
                    db.transactionDao().getTransactionsForWeeks(weekStarts + currentWeekStart)
            }
            categoryColors = categories.associate { it.name to it.color }
            categoryDisplayNames = categories.associate { it.name to it.displayName }
            adapter.setCategoryColors(categoryColors, categoryDisplayNames)
            transactionsByWeek = transactions.groupBy { it.weekStartDate }
            chips.first().isChecked = true
        }
    }

    private fun showWeek(weekStart: String) {
        val budget = BudgetPreferences(this).getBudget()
        val transactions = transactionsByWeek[weekStart].orEmpty()
        val summary = WeekSummary.of(weekStart, transactions, budget)

        findViewById<TextView>(R.id.textViewWeekRange).text = weekCalculator.getWeekName(weekStart)
        findViewById<TextView>(R.id.textViewWeekTotal).text =
            getString(R.string.past_weeks_total_format, summary.total, budget)

        val result = findViewById<TextView>(R.id.textViewWeekResult)
        if (summary.over > 0) {
            result.text = getString(R.string.past_weeks_over_format, summary.over)
            result.setTextColor(getColor(R.color.negative))
        } else {
            result.text = getString(R.string.past_weeks_saved_format, summary.saved)
            result.setTextColor(getColor(R.color.positive))
        }

        showAmount(R.id.textViewCarriedIn, R.string.past_weeks_carried_in_format, summary.carriedIn.takeIf { it != 0.0 })
        val carriedOut = transactionsByWeek[weekCalculator.getNextWeekStart(weekStart)]
            ?.firstOrNull { it.isAdjustment }
            ?.amount
        showAmount(R.id.textViewCarriedOut, R.string.past_weeks_carried_out_format, carriedOut)

        val isEmpty = transactions.isEmpty()
        findViewById<View>(R.id.textViewNoEntries).visibility = if (isEmpty) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardCategories).visibility = if (isEmpty) View.GONE else View.VISIBLE
        findViewById<View>(R.id.textViewEntriesTitle).visibility = if (isEmpty) View.GONE else View.VISIBLE

        showCategoryTotals(summary.categoryTotals)
        adapter.submitList(transactions)
    }

    private fun showAmount(viewId: Int, formatRes: Int, amount: Double?) {
        val view = findViewById<TextView>(viewId)
        if (amount == null) {
            view.visibility = View.GONE
            return
        }
        view.text = getString(formatRes, amount)
        view.visibility = View.VISIBLE
    }

    private fun showCategoryTotals(totals: List<CategoryTotal>) {
        val container = findViewById<LinearLayout>(R.id.layoutCategoryTotals)
        container.removeAllViews()
        val density = resources.displayMetrics.density
        for (categoryTotal in totals) {
            val isRefund = categoryTotal.category == "REFUND"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
            }
            val dotSize = (12 * density).toInt()
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginEnd = (16 * density).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(categoryColors[categoryTotal.category]?.let { Color.parseColor(it) } ?: Color.GRAY)
                }
            }
            val label = TextView(this).apply {
                text = categoryDisplayNames[categoryTotal.category] ?: categoryTotal.category
                setTextAppearance(R.style.TextAppearance_App_Body)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val amount = TextView(this).apply {
                text = if (isRefund) {
                    String.format("+$%.2f", Math.abs(categoryTotal.total))
                } else {
                    String.format("$%.2f", categoryTotal.total)
                }
                setTextAppearance(R.style.TextAppearance_App_BodyMedium)
                setTextColor(getColor(if (isRefund) R.color.refund else R.color.textRow))
            }
            row.addView(dot)
            row.addView(label)
            row.addView(amount)
            container.addView(row)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private companion object {
        const val WEEKS_SHOWN = 4
    }
}
