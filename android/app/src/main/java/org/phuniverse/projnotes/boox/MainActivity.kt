package org.phuniverse.projnotes.boox

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.Executors

class App : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Onyx's pen SDK reaches into hidden framework methods; this must run before any of
        // its classes load, or its static setup fails for the life of the process.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
    }
}

/** A screen of the app: builds its view each time it is shown, so what it shows is fresh. */
abstract class Screen(val a: MainActivity) {
    val tree get() = a.tree!!
    abstract fun view(): View
    /** A page key (volume, page up/down); true when used. */
    open fun key(code: Int): Boolean = false
    /** Back pressed; true when the screen handled it itself. */
    open fun back(): Boolean = false
    /** Covered by another screen or about to go. */
    open fun pause() {}
    /** Gone for good. */
    open fun close() {}
}

/**
 * One activity, a stack of screens, no transitions. Everything the app reads comes from
 * the notes folder picked once (Syncthing's copy of ~/notes); it asks for no network.
 */
class MainActivity : Activity() {
    var tree: Tree? = null
    private val stack = ArrayList<Screen>()
    private lateinit var host: FrameLayout
    /** Body text: EB Garamond runs small, so a little larger than usual. */
    val base: Float by lazy { TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 21f, resources.displayMetrics) }
    val main = Handler(Looper.getMainLooper())
    /** Pdfium is not thread-safe: every PDF call runs on this one thread. */
    val pdf = Executors.newSingleThreadExecutor()
    val pen by lazy { OnyxPen.create(this) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Type.init(this)
        host = FrameLayout(this)
        setContentView(host)
        pen.quality(host)
        val saved = getSharedPreferences("boox", MODE_PRIVATE).getString("root", null)
        val uri = saved?.let { Uri.parse(it) }
        if (uri != null && contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) {
            tree = Tree(this, uri)
            migrate()                       // queued before the first look at laptop.json
            push(TodayScreen(this))
        } else push(PickScreen(this))
    }

    /** Once: move each source's notes next to its PDF and its ink to `_ink/` (Study.migrate). */
    private fun migrate() {
        val t = tree ?: return
        bg {
            val n = Study.migrate(t)
            if (n > 0) main.post { toast("Moved the notes and ink of ${plural(n, "source")} to the new layout"); refresh() }
            Study.refreshSheets(t)          // sheets older than their PDF's layout get its block links
            val prefs = getSharedPreferences("boox", MODE_PRIVATE)
            if (prefs.getInt("tidied", 0) < 1) {   // once: pictures that text now stands for (Study.tidy)
                val k = Study.tidy(t)
                prefs.edit().putInt("tidied", 1).apply()
                if (k > 0) main.post { toast("Removed ${plural(k, "picture")} of passages and questions that are text now"); refresh() }
            }
        }
    }

    fun pickFolder() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        startActivityForResult(i, 1)
    }

    @Deprecated("Activity result API needs AndroidX; this app has none")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data ?: return
        if (req != 1 || res != RESULT_OK) return
        contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        getSharedPreferences("boox", MODE_PRIVATE).edit().putString("root", uri.toString()).apply()
        tree = Tree(this, uri)
        while (stack.isNotEmpty()) stack.removeAt(stack.size - 1).close()
        push(TodayScreen(this))
        migrate()
    }

    fun push(s: Screen) {
        stack.lastOrNull()?.pause()
        stack.add(s)
        show()
    }

    fun pop() {
        if (stack.size <= 1) {
            if (stack.lastOrNull() !is TodayScreen && tree != null) { tab("today"); return }   // back from a tab goes Today
            finish(); return
        }
        stack.removeAt(stack.size - 1).also { it.pause(); it.close() }
        show()
    }

    /** Swap the top screen for another (the back button then skips the old one). */
    fun replace(s: Screen) {
        stack.removeAt(stack.size - 1).also { it.pause(); it.close() }
        stack.add(s)
        show()
    }

    /** A tab of the bar at the bottom: its screen becomes the only one on the stack. */
    fun tab(key: String) {
        if (tree == null) return
        if (key == "write") {
            push(PenPadScreen(this, PenPadScreen.Mode.FLEETING, "Fleeting note", null) { r -> Capture.save(this, r) })
            return
        }
        val s: Screen = when (key) {
            "shelf" -> ShelfScreen(this)
            "review" -> ReviewScreen(this)
            else -> TodayScreen(this)
        }
        while (stack.isNotEmpty()) stack.removeAt(stack.size - 1).also { it.pause(); it.close() }
        stack.add(s)
        show()
    }

    /** Back to the first screen. */
    fun home() {
        while (stack.size > 1) stack.removeAt(stack.size - 1).also { it.pause(); it.close() }
        show()
    }

    fun refresh() = show()

    /** When `_boox/laptop.json` changed (a sync), take in the questions and answers written on the laptop. */
    private var laptopSeen = -1L
    private fun checkLaptop() {
        val t = tree ?: return
        bg {
            val m = t.modified(Laptop.PATH)
            if (m != laptopSeen) {
                laptopSeen = m
                if (m > 0 && Laptop.take(t) > 0) main.post { refresh() }
            }
        }
    }

    private fun show() {
        checkLaptop()
        host.removeAllViews()
        host.addView(stack.last().view())
        pen.fullRefresh(host)
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    fun bg(work: () -> Unit) = pdf.execute { runCatching(work).onFailure { e -> main.post { toast("Error: ${e.message}") } } }

    @Deprecated("Back handling without AndroidX")
    override fun onBackPressed() {
        if (stack.lastOrNull()?.back() != true) pop()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val page = when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> true
            else -> false
        }
        if (!page) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) stack.lastOrNull()?.key(e.keyCode)
        return true
    }

    private var paused = false

    override fun onPause() {
        super.onPause()
        paused = true
        stack.lastOrNull()?.pause()
    }

    override fun onResume() {
        super.onResume()
        if (paused && stack.isNotEmpty()) show()   // back from another app: rebuild, the files may have synced
        paused = false
    }

    override fun onDestroy() {
        while (stack.isNotEmpty()) stack.removeAt(stack.size - 1).close()
        pdf.shutdown()
        super.onDestroy()
    }

    companion object {
        fun isNext(code: Int) = code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_PAGE_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_RIGHT
    }
}
