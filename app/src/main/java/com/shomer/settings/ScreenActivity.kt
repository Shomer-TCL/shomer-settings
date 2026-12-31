package com.shomer.settings

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.app.Activity
import com.shomer.settings.ui.Keys
import com.shomer.settings.ui.Look
import com.shomer.settings.ui.Qr
import com.shomer.settings.ui.Sheet
import com.shomer.settings.ui.SheetItem
import com.shomer.settings.ui.SoftBar
import life.furrer.nine.core.ui.RowBinder
import life.furrer.nine.core.ui.RowListView

/**
 * Every page of Settings, one activity each: the page's title, what it's for, its rows, and -
 * when a page asks for a password, a PIN or a name - a field under them. Which page comes from
 * [EXTRA_SCREEN] (and [EXTRA_ARG]), or, for an `android.settings.*` intent from another app or
 * the system, from [Screens.forIntent]. Opened from outside it is a new visit in a task of its
 * own (documentLaunchMode, manifest) or, when the caller wants a result, in the caller's;
 * [OneCopy] closes the visit before it.
 */
open class ScreenActivity : Activity(), ScreenHost {

    protected lateinit var screen: Screen
    /** The page shown here and its argument. */
    internal lateinit var page: Pair<String, String?>
        private set
    private var visit = 0
    private var rows: List<Row> = emptyList()
    private var field: FieldRequest? = null
    private var message: String? = null
    private val results = mutableMapOf<Int, (Int, Intent?) -> Unit>()

    private lateinit var root: FrameLayout
    /** Whether this page is drawn dark now; null before it is drawn. */
    private var drawnDark: Boolean? = null
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var rowListView: RowListView
    private lateinit var input: EditText
    private lateinit var softBar: SoftBar
    private lateinit var menuSheet: Sheet
    private lateinit var messageView: TextView
    private lateinit var codeView: android.widget.ImageView
    /** The soft key or OK pressed down here (tracked, xp3-style, so it acts on release and a
     *  hold can do something else); null when the down went to something else. */
    private data class KeyPress(val code: Int, val deviceId: Int, val downTime: Long)
    private var pressed: KeyPress? = null

    private fun KeyEvent.press(code: Int) = KeyPress(code, deviceId, downTime)

    override val context: Context get() = this

