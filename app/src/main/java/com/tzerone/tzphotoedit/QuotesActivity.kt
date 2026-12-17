package com.tzerone.tzphotoedit

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.tzerone.tzphotoedit.databinding.ActivityQuotesBinding
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

class QuotesActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_QUOTE = "extra_quote"
    }

    private lateinit var binding: ActivityQuotesBinding
    private var currentLang = 0 // 0 = English, 1 = Bengali
    private var currentCategory = ""
    private var langDropdown: CompactDropdown.Controller? = null
    private var categoryDropdown: CompactDropdown.Controller? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var quotesLoadGen = 0
    private var loadedQuotesMap: Map<String, List<String>> = emptyMap()
    private val bengaliTypeface: Typeface by lazy {
        AssetRepository.resolveTypeface(this, "fonts/Bangla/NotoSansBengali-Regular.ttf")
    }
    private val bengaliBoldTypeface: Typeface by lazy {
        AssetRepository.resolveTypeface(this, "fonts/Bangla/NotoSansBengali-Bold.ttf")
    }

    private fun containsBengali(text: CharSequence): Boolean {
        for (i in 0 until text.length) {
            if (text[i] in '\u0980'..'\u09FF') return true
        }
        return false
    }

    private val dropdownTypefaceResolver: (CharSequence, Boolean) -> Typeface? = { text, bold ->
        if (containsBengali(text)) {
            if (bold) bengaliBoldTypeface else bengaliTypeface
        } else {
            null
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        binding = ActivityQuotesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(sysBars.left, sysBars.top, sysBars.right, sysBars.bottom)
            v.setBackgroundColor(ThemeManager.statusBarBg(ThemeManager.isDark(this)))
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        applyQuotesTheme()

        binding.btnBackQuotes.setOnClickListener {
            setResult(Activity.RESULT_CANCELED)
            finish()
        }

        val langItems = listOf(
            CompactDropdown.Item("0", "English", "EN"),
            CompactDropdown.Item("1", "বাংলা", "BN")
        )
        val langCtrl = CompactDropdown.create(
            context = this,
            items = langItems,
            initialId = "0",
            align = CompactDropdown.PopupAlign.END,
            wrapTriggerText = true,
            typefaceResolver = dropdownTypefaceResolver
        ) { picked ->
            currentLang = picked.id.toIntOrNull() ?: 0
            populateCategories()
        }
        langDropdown = langCtrl
        binding.quoteLangSlot.removeAllViews()
        binding.quoteLangSlot.addView(langCtrl.trigger)

        populateCategories()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ThemeManager.getThemeMode(this) == ThemeManager.ThemeMode.SYSTEM) {
            applyQuotesTheme()
            langDropdown?.refreshTheme()
            categoryDropdown?.refreshTheme()
            renderQuotes(currentMap()[currentCategory].orEmpty())
        }
    }

    @Suppress("DEPRECATION")
    private fun applyQuotesTheme() {
        val dark = ThemeManager.isDark(this)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val sysCol = ThemeManager.statusBarBg(dark)
            window.statusBarColor = sysCol
            window.navigationBarColor = sysCol
        }
        binding.root.setBackgroundColor(ThemeManager.statusBarBg(dark))
        binding.quotesRoot.setBackgroundColor(ThemeManager.workspaceBg(dark))
        binding.quotesHeaderBar.setBackgroundColor(if (dark) ThemeManager.panelBg(true) else Color.WHITE)
        binding.quotesTitle.setTextColor(ThemeManager.textPrimary(dark))
        binding.btnBackQuotes.setColorFilter(ThemeManager.textPrimary(dark))
        binding.quotesScroll.setBackgroundColor(ThemeManager.workspaceBg(dark))
    }

    private fun currentMap(): Map<String, List<String>> {
        if (loadedQuotesMap.isNotEmpty()) return loadedQuotesMap
        val code = if (currentLang == 0) "en" else "bn"
        return AssetRepository.loadQuotes(this, code)
    }

    private fun populateCategories() {
        val langCode = if (currentLang == 0) "en" else "bn"
        val reqGen = ++quotesLoadGen
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val map = AssetRepository.loadQuotes(appCtx, langCode)
                mainHandler.post {
                    if (isDestroyed || isFinishing || reqGen != quotesLoadGen) return@post
                    loadedQuotesMap = map
                    val categories = map.keys.toList()
                    val items = categories.map { CompactDropdown.Item(it, it, it) }
                    val firstCat = categories.firstOrNull() ?: ""
                    currentCategory = firstCat
                    val dd = categoryDropdown
                    if (dd == null) {
                        val maxCatWidthPx = (resources.displayMetrics.widthPixels - dp(196)).coerceAtLeast(dp(116))
                        val ctrl = CompactDropdown.create(
                            context = this,
                            items = items,
                            initialId = firstCat,
                            align = CompactDropdown.PopupAlign.END,
                            wrapTriggerText = true,
                            maxTriggerWidthPx = maxCatWidthPx,
                            typefaceResolver = dropdownTypefaceResolver
                        ) { picked ->
                            currentCategory = picked.id
                            renderQuotes(loadedQuotesMap[picked.id].orEmpty())
                        }
                        categoryDropdown = ctrl
                        binding.quoteCategorySlot.removeAllViews()
                        binding.quoteCategorySlot.addView(ctrl.trigger)
                    } else {
                        dd.setItems(items, firstCat)
                    }
                    if (categories.isNotEmpty()) {
                        renderQuotes(map[firstCat].orEmpty())
                    } else {
                        renderQuotes(emptyList())
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        quotesLoadGen++
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun renderQuotes(quotes: List<String>) {
        val dark = ThemeManager.isDark(this)
        binding.quotesListContainer.removeAllViews()
        for (q in quotes) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ThemeManager.dialogCardDrawable(this@QuotesActivity, dark, 10)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = dp(8)
                layoutParams = lp
                elevation = dp(1).toFloat()
            }
            val tv = TextView(this).apply {
                text = q
                textSize = 15f
                if (currentLang == 1 || q.any { it in '\u0980'..'\u09FF' }) {
                    typeface = bengaliTypeface
                }
                setTextColor(ThemeManager.textPrimary(dark))
            }
            card.addView(tv)
            card.setOnClickListener {
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_QUOTE, q))
                finish()
            }
            binding.quotesListContainer.addView(card)
        }
    }
}
