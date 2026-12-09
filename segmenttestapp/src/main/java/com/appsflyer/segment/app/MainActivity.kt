package com.appsflyer.segment.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.appsflyer.AppsFlyerLib
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MainActivity : AppCompatActivity() {

    private lateinit var eventNameInput: EditText
    private lateinit var propertiesJsonInput: EditText
    private lateinit var conversionPayloadText: TextView
    private lateinit var deeplinkPayloadText: TextView
    private lateinit var toastBanner: TextView

    private var deeplinkDialog: Dialog? = null
    private val toastOffsetPx by lazy { TOAST_OFFSET_DP * resources.displayMetrics.density }

    private val hideToast = Runnable {
        toastBanner.animate()
            .alpha(0f)
            .translationY(toastOffsetPx)
            .setDuration(TOAST_ANIM_MS)
            .withEndAction { toastBanner.visibility = View.GONE }
            .start()
    }

    private val conversionListener: (String) -> Unit = { text ->
        runOnUiThread { conversionPayloadText.text = text }
    }

    private val deeplinkListener: (SamplePayloadFormatter.DeepLinkPresentation) -> Unit = { presentation ->
        runOnUiThread {
            deeplinkPayloadText.text = presentation.summary
            if (presentation.shouldPresentSheet) {
                SampleApplication.consumePendingDeeplinkSheet()
                showDeeplinkSheet(presentation.summary)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val rootContainer = findViewById<View>(R.id.root_container)
        val contentContainer = findViewById<LinearLayout>(R.id.content_container)
        val sdkVersionText = findViewById<TextView>(R.id.sdk_version_text)
        conversionPayloadText = findViewById(R.id.conversion_payload_text)
        deeplinkPayloadText = findViewById(R.id.deeplink_payload_text)
        eventNameInput = findViewById(R.id.event_name_input)
        propertiesJsonInput = findViewById(R.id.properties_json_input)
        toastBanner = findViewById(R.id.toast_banner)

        applyInsets(rootContainer, contentContainer)

        sdkVersionText.text = getString(R.string.sdk_version_format, AppsFlyerLib.getInstance().sdkVersion)

        conversionPayloadText.text =
            SampleApplication.latestConversionData ?: SamplePayloadFormatter.DEFAULT_CONVERSION_TEXT
        SampleApplication.onConversionDataUpdated = conversionListener

        if (savedInstanceState == null) {
            propertiesJsonInput.setText(SamplePayloadFormatter.DEFAULT_PROPERTIES_JSON)
        }
        propertiesJsonInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                trackCustom()
            }
            false
        }

        val rowTrackPurchase = findViewById<View>(R.id.row_track_purchase)
        val rowTrackEvent = findViewById<View>(R.id.row_track_event)
        val rowTrackCustom = findViewById<View>(R.id.row_track_custom)
        applyPressFeedback(rowTrackPurchase, filled = false)
        applyPressFeedback(rowTrackEvent, filled = false)
        applyPressFeedback(rowTrackCustom, filled = true)
        rowTrackPurchase.setOnClickListener {
            SampleApplication.analytics.track(
                "Purchase",
                buildJsonObject {
                    put("revenue", 9.99)
                    put("currency", "USD")
                }
            )
            showToast(getString(R.string.toast_tracked_format, "Purchase"))
        }
        rowTrackEvent.setOnClickListener {
            SampleApplication.analytics.track("Test Event", buildJsonObject {})
            showToast(getString(R.string.toast_tracked_format, "Test Event"))
        }
        rowTrackCustom.setOnClickListener { trackCustom() }

        deeplinkPayloadText.text =
            SampleApplication.latestDeeplinkData ?: SamplePayloadFormatter.DEFAULT_DEEPLINK_TEXT
        SampleApplication.onDeeplinkUpdated = deeplinkListener
        SampleApplication.consumePendingDeeplinkSheet()?.let { showDeeplinkSheet(it) }
        logOpenUrlIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        logOpenUrlIntent(intent)
    }

    private fun logOpenUrlIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val value = uri.getQueryParameter("deep_link_value").orEmpty()
        AfQALogger.log("[AF_QA][openURL] deep_link_value=$value url=$uri")
    }

    override fun onDestroy() {
        if (SampleApplication.onConversionDataUpdated === conversionListener) {
            SampleApplication.onConversionDataUpdated = null
        }
        if (SampleApplication.onDeeplinkUpdated === deeplinkListener) {
            SampleApplication.onDeeplinkUpdated = null
        }
        toastBanner.removeCallbacks(hideToast)
        deeplinkDialog?.dismiss()
        deeplinkDialog = null
        super.onDestroy()
    }

    private fun applyInsets(rootContainer: View, contentContainer: View) {
        val initialLeft = contentContainer.paddingLeft
        val initialTop = contentContainer.paddingTop
        val initialRight = contentContainer.paddingRight
        val initialBottom = contentContainer.paddingBottom
        val initialToastBottomMargin = (toastBanner.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            contentContainer.setPadding(
                initialLeft + insets.left,
                initialTop + insets.top,
                initialRight + insets.right,
                initialBottom + insets.bottom,
            )
            toastBanner.layoutParams = (toastBanner.layoutParams as ViewGroup.MarginLayoutParams).apply {
                bottomMargin = initialToastBottomMargin + insets.bottom
            }
            windowInsets
        }
    }

    private fun trackCustom() {
        val validation = SamplePayloadFormatter.validateCustomTrack(
            eventNameInput.text.toString(),
            propertiesJsonInput.text.toString(),
        )
        when (validation) {
            is SamplePayloadFormatter.CustomTrackValidation.Invalid ->
                AlertDialog.Builder(this)
                    .setMessage(validation.message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            is SamplePayloadFormatter.CustomTrackValidation.Valid -> {
                SampleApplication.analytics.track(validation.eventName, validation.properties)
                showToast(getString(R.string.toast_tracked_format, validation.eventName))
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applyPressFeedback(view: View, filled: Boolean) {
        val pressedAlpha = if (filled) 0.88f else 0.92f
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> animatePress(v, PRESSED_SCALE, pressedAlpha)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animatePress(v, 1f, 1f)
            }
            false
        }
    }

    private fun animatePress(view: View, scale: Float, alpha: Float) {
        view.animate()
            .scaleX(scale)
            .scaleY(scale)
            .alpha(alpha)
            .setDuration(PRESS_ANIM_MS)
            .start()
    }

    private fun showToast(message: String) {
        toastBanner.removeCallbacks(hideToast)
        toastBanner.animate().cancel()
        toastBanner.text = message
        toastBanner.visibility = View.VISIBLE
        toastBanner.alpha = 0f
        toastBanner.translationY = toastOffsetPx
        toastBanner.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(TOAST_ANIM_MS)
            .start()
        toastBanner.postDelayed(hideToast, TOAST_VISIBLE_MS)
    }

    private fun showDeeplinkSheet(payload: String) {
        if (isFinishing || isDestroyed) return
        deeplinkDialog?.dismiss()

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_deeplink)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * SHEET_HEIGHT_FRACTION).toInt(),
            )
        }
        dialog.findViewById<TextView>(R.id.deeplink_sheet_payload).text = payload
        dialog.findViewById<View>(R.id.deeplink_sheet_done).setOnClickListener { dialog.dismiss() }
        dialog.show()
        deeplinkDialog = dialog
    }

    private companion object {
        const val TOAST_ANIM_MS = 200L
        const val TOAST_VISIBLE_MS = 1600L
        const val TOAST_OFFSET_DP = 12f
        const val PRESS_ANIM_MS = 80L
        const val PRESSED_SCALE = 0.98f
        const val SHEET_HEIGHT_FRACTION = 0.80f
    }
}