    private val binder = object : RowBinder {
        override fun rowCount() = rows.size
        override fun createRowView(context: Context): View = TwoLineRowView(context)
        override fun bind(view: View, index: Int, selected: Boolean) = (view as TwoLineRowView).bind(rows[index], selected)
        override fun rowHeight(index: Int): Int {
            // The preview picker has six single-line options. Fit all six on the Flip's
            // portrait screen without a clipped seventh line or unnecessary scrolling.
            if ((screen as? HomeSettingsScreen)?.isZmanimPicker() == true && rows.size == 6)
                return kotlin.math.ceil(Look.px(this@ScreenActivity, 24f) /
                    resources.displayMetrics.density).toInt()
            return rowHeightDp(this@ScreenActivity, rows[index].header,
                rows[index].meta.isNotEmpty() && rows[index].meta != "on" && rows[index].meta != "off")
        }
        override fun isSelectable(index: Int) = !rows[index].header
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StockSettings.hideLauncherEntry(this)
        page = pageFor(intent)
        visit = savedInstanceState?.getInt(EXTRA_VISIT)
            ?: intent.getIntExtra(EXTRA_VISIT, 0).takeIf { it != 0 && inside(intent) }
            ?: OneCopy.begin(this)
        if (visit != OneCopy.current(this)) {
            // An older copy, brought back after Android had closed this process: never shown.
            finish()
            overridePendingTransition(0, 0)
            return
        }
        OneCopy.add(this)
        screen = Screens.create(page.first, page.second).also { it.host = this }
        (screen as? SearchScreen)?.let { search ->
            (savedInstanceState?.getString(EXTRA_SEARCH_QUERY) ?: intent.getStringExtra(EXTRA_SEARCH_QUERY))?.let(search::restoreQuery)
        }
        (screen as? WallpapersScreen)?.asked = savedInstanceState?.getBoolean(EXTRA_ASKED) == true

        Look.use(resources.configuration)
        val side = Look.px(this, 10)
        title = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(side, Look.px(this@ScreenActivity, 8), side, 0)
        }
        subtitle = TextView(this).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(side, Look.px(this@ScreenActivity, 2), side, Look.px(this@ScreenActivity, 5))
        }
        rowListView = RowListView(this).apply { setBinder(binder) }
        messageView = TextView(this).apply {
            setPadding(side, Look.px(this@ScreenActivity, 5), side, Look.px(this@ScreenActivity, 5))
            maxLines = 3
            visibility = View.GONE
        }
        input = EditText(this).apply {
            setPadding(side, Look.px(this@ScreenActivity, 7), side, Look.px(this@ScreenActivity, 7))
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSingleLine = true
            visibility = View.GONE
            // Not focusable until a page asks: a focusable field in a fresh window takes the
            // keyboard's connection at once, and the keypad's * and # with it.
            isFocusable = false
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        codeView = android.widget.ImageView(this).apply {
            visibility = View.GONE
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        softBar = SoftBar(this)
        menuSheet = Sheet(this)
        val margin = Look.px(this, 6)
        root = FrameLayout(this).apply {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            addView(
                LinearLayout(this@ScreenActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(title)
                    addView(subtitle)
                    addView(codeView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Look.px(this@ScreenActivity, 150)))
                    addView(rowListView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                    addView(messageView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, margin / 2, margin, margin / 2) })
                    addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, margin / 2, margin, margin / 2) })
                    addView(softBar, softBar.layoutParams())
                },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            addView(menuSheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)
        recolor()
        // TCL's MenuBar: always hidden (feature 15 was asked for before onCreate by SettingsApp)
        TclMenuBar.afterContent(this)
        var start = intent.getIntExtra(EXTRA_ROW, -1).takeIf { it >= 0 } ?: runCatching { screen.initialRow() }.getOrDefault(0)
        rows = rowsOf()
        // After typing: the ring goes back to the same network or device, listed only once the page shows ([refresh]).
        intent.getStringExtra(EXTRA_KEY)?.let { key ->
            keepRow(rows, key, intent.getStringExtra(EXTRA_TITLE).orEmpty(), start).let { (kept, at) -> rows = kept; start = at }
        }
        rowListView.notifyDataChanged()
        rowListView.setSelectedIndex(start.coerceIn(0, rows.lastIndex.coerceAtLeast(0)))
        render()
    }

    /** Puts the look in use now on everything this page has made already. Nothing is made anew, so
     *  what is typed, an open sheet and the place in the list stay. The rows and the sheet's
     *  own rows are drawn again by [refresh] and [Sheet.recolor]. */
    private fun recolor() {
        drawnDark = Look.dark
        window.setBackgroundDrawable(ColorDrawable(Look.BG))
        window.statusBarColor = Look.BG
        window.navigationBarColor = Look.BG
        // Dark icons in the status bar over the light page.
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (Look.dark) 0 else light, light)
        // The light style sets the older flag for the same thing as well, and either one is enough
        // to turn the icons dark. So both are set, or both are taken away.
        @Suppress("DEPRECATION")
        val old = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = window.decorView.systemUiVisibility.let { if (Look.dark) it and old.inv() else it or old }
        root.setBackgroundColor(Look.BG)
        Look.text(title, 15f, Look.TX, 600)
        Look.text(subtitle, 10.5f, Look.DIM)
        Look.text(messageView, 11f, Look.TX, 500)
        messageView.background = Look.round(Look.CARD2, 7f, this, Look.LINE, 1f)
        Look.text(input, 14f, Look.FOCUS_TX)
        input.setHintTextColor(Look.FOCUS_LABEL)
        input.background = Look.card(this, true, 7f)
        softBar.recolor()
        menuSheet.recolor()
    }

    /** The phone went from light to dark or back while this page is open (its own Theme row, or
     *  anything else): the same page in the other colors. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Look.use(newConfig)
        if (drawnDark == null) return
        if (drawnDark != Look.dark) recolor()
        (screen as? WallpapersScreen)?.themeChanged()
        refresh()
    }

    /** The page an intent opens: [EXTRA_SCREEN] (only through this app's own [PageActivity]), or an
     *  `android.settings.*` action's. */
    protected open fun pageFor(intent: Intent): Pair<String, String?> =
        intent.getStringExtra(EXTRA_SCREEN)?.takeIf { inside(intent) }
            ?.let { it to intent.getStringExtra(EXTRA_ARG) } ?: Screens.forIntent(intent)

    private fun inside(intent: Intent) = intent.component?.className == PageActivity::class.java.name

    /** Opened from outside while already in front, by a caller that asked for no second copy
     *  (FLAG_ACTIVITY_SINGLE_TOP): the page it wants, as a visit of its own like any other. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startActivity(Intent(intent).setClass(this, ScreenActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onDestroy() {
        OneCopy.remove(this)
        super.onDestroy()
    }

    /** Closes this page and what it had opened for a result (Android's uninstall question). */
    internal fun leave() {
        results.keys.toList().forEach { finishActivity(it) }
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_VISIT, visit)
        (screen as? SearchScreen)?.let { outState.putString(EXTRA_SEARCH_QUERY, it.query) }
        (screen as? WallpapersScreen)?.let { outState.putBoolean(EXTRA_ASKED, it.asked) }
    }

    override fun onResume() {
        super.onResume()
        if (restartOnReturn) {
            restartOnReturn = false
            return restart()
        }
        Look.use(resources.configuration)
        if (drawnDark != Look.dark) recolor()
        safely("show") { screen.onShow() }
        refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) {
            pressed = null
            if (::menuSheet.isInitialized) menuSheet.clearPendingKeys()
        }
        super.onWindowFocusChanged(hasFocus)
    }

    override fun onPause() {
        // A release after returning must not complete a press from the old foreground visit.
        pressed = null
        menuSheet.clearPendingKeys()
        safely("hide") { screen.onHide() }
        super.onPause()
    }

    // ── ScreenHost ──────────────────────────────────────────────────────────────────────────

    override val selected: Int get() = rowListView.selectedIndex

    override fun select(index: Int) {
        rowListView.setSelectedIndex(index.coerceIn(0, rows.lastIndex.coerceAtLeast(0)))
    }

    override fun refresh() {
        val at = rowListView.selectedIndex
        val row = rows.getOrNull(at)
        val key = row?.key
        rows = rowsOf()
        if (key == null) {
            rowListView.notifyDataChanged()
        } else {
            val (kept, place) = keepRow(rows, key, row.title, at)
            rows = kept
            rowListView.setSelectedIndex(place)
        }
        render()
    }

    /** A page that breaks still shows a way back rather than a crash. */
    private fun rowsOf(): List<Row> = try {
        screen.rows()
    } catch (e: Exception) {
        Log.w(TAG, "${screen.title}: couldn't list its rows", e)
        listOf(Row("This page didn't open", "‹ goes back") { finish() })
    }

    private fun render() {
        title.text = screen.title
        val sub = runCatching { screen.subtitle() }.getOrDefault("")
        subtitle.text = sub
        subtitle.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
        renderSelection()
    }

    private var lastZmanimPreview: android.graphics.Bitmap? = null
    private fun renderSelection() {
        // The preview is local and only changes when the highlighted style changes.
        // No provider write, redraw of the list or network request on arrow navigation.
        (screen as? HomeSettingsScreen)?.takeIf { it.isZmanimPicker() }?.let { picker ->
            val preview = picker.previewFor(rowListView.selectedIndex)
            if (preview !== lastZmanimPreview) {
                lastZmanimPreview = preview
                showPicture(preview)
                codeView.contentDescription = if (preview == null) null else
                    "Example of " + HomeSettingsLink.zmanimStyles[rowListView.selectedIndex] +
                        ": Mincha Ketana, 3:24 PM, in 1h 45m, Brooklyn, NY"
            }
        }
        messageView.text = message.orEmpty()
        messageView.visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
        when {
            menuSheet.isShowing -> softBar.set("", "Select", "Close")
            field != null -> softBar.set("", "Done", if (input.text.isEmpty()) "Cancel" else "Delete")
            else -> {
                val row = rows.getOrNull(rowListView.selectedIndex)
                val ok = when {
                    row == null || row.header -> ""
                    row.ok != null -> "Select"
                    row.adjust != null -> "Change"
                    else -> ""
                }
                softBar.set("Options", ok, "Back")
            }
        }
    }

    override fun say(text: String) {
        message = text
        render()
    }

    override fun open(name: String, arg: String?) {
        opened = true
        // The main list starts over: Back from it leaves Settings at once.
        if (name == Screens.MAIN) return startActivity(intentFor(this, name, arg))
        val older = OneCopy.from(name to arg)
        startActivity(intentFor(this, name, arg).putExtra(EXTRA_VISIT, visit))
        OneCopy.close(older)
    }

    override fun startForResult(intent: Intent, onResult: (Int, Intent?) -> Unit) {
        val code = REQUEST_BASE + results.size
        results[code] = onResult
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, code)
        } catch (e: Exception) {
            results.remove(code)
            Log.w(TAG, "Couldn't start $intent", e)
            say("that isn't available on this phone")
        }
    }

    override fun choose(question: String, choices: List<Pair<String, () -> Unit>>) {
        menuSheet.show(choices.map { (label, action) -> SheetItem(label) { safely(label) { action() }; refresh() } }, question)
        render()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val callback = results.remove(requestCode)
        if (callback != null) safely("take a result") { callback(resultCode, data) }
        // The photo picker can take the memory this process had; its answer still counts.
        else (screen as? WallpapersScreen)?.let { safely("take a photo") { it.picked(resultCode, data) } }
        refresh()
    }

    override fun ask(request: FieldRequest) {
        field = request
        input.setText(request.initial)
        input.setSelection(input.text.length)
        input.hint = request.prompt
        input.inputType = when (request.kind) {
            FieldKind.PIN -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            // Shown as typed: on a keypad, seeing each letter is how you know the right one came.
            FieldKind.PASSWORD -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            FieldKind.TEXT -> InputType.TYPE_CLASS_TEXT
            FieldKind.NUMBER -> InputType.TYPE_CLASS_NUMBER
        }
        input.visibility = View.VISIBLE
        input.isFocusable = true
        input.isFocusableInTouchMode = true
        input.requestFocus()
        render()
    }

    /** Hands the text to the page. Unless it asks again (a PIN's second time), a fresh screen
     *  takes the keyboard's connection away, so `*` and `#` work again ([restart]). When the
     *  answer needs one more choice (AM or PM), that waits until its sheet is closed. */
    private fun submit() {
        val request = field ?: return
        field = null
        opened = false
        safely("take the typed text") { request.onDone(input.text.toString()) }
        if (field != null) return
        if (opened) {
            // The page it opened stays in front; a fresh list started now would cover it.
            restartOnReturn = true
            input.visibility = View.GONE
            return
        }
        if (menuSheet.isShowing) {
            restartAfterSheet = true
            input.visibility = View.GONE
        } else {
            restart()
        }
    }

    private var restartAfterSheet = false
    private var restartOnReturn = false
    private var opened = false

    private fun cancelField() {
        field = null
        message = null
        restart()
    }

    /** The same page in a fresh window, unseen (why: the core's `Activity.relaunch`). Started
     *  before this one finishes, so it stays in this task and takes over the caller's wait for a
     *  result. */
    private fun restart() {
        val again = intentFor(this, page.first, page.second.takeUnless { (screen as? WallpapersScreen)?.asked == true })
            .putExtra(EXTRA_VISIT, visit)
            .putExtra(EXTRA_ROW, rowListView.selectedIndex)
            .putExtra(EXTRA_KEY, rows.getOrNull(rowListView.selectedIndex)?.key)
            .putExtra(EXTRA_TITLE, rows.getOrNull(rowListView.selectedIndex)?.title)
            .putExtra(EXTRA_MESSAGE, message)
            .addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
        (screen as? SearchScreen)?.let { again.putExtra(EXTRA_SEARCH_QUERY, it.query) }
        startActivity(again)
        overridePendingTransition(0, 0)
        finish()
        overridePendingTransition(0, 0)
    }

    override fun close() = finish()

    private var code: String? = null

    override fun showCode(text: String?) {
        if (text == code) return
        code = text
        val bitmap = text?.let { Qr.bitmap(it, Look.px(this, 150)) }
        codeView.setImageBitmap(bitmap)
        codeView.visibility = if (bitmap == null) View.GONE else View.VISIBLE
    }

    override fun showPicture(picture: android.graphics.Bitmap?) {
        codeView.setImageBitmap(picture)
        codeView.layoutParams = codeView.layoutParams.apply { height = picture?.height ?: 0 }
        codeView.visibility = if (picture == null) View.GONE else View.VISIBLE
    }

    // ── Keys ────────────────────────────────────────────────────────────────────────────────

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (menuSheet.intercept(event)) {
            if (event.action == KeyEvent.ACTION_UP) {
                render()
                if (restartAfterSheet && !menuSheet.isShowing) {
                    restartAfterSheet = false
                    if (field == null) restart()
                }
            }
            return true
        }
        if (field != null && event.action == KeyEvent.ACTION_DOWN) {
            when {
                event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == Keys.SOFT_RIGHT -> if (input.text.isEmpty()) {
                    cancelField()
                    return true
                } else if (event.keyCode == Keys.SOFT_RIGHT) {
                    // The right soft key deletes a letter, as the phone's own fields do.
                    val t = input.text
                    val anchor = input.selectionStart
                    val focus = input.selectionEnd
                    if (anchor < 0 || focus < 0) return true
                    val start = minOf(anchor, focus).coerceAtMost(t.length)
                    val end = maxOf(anchor, focus).coerceAtMost(t.length)
                    if (start < end) {
                        t.delete(start, end)
                    } else {
                        if (start == 0) return true
                        t.delete(Character.offsetByCodePoints(t, start, -1), start)
                    }
                    render()
                    return true
                }
                Keys.isOk(event.keyCode) -> {
                    if (event.repeatCount == 0 && !event.isCanceled) submit()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = try {
        handleKeyDown(keyCode, event)
    } catch (e: Exception) {
        Log.w(TAG, "${screen.title}: a key failed", e)
        say("That didn't work.")
        true
    }

    /** OK, the soft keys and Back act when they are let go (the xp3 D-pad pattern): the down is
     *  tracked, so a long hold can be told apart and the key-up of a key that opened this page
     *  never acts here. The arrows act on the down and repeat while held. */
    private fun handleKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount == 0) pressed = null
        if (field != null) return super.onKeyDown(keyCode, event)
        if (Keys.isOk(keyCode) || Keys.isMenu(keyCode) || Keys.isBack(keyCode)) {
            if (event.repeatCount == 0 && !event.isCanceled) {
                event.startTracking()
                pressed = event.press(keyCode)
            }
            return true
        }
        message = null
        val index = rowListView.selectedIndex
        val row = rows.getOrNull(index)
        var rowsChanged = false
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> rowListView.moveSelection(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> rowListView.moveSelection(1)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val direction = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                val adjust = row?.adjust
                if (adjust != null) {
                    adjust(direction)
                    rowsChanged = true
                } else {
                    screen.jump(index, direction)?.let(rowListView::setSelectedIndex)
                }
            }
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                // A number picks that row of the page (headers not counted), the way the launcher's lists do.
                val n = keyCode - KeyEvent.KEYCODE_1
                val target = rows.indices.filter { !rows[it].header }.getOrNull(n) ?: return true
                rowListView.setSelectedIndex(target)
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        // Moving focus must not query display, network, storage or usage rows again.
        if (!isFinishing) {
            if (rowsChanged) refresh() else renderSelection()
        }
        return true
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (!event.isCanceled && pressed == event.press(keyCode) && Keys.isBack(keyCode)) {
            // Holding Back leaves Settings for the home screen.
            pressed = null
            finishAffinity()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (pressed != event.press(keyCode)) return super.onKeyUp(keyCode, event)
        pressed = null
        if (event.isCanceled) return true
        try {
            message = null
            val row = rows.getOrNull(rowListView.selectedIndex)
            when {
                Keys.isOk(keyCode) -> {
                    val ok = row?.ok
                    val adjust = row?.adjust
                    if (ok != null) ok() else adjust?.invoke(1)
                }
                Keys.isMenu(keyCode) -> openMenu()
                Keys.isBack(keyCode) -> if (!screen.back()) finish()
            }
        } catch (e: Exception) {
            Log.w(TAG, "${screen.title}: a key failed", e)
            say("That didn't work.")
        }
        if (!isFinishing) refresh()
        return true
    }

    private fun openMenu() {
        val items = screen.menu().map { (label, action) -> SheetItem(label) { safely(label) { action() }; refresh() } }.toMutableList()
        if (screen !is MainScreen) items += SheetItem("All settings") { open(Screens.MAIN) }
        items += SheetItem("Search settings") { open(Screens.SEARCH) }
        menuSheet.show(items, "Options")
        render()
    }

    private inline fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "${screen.title}: couldn't $what", e)
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        intent.getStringExtra(EXTRA_MESSAGE)?.let { say(it) }
    }

    companion object {
        private const val TAG = "Settings"
        const val EXTRA_SCREEN = "com.shomer.settings.SCREEN"
        const val EXTRA_ARG = "com.shomer.settings.ARG"
        private const val EXTRA_ROW = "com.shomer.settings.ROW"
        private const val EXTRA_KEY = "com.shomer.settings.KEY"
        private const val EXTRA_TITLE = "com.shomer.settings.TITLE"
        private const val EXTRA_MESSAGE = "com.shomer.settings.MESSAGE"
        internal const val EXTRA_VISIT = "com.shomer.settings.VISIT"
        private const val EXTRA_SEARCH_QUERY = "com.shomer.settings.SEARCH_QUERY"
        private const val EXTRA_ASKED = "com.shomer.settings.ASKED"
        private const val REQUEST_BASE = 900

        fun intentFor(context: Context, name: String, arg: String? = null): Intent =
            Intent(context, PageActivity::class.java).putExtra(EXTRA_SCREEN, name).putExtra(EXTRA_ARG, arg)
    }
}
