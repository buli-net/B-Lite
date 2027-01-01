package wallet.tools;

import static org.junit.Assert.*;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ExpenseDatabaseTest {
    private Context context;
    private ExpenseDatabase database;
    private final YearMonth month = YearMonth.of(2026, 12);

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase("personal_expenses.db");
        database = new ExpenseDatabase(context);
        database.getWritableDatabase();
    }

    @After public void tearDown() {
        if (database != null) database.close();
    }

    private long add(int type, String amount, String currency, String category, String date) {
        ExpenseDatabase.TransactionRecord record = new ExpenseDatabase.TransactionRecord();
        record.type = type;
        record.amount = new BigDecimal(amount);
        record.currency = currency;
        record.category = category;
        record.date = date;
        record.note = "test";
        return database.saveTransaction(record);
    }

    @Test public void filtersTransactionsByMonthCurrencyAndType() {
        long expense = add(ExpenseDatabase.TYPE_EXPENSE, "12.50", "VND", "Food", "2026-12-10");
        add(ExpenseDatabase.TYPE_INCOME, "100.00", "VND", "Salary", "2026-12-01");
        add(ExpenseDatabase.TYPE_EXPENSE, "8.00", "USD", "Food", "2026-12-11");
        add(ExpenseDatabase.TYPE_EXPENSE, "3.00", "VND", "Food", "2027-01-01");

        List<ExpenseDatabase.TransactionRecord> all = database.transactions(month, "VND", -1);
        assertEquals(2, all.size());
        assertEquals(1, database.transactions(month, "VND", ExpenseDatabase.TYPE_EXPENSE).size());
        assertEquals(expense, database.transaction(expense).id);
        assertEquals(new BigDecimal("12.50"), database.total(month, "VND", ExpenseDatabase.TYPE_EXPENSE));
        assertEquals(new BigDecimal("100.00"), database.total(month, "VND", ExpenseDatabase.TYPE_INCOME));
    }

    @Test public void aggregatesDailyAndCategoryTotalsExactlyWithBigDecimal() {
        add(ExpenseDatabase.TYPE_EXPENSE, "10.10", "VND", "Food", "2026-12-10");
        add(ExpenseDatabase.TYPE_EXPENSE, "2.20", "VND", "Food", "2026-12-10");
        add(ExpenseDatabase.TYPE_EXPENSE, "5.00", "VND", "Travel", "2026-12-11");
        add(ExpenseDatabase.TYPE_INCOME, "20.00", "VND", "Salary", "2026-12-10");

        List<ExpenseDatabase.CategoryTotal> categories = database.expenseTotalsByCategory(month, "VND");
        assertEquals(2, categories.size());
        assertEquals("Food", categories.get(0).category);
        assertEquals(new BigDecimal("12.30"), categories.get(0).amount);
        assertEquals("Travel", categories.get(1).category);
        assertEquals(new BigDecimal("5.00"), categories.get(1).amount);

        List<ExpenseDatabase.DailyTotals> daily = database.dailyTotals(month, "VND");
        assertEquals(31, daily.size());
        assertEquals(new BigDecimal("20.00"), daily.get(9).income);
        assertEquals(new BigDecimal("12.30"), daily.get(9).expenses);
    }

    @Test public void updatesAndDeletesTransactionsAndPersistsMonthlyBudget() {
        long id = add(ExpenseDatabase.TYPE_EXPENSE, "15", "VND", "Food", "2026-12-05");
        ExpenseDatabase.TransactionRecord update = database.transaction(id);
        update.amount = new BigDecimal("18.75");
        update.category = "Transport";
        assertEquals(id, database.saveTransaction(update));
        assertEquals(new BigDecimal("18.75"), database.total(month, "VND", ExpenseDatabase.TYPE_EXPENSE));
        assertTrue(database.deleteTransaction(id));
        assertFalse(database.deleteTransaction(id));
        assertEquals(BigDecimal.ZERO, database.total(month, "VND", ExpenseDatabase.TYPE_EXPENSE));

        database.saveBudget(month, "VND", new BigDecimal("1000.50"));
        assertEquals(new BigDecimal("1000.50"), database.budget(month, "VND"));
        database.saveBudget(month, "VND", new BigDecimal("2000"));
        assertEquals(new BigDecimal("2000"), database.budget(month, "VND"));
        assertEquals(1, database.deleteBudget(month, "VND"));
        assertEquals(BigDecimal.ZERO, database.budget(month, "VND"));
    }
}
