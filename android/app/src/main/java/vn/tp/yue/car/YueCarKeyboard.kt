package vn.tp.yue.car

import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.WebView
import android.widget.EditText
import com.google.android.gms.car.input.CarEditable
import com.google.android.gms.car.input.CarEditableListener
import com.google.android.gms.car.input.InputManager
import org.json.JSONObject

/**
 * Routes text input through the car projection's own IME.
 *
 * The car activity window lives on a virtual display owned by Android Auto,
 * so the phone IME can never show there — InputMethodManager.showSoftInput()
 * always fails with STATUS_FAIL. Instead we hand a [CarEditable] to the car
 * [InputManager]; the head unit draws its keyboard and feeds text back through
 * the [InputConnection] we return.
 */
class YueCarKeyboard(
    private val inputManager: InputManager,
    private val webView: WebView,
) {
    private var activeEditable: CarEditable? = null

    /** Bind the car keyboard to a native [EditText] (dock URL field). */
    fun attach(editText: EditText) {
        if (activeEditable != null) return
        val editable = object : CarEditable {
            override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
                editText.onCreateInputConnection(outAttrs)
            override fun setCarEditableListener(listener: CarEditableListener?) {}
            override fun setInputEnabled(enabled: Boolean) {
                editText.isEnabled = enabled
            }
        }
        start(editable)
    }

    /** Bind the car keyboard to whatever text field is focused inside the WebView. */
    fun attachWebView() {
        if (activeEditable != null) return
        val editable = object : CarEditable {
            override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection =
                JsInputConnection(webView)
            override fun setCarEditableListener(listener: CarEditableListener?) {}
            override fun setInputEnabled(enabled: Boolean) {}
        }
        start(editable)
    }

    fun detach() {
        activeEditable = null
        try {
            inputManager.stopInput()
        } catch (_: Exception) {}
    }

    private fun start(editable: CarEditable) {
        try {
            if (!inputManager.isValid()) return
            inputManager.startInput(editable)
            activeEditable = editable
        } catch (_: Exception) {}
    }

    /** Handles {"type":"CAR_INPUT","on":bool} posted by the injected focus bridge. */
    fun onFieldFocusChanged(webViewFocused: Boolean) {
        if (webViewFocused) attachWebView() else detach()
    }

    /**
     * InputConnection that forwards car-keyboard edits into the focused DOM
     * element via the __yueImeInput JS hook (document-start script in
     * YueCarScreen). Covers commit/delete/enter — enough for search boxes and
     * URL fields on the head unit.
     */
    private class JsInputConnection(private val webView: WebView) :
        BaseInputConnection(webView, false) {

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            val t = text?.toString() ?: return false
            js("ins", t)
            return true
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            js("comp", text?.toString() ?: "")
            return true
        }

        override fun finishComposingText(): Boolean {
            js("compDone", "")
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (beforeLength > 0) js("del", beforeLength.toString())
            if (afterLength > 0) js("delFwd", afterLength.toString())
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> js("del", "1")
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> js("enter", "")
                KeyEvent.KEYCODE_TAB -> js("tab", "")
            }
            return true
        }

        private fun js(op: String, arg: String) {
            val payload = JSONObject.quote(arg)
            webView.evaluateJavascript(
                "window.__yueImeInput&&window.__yueImeInput('$op',$payload)", null)
        }
    }
}
