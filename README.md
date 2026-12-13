# Thank Me Later

A personal, native Android envelope-budgeting app. No account, subscription, bank connection, server, analytics, or internet permission. Transactions live in a private SQLite database on your phone. Built with Java and Android platform views; no runtime third-party libraries.

**What it does**

- Envelope budgeting: assign every dollar to a category each month; leftovers and overspending carry forward. Move money between categories or cover overspending in one step. Categories can sit in groups such as Needs, Wants and Bills. Credit cards and loans can have a payoff envelope for paying down what you owe.
- Accounts grouped by type (checking, savings, credit card, cash, loan, mortgage, investment, other), in any order you like. Investments, loans and mortgages can be tracked outside the budget so they don't count toward Ready to assign.
- Transactions with payee memory, split transactions across categories, transfers between accounts, recurring bills and paychecks, and reconciling against your bank balance.
- Imports from your bank's CSV files (with saved column settings per bank) and a one-time import from YNAB.
- A **Reports** tab: income against spending, what was left over and saved each month, spending by category and by payee, and plan against actual for the month.
- Net worth with manually valued investments, debts and property, plus a monthly spending and saving flow chart.
- A master CSV of every transaction (optionally updated automatically), full JSON backups, and automatic snapshots to undo mistakes.
- Optional app lock with your fingerprint or screen lock; screenshots blocked; black or white theme.

## Screenshots

Native Android screens with synthetic demonstration data. A monochrome banking look: true black by default, or white, with gold highlights.

<table>
  <tr>
    <td align="center"><strong>Overview</strong><br><img src="docs/screenshots/overview.png" width="260" alt="Overview with account totals and available budget"></td>
    <td align="center"><strong>Budget</strong><br><img src="docs/screenshots/budget.png" width="260" alt="Budget categories with assigned, activity and available amounts"></td>
    <td align="center"><strong>Activity</strong><br><img src="docs/screenshots/activity.png" width="260" alt="Transaction ledger with transfers, spending and clearing status"></td>
  </tr>
  <tr>
    <td align="center"><strong>Net worth</strong><br><img src="docs/screenshots/net-worth.png" width="260" alt="Net worth, assets, liabilities and balance history"></td>
    <td align="center"><strong>Spending &amp; saving</strong><br><img src="docs/screenshots/spending-saving.png" width="260" alt="Flow diagram showing income, spending and savings transfers"></td>
    <td align="center"><strong>Night mode</strong><br><img src="docs/screenshots/night-overview.png" width="260" alt="Overview in the black theme"></td>
  </tr>
</table>

To refresh these images, install a debug build on the dedicated `Pocket_Budget_Design_Review` emulator at port 5582, then run `python scripts/design-check.py` and `python scripts/readme-screenshots.py`. These scripts replace only that emulator's synthetic demo data; they refuse to target the normal test phone.

## Install

**[Download the latest version](https://github.com/adelanovic/thank-me-later/releases/latest)**: open that page on your Android phone, tap the `.apk` file under Assets, and allow installing from your browser if Android asks. Android 8.0 or newer. Updates install over the previous version and keep your data. Every version is listed on the [Releases page](https://github.com/adelanovic/thank-me-later/releases). To publish a new version, raise `versionCode` and `versionName` in `app/build.gradle`, commit, then run `scripts/release.ps1` (it needs the GitHub CLI signed in with `gh auth login`).

The locally built, signed APK is `dist/thank-me-later-<version>.apk`, for example `dist/thank-me-later-1.0.apk`. Copy it to your phone, open it, and allow installation from that file manager if Android asks. Android 8.0 or newer is required. It has automated JVM and Android-framework tests and emulator checks, and is in daily use on a personal phone.

The release signing key is kept outside the repository at `%USERPROFILE%\.pocket-budget\personal-release.p12`, alongside `signing.properties`. Back up both privately: future updates must use this same key. Do not commit or share either file. Back up your budget before installing updates. Uninstalling the app erases its private database.

## Test on this Windows computer

Double-click **Test on Windows.cmd** in the project folder. It builds the latest code, opens an Android 15 virtual phone, installs the app, and launches it. The first boot may take a few minutes. This runs the actual native app, including Android's file picker and local database. No physical phone or Android Studio window is needed.

The emulator and system image are installed under `%LOCALAPPDATA%\PocketBudgetTools\sdk`; its persistent test data lives under `%LOCALAPPDATA%\PocketBudgetTools\avd`. Your computer's Windows Hypervisor Platform accelerates it. Close the emulator window when finished. Relaunching preserves test data and updates the app without uninstalling it.

For a quick CSV test, add an account with a zero opening balance dated **2026-11-30**, then open **Files → Choose CSV → Downloads → PocketBudgetSamples**. Choose `bank-signed.csv`, use `M/d/uuuu`, and review/import the three rows. The resulting account balance is **2,351.48**. The other sample files represent overlapping example transactions, so use separate test accounts or skip duplicates when trying them.

You can drag your own CSV onto the emulator window to copy it into its Downloads folder. Export files to Downloads inside Android. To copy exported files back to Windows, run:

```powershell
& "$env:LOCALAPPDATA\PocketBudgetTools\sdk\platform-tools\adb.exe" -s emulator-5580 pull /sdcard/Download "$env:USERPROFILE\Downloads\PocketBudgetEmulator"
```

Command-line launch: `powershell -NoProfile -File .\scripts\test-on-windows.ps1`. Use `-SkipBuild` to reopen the existing build faster. The emulator uses port 5580; the launcher refuses to touch an unrelated emulator on that port. This installs a debug build for testing; the phone APK in `dist` remains a separately signed release.

On another Windows machine, install JDK 17 and the Android command-line tools first. Set `JAVA_HOME` and `ANDROID_HOME`, install SDK platform/build tools 35, `emulator`, and `system-images;android-35;default;x86_64`. The launcher expects `avdmanager.bat` under `%ANDROID_HOME%\cmdline-tools\latest\bin`. Enable Windows Hypervisor Platform if `emulator -accel-check` says acceleration is unavailable.

## Start a budget

A new install opens on a setup screen: add your first account, or bring in your history from a bank CSV, another budgeting app or a backup. Once money is waiting in **Ready to assign** and nothing has been assigned yet, Overview points you to the Budget tab.

Accounts are grouped by type: checking, savings, credit card, loan, mortgage, cash, investment, or other. Tap an account and choose **Edit account type** to classify existing accounts. Type labels are separate from budget treatment: relabeling an account preserves its budget totals. New loans and mortgages default to tracking debt; investments default to tracking investments. The editor also lets you explicitly change budget treatment. Type labels are preserved in full backups and the master CSV's `account_subtype` column; older CSVs and backups still import.

1. In **Overview**, add each account. Opening balances are ordinary ledger transactions. Use the balance and date immediately before your imported history starts. Choose **Negative · debt** for existing credit-card debt and type its amount without a minus sign.
2. In **Files**, set your currency if needed. The default is USD; this version uses one currency with two decimal places. Changing the label does not convert amounts.
3. Add transactions manually, or import your institution's CSV. For manual entries, type the amount without a sign and use the switch: **Negative · money out** (red) or **Positive · money in** (green). Editing keeps the original direction. Leave income unassigned. Categorized positive amounts act as refunds to that category. CSV imports still interpret signs using the selected column mapping.
4. In **Budget**, tap a category to set its total assigned amount for the selected month. Unspent balances and overspending carry forward. Negative assignments return money to the unassigned pool.
5. Use **Transfer** for movement between your accounts. Both entries are saved together and cancel in your total balance. Credit-card payments can be recorded this way. To set money aside for card debt you already had, add a payoff envelope (below).
6. Tap a transaction to edit, toggle its cleared status, or delete it. Choose **Edit transfer** to change a transfer's accounts, amount or date together while keeping its IDs, notes and cleared status. Transfers can be cleared individually or deleted as a pair.

### Manage and find your records

- Tap an account in **Overview** to **Rename account**, edit its type, view its transactions, or add a transaction with that account already selected. Renaming preserves balances, history, transfer links and savings selection. Names cannot duplicate another name ignoring letter case.
- Categories only count in the budget for accounts set to **In my budget**. A transaction with a category in a tracking account shows as **Not in budget · Category** in Activity, the transaction form says so, and a credit card set to tracking is flagged on Overview. Saving a credit card as tracking asks first.
- Each account type heading on Overview shows the combined balance of its accounts.
- **Payoff envelopes:** tap a credit card, loan or mortgage (or any account with a negative balance) and choose **Add payoff envelope**. Pick a new category, or one you already made for that debt. A category made with **Add category** stays empty until it becomes the envelope. A card's envelope goes under **Credit Card Payments** and takes the card's opening balance, so it shows the debt still to cover (in red) instead of that debt lowering Ready to assign. Assign money to it, or use **Cover overspending**, until it reaches zero; new card purchases still come from the categories you buy with. A tracked loan or mortgage gets an envelope under **Debt Payments**: assign each month's payment to it, and transfers from a budget account to that loan are paid from the envelope.
- Tap **Reorder accounts** below the account list in **Overview** to move accounts up or down. Accounts stay grouped by type, and you can move whole type groups too. The order also applies to account pickers and is saved in JSON backups.
- Tap a category in **Budget** to set its assigned amount, **move money** to another category, view that month's transactions, rename it, or **change its group**. Grouped categories appear under their group's name on the Budget tab, with the group's total available. Choose a group when adding a category, or leave it empty. An overspent category also offers **Cover overspending**, which takes the shortfall from the category you choose. Renaming keeps all historical transactions and monthly assignments.
- Tap an account and choose **Reconcile with bank balance**. Enter the balance your bank shows. If it matches the cleared balance you're done; if it matches once uncleared transactions are included, they are marked cleared; otherwise you can look further or add a dated, cleared **Reconciliation adjustment**. Future-dated transactions are left out.
- When you type a payee, earlier payees are suggested and a new transaction takes the category that payee last had.
- **Split** a transaction across categories, such as one store receipt for groceries and household items: tap **Split** in the transaction form, then enter each part as a positive amount with its own category and memo. Activity shows a split as one row (Split · N categories) unless you filter by category. Editing, clearing or deleting a split applies to every part. Bank CSV duplicate checks compare against the split's total.
- **Recurring** transactions (weekly, every two weeks, monthly or yearly) are entered on their date, uncleared, whenever you open the app. Choose **Repeat** when adding a transaction, or use **Overview → Recurring**. Upcoming ones in the next two weeks appear under **Coming up**; tap one to edit, skip the next date, or stop it. A monthly rule that starts on the 31st falls on the last day of shorter months.
- Back returns to Overview before it leaves the app. Lists keep your place after an edit.
- **Activity** has an exact account filter, **Filter by month** with month arrows, search, and an uncategorized filter. These combine; **Clear filters** shows everything again. Account views exclude matching words in other accounts' notes and payees.
- Tap any date field to pick the day from a calendar instead of typing it.
- CSV review shows each row's category and a live **Net change** total for the selected rows. Possible duplicates remain unchecked by default.

After renaming, update your saved master CSV so future imports use the current names. An older CSV containing new transaction IDs under an old name can recreate that old account. Names that differ only in letter case are matched to the existing account or category. Renaming an account keeps it chosen as savings. Which accounts are savings is saved in full backups from 0.15.1 on (backup format 9); updating from 0.15.0 or earlier moves your existing choice into the budget.

Account balances on Overview include transactions through today, shown in green when positive and red when negative. Budget figures include transactions through the selected month's end. Ready to assign equals the total **budget-account** balance through month-end minus all category balances through that month. Tracking accounts (investments, loans and mortgages by default) count toward net worth but not the budget; choosing one of those types in **Edit account type** moves the account to tracking. Future months' allocations are not deducted from earlier months. Unassigned spending reduces Ready to assign; categorized spending reduces its envelope. A negative envelope remains negative until covered.

The app opens in the black theme. In **Files → Settings**, turn off **Night mode** for the white theme. The preference stays on this device across app restarts and applies to all app screens and dialogs. The system file picker follows Android's own appearance setting. Transactions, opening balances, and budget assignments use the red/green sign switch; transfers and manual asset valuations remain unsigned amounts with their direction determined by the form.

## Reports

The **Reports** tab in the bottom bar charts your history over 3 months, 6 months, 1 year or 2 years. A range longer than your records starts at your first month with activity.

- **Totals** for the range: income, spending, what was left over (with its share of income), and what moved to savings, each with a monthly average.
- **Income and spending** side by side per month, **Left over each month** (below the line when spending was more than income), and **Moved to savings**. Tap a month, drag sideways across the chart, or use the arrow keys to read that month's figures above the chart. **Show month by month as a table** lists every month in numbers.
- **Spending by category** and **Where your money goes** (payees), largest first with their share and monthly average. Tap one to open its transactions in Activity.
- **Plan vs spent this month**: how much of each category's assignment is spent, with overspending called out in words.
- Links to the **Spending & saving flow** and **Net worth over time** screens.

The figures come from the same calculation as the Spending & saving flow, so the two always agree. Income is money into Ready to assign (not starting balances or transfers). Spending is categorized spending in budget accounts, net of refunds; uncategorized outflows and debt payments aren't counted. Moved to savings needs the savings accounts chosen in Spending & saving. Chart colours are a blue and orange pair checked for colour-blind readers in both themes, and every chart reads its figures aloud to screen readers.

## Net worth, investments, debt, and property

### Spending and saving flow

Open **Spending & saving** from Overview for a monthly flow diagram and full text breakdown. Choose the accounts that hold your savings; the app does not guess from their names. Savings are linked transfers to those accounts minus withdrawals. Transfers between other budget accounts, including credit-card payments, are excluded. Spending is categorized activity net of refunds; uncategorized outflows appear as **Needs review**. Starting balances and changes in account balances are shown separately to keep the diagram balanced.

The chart supports tapping flows, keyboard navigation, and night mode. Savings selection is a local device preference. Activity inside selected savings accounts is outside this diagram's budget-account pool. Imported payments or contributions without transfer links cannot be recognized reliably: they remain categorized spending or Needs review. This chart does not calculate investment returns or treat budget assignments as actual saved money.

### Assets and liabilities

Open **Net worth** from Overview. Your existing budget accounts are included automatically: positive balances count as assets, negative balances count as liabilities. Add only assets or debts that are not already recorded in those accounts.

- **Investment:** manually record an account's total market value, such as a brokerage or retirement account. Values do not enter Ready to assign.
- **Debt:** enter the positive outstanding balance of a loan not already in your budget accounts.
- **Property:** enter its full estimated market value and remaining mortgage. Equity is **property value minus mortgage**, including negative equity. Do not also add that mortgage as another debt.
- **Other asset:** manually track other possessions or holdings by estimated value.

Each update has a date and optional note/source. Earlier records are retained; saving the same date replaces that date's valuation. Tap a holding for its history and to correct a record. Deleting a holding removes all its history and changes the historical charts, after confirmation.

The interactive chart supports net worth, assets, or debt across 6, 12, and 24 months; tap a point to inspect its date and value. The assets/liabilities chart shows the current breakdown. Historical totals use each holding's latest recorded value on or before the chart date, plus ledger account balances through that date. Before a holding's first record, its value is unknown and the chart omits incomplete totals. Records are carried forward, not market forecasts. Changes can include new holdings, contributions, withdrawals, or balance corrections; the graph does not calculate investment performance.

Property values, investment values, and mortgage balances are entered manually. There is no Plaid, Zillow, property-provider lookup, API-key setup, automatic refresh, or address transmission.

Use **Export valuation history CSV** for all manually tracked valuations. The master transaction CSV still contains the cash ledger; valuation records are separate because they are balances, not transactions. Full JSON backups include both, including all historical valuations. Version 1 backups remain restorable, but replacing your budget with an old backup also removes holdings that the old format did not contain. Database upgrades preserve existing accounts and transactions.

## CSV import and export

### Import from YNAB

Thank Me Later is not affiliated with YNAB; this import reads YNAB's own export files.

Use **Files → Import from YNAB**. Select the complete export ZIP, or select the Register and Plan/Budget CSV or TSV files together in Android's file picker. The register is required; the plan is optional. Files are read locally. No login is requested.

Choose the export's date and decimal formats, then set each account's type: checking, savings, credit card, cash or other budget account, or a tracked loan, mortgage, investment or other asset. The export does not supply types, so each is first guessed from the account's name (for example "Visa" → credit card, "Roth IRA" → investment). Review transaction counts, ending balances, and warnings before importing. The importer preserves account names, category groups (as real groups, with emoji left out of group and category names), memos, flags as notes, clearing status, starting balances, individual split lines, and paired transfers. Monthly Assigned/Budgeted amounts can be imported from the plan file. Each account set to **credit card** gets a payoff envelope holding its starting balance and its Credit Card Payments assignments. Tracking contributions retain their spending category on the budget side.

This is a one-time migration into new accounts. Existing account names and conflicting monthly assignments block the import; errors roll back the entire migration. Export all accounts and full history so both sides of transfers are present. Unmatched transfers and split-summary rows block saving. Targets, credit-card payment envelopes, and the export's calculated Available/Activity columns are not migrated. Thank Me Later recalculates balances using its own simpler rules, so compare results before relying on them. Closed empty accounts cannot be reconstructed from transaction rows alone.

Limits: 50,000 register rows, 8 MB per CSV/TSV, and 32 MB total expanded ZIP contents. UTF-8, UTF-16 with BOM, and Windows-1252 are supported. The importer is tested with synthetic exports; no real export was available for testing. Try `samples/ynab-register.csv` with `samples/ynab-plan.csv` in a fresh test budget; classify **Demo Fund** as investment tracking.

### Institution and master files

Use **Files → Choose CSV**. CSVs must have a first-row header. Comma, semicolon, and tab delimiters are detected automatically. UTF-8 (including BOM) and Windows-1252 are supported. Quoted commas, escaped quotes, CRLF, and multiline fields are supported. Files are limited to 25 MB. Bank CSVs are reviewed row by row, up to 1,500 transactions at a time; split larger institution exports into batches. A master CSV of any size imports in one step: every transaction not already in the budget is added after a snapshot.

For each institution export, choose the target account and its type, optional category, date format, and columns. Choose **New account…** to create the account during the import, with its type and the balance before these transactions (dated the day before the earliest imported row). Changing the type of an existing account here updates that account.

- Date and payee/description are required.
- Map a signed Amount column **or** positive Debit/Withdrawal and Credit/Deposit columns. A mapped Amount column takes priority.
- Reverse signed amounts for statements that represent purchases as positive values.
- Select decimal comma for numbers such as `1.234,56`.
- Choose US month/day or day/month explicitly; ambiguous dates are never guessed.
- Unmap headers that were guessed incorrectly. Your choices are remembered for each file layout (the exact header row), so the next export from the same bank opens pre-filled.
- With **Unassigned / income** selected, outflows from payees you've categorized before get that payee's usual category. Check them in the review.

Review precedes saving. If some rows can't be read, you can go **Back to mapping** with your choices intact or **skip** those rows and review the rest. Trailing empty columns are ignored. A debit column that writes every withdrawal as a negative number is accepted; a single negative debit among positive ones is treated as an error, since it may be a refund. If the first row looks like a transaction rather than column names, it is listed first and unticked. UTF-16 files are decoded too. Existing transactions with the same account, date, normalized payee, and amount flag possible duplicates. They start unchecked; you can include a genuine repeated purchase. Matching counts preserve extra identical purchases in the new file. Duplicate checking is heuristic when the institution supplies no stable identifier.

The `samples/` directory contains synthetic examples. Bank CSV formats with preambles, running-balance-only rows, custom debit/credit codes, nonstandard date strings, or other encodings need preprocessing. No real institution statement was supplied for testing.

`amex-format-synthetic.csv` and `chase-format-synthetic.csv` use publicly illustrated layouts with invented transactions. The AMEX example needs **Reverse signed amounts** enabled; Chase does not. Each has four transactions with a net change of **-40.00**. See `samples/bank-format-notes.txt` for sources and mappings. These test examples are not bank-issued exports; KeyBank's native personal-checking CSV layout remains unverified.

**Save master CSV** exports the complete ledger, regardless of UI filters:

```text
id,date,account,category,payee,memo,amount,cleared,transfer_id,account_type,account_subtype,split_id
```

It includes opening balances, both sides of transfers, the parts of each split (sharing a `split_id`), and account types for recreating tracking accounts. Older nine- and eleven-column master files remain supported and default new accounts to budget accounts. Amounts use decimal points; dates use ISO `YYYY-MM-DD`; IDs remain stable. Text cells that could be spreadsheet formulas are prefixed with an apostrophe. The master importer reverses that escape. Do not rename the master headers if you want automatic master-format detection.

Importing a master CSV recreates referenced accounts and categories and skips existing IDs. It does not overwrite edited transactions with matching IDs. Both sides of a new transfer must be selected. Empty accounts and budget allocations are not representable in this transaction CSV: use a full backup for those.

**Update saved master CSV** overwrites the previously chosen file on request, if the document provider permits persistent write access. Turn on **Update it automatically when you leave the app** to refresh that file whenever the ledger has changed. Save a new master CSV if the file was moved or access was revoked. Keep dated backups separately so an accidental change is recoverable.

## Full backups and privacy

> **What is a privacy statement?** Thank Me Later collects nothing, shares nothing, and keeps your data nowhere but your phone and the files you choose to save. There is no server to send it to.

**Automatic snapshots** are full backups kept in the app's private storage: one each day you open the app (the last 14 days) and one before every import or restore (the last 10). **Files → Undo with a snapshot** puts everything back the way it was; your current data is saved as a new snapshot first. Snapshots disappear if the app is uninstalled or the phone is lost, so Overview reminds you when no full backup has been saved off the phone in 30 days.

**Save full backup** exports versioned JSON with all accounts and types, categories and their groups, allocations, transactions and splits, recurring rules, currency, holdings, and valuation history. **Restore a backup** explicitly confirms replacement and performs it in one database transaction. Validation failures preserve the previous budget. Full backups have the same 25 MB limit, enough for well over 50,000 transactions. Backups saved by 0.15.1 or later (format 9) need 0.15.1 or later to restore; older backups still restore. After saving a backup or master CSV, the app reads the file back and reports an error if it doesn't match.

Automatic Android cloud backup and device transfer are disabled in the manifest and extraction rules. The app has no internet permission. Its only permission lets the optional app lock use your fingerprint. Screenshots and the recent-apps preview are blocked in release builds; debug builds allow screenshots for emulator testing. Turn on **Files → Settings → App lock** to require a strong biometric (such as your fingerprint) or your screen lock when the app opens and after a minute in the background. Text fields ask the keyboard not to learn what you type. See [SECURITY.md](SECURITY.md) for the latest security audit and the risks that are accepted. There is no separate PIN or custom database encryption: app-private storage and your device's encryption protect local data. Exported CSV/JSON files are plaintext. Android's file picker can include cloud providers; choose local storage when you want files to stay on your device. Only files you explicitly select are accessed.

## Build and test

Toolchain: JDK 17, Android SDK platform 35/build tools 35.0.0, Android Gradle Plugin 8.9.2, Gradle wrapper 8.11.1. First-time dependency downloads require internet on the development computer; the installed app does not.

Open this directory in Android Studio, or set `JAVA_HOME` and `ANDROID_HOME` and run:

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

On the current development machine, `scripts/build.ps1` also discovers the tools installed under `%LOCALAPPDATA%\PocketBudgetTools`:

```powershell
.\scripts\build.ps1
.\scripts\build.ps1 -Release
```

Release signing reads `%USERPROFILE%\.pocket-budget\signing.properties`, or the path in `POCKET_BUDGET_SIGNING_PROPERTIES`. Its Java properties are `storeFile` (use forward slashes), `storePassword`, `keyAlias`, and `keyPassword`. Without a signing file, Gradle can create an unsigned release; the PowerShell release script requires signing configuration.

Automated coverage includes exact-cent parsing, strict dates, CSV quoting and delimiters, debit/credit signs, duplicate counts, formula escaping, budget rollover, transfers, splits, recurring transactions, account types during imports, transactional rollback, backup restore, master round trips, the app lock, and screen navigation. Test reports are in `app/build/reports/tests/testDebugUnitTest/`. Android lint reports are in `app/build/reports/`.

Build reference: [Android Gradle Plugin 8.9 compatibility](https://developer.android.com/build/releases/agp-8-9-0-release-notes), [Android SDK tools](https://developer.android.com/studio), and [Robolectric setup](https://robolectric.org/getting-started/).

## Current scope

Thank Me Later is built for one person's budget on one Android phone. It is in daily use, and every version is published on the Releases page.

Not included:

- **Automatic bank sync.** Bank data comes in only through CSV files you download yourself; there is no Plaid or any other connection.
- **Sync between devices or with a partner.** One phone holds the budget; move it with a full backup.
- **Multiple currencies.** One currency per budget, with two decimal places.
- **Category goals.** There are no targets or goals per category.
- **Deleting or archiving accounts and categories.** Both can be renamed (and accounts reordered), but not removed or hidden.
- **Automatic credit-card payment funding.** Unlike YNAB, card purchases don't move money into the card's payoff envelope; the envelope covers debt you started with.
- **Automatic investment or property values.** Net worth holdings are valued by hand.

Data exists only on the device and in exports you explicitly save.
