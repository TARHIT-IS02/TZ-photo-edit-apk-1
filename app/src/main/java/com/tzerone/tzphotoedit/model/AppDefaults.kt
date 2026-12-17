package com.tzerone.tzphotoedit.model

import android.graphics.Color
import android.graphics.Typeface

object AppDefaults {
    const val DIM_PRESET_LOW = 720
    const val DIM_PRESET_DEFAULT = 1280
    const val DIM_PRESET_HIGH = 2048
    const val DIM_PRESET_VERY_HIGH = 3840
    const val DIM_PRESET_ULTRA = 7680

    val defaultColors: List<Int> = listOf(
        "#000000", "#ffffff", "#f44336", "#ffcdd2", "#b71c1c", "#e91e63",
        "#f8bbd0", "#880e4f", "#9c27b0", "#673ab7", "#3f51b5", "#2196f3",
        "#bbdefb", "#0d47a1", "#03a9f4", "#00bcd4", "#009688", "#4caf50",
        "#c8e6c9", "#1b5e20", "#8bc34a", "#cddc39", "#ffeb3b", "#fff9c4",
        "#f57f17", "#ffc107", "#ff9800", "#ff5722", "#795548", "#9e9e9e",
        "#f5f5f5", "#e0e0e0", "#bdbdbd", "#757575", "#212121", "#607d8b"
    ).map { Color.parseColor(it) }

    val defaultGradients: List<GradientFill> = listOf(
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.BLACK), GradientStop(1f, Color.WHITE))),
        GradientFill(GradientDirection.LINEAR_H, 90f, listOf(GradientStop(0f, Color.BLACK), GradientStop(1f, Color.WHITE))),
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.parseColor("#99daff")), GradientStop(1f, Color.parseColor("#008080")))),
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.parseColor("#aec320")), GradientStop(1f, Color.parseColor("#80940f")))),
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.parseColor("#d4a883")), GradientStop(1f, Color.parseColor("#9c8fa1")))),
        GradientFill(GradientDirection.LINEAR_H, 90f, listOf(GradientStop(0f, Color.parseColor("#239eca")), GradientStop(1f, Color.parseColor("#036082")))),
        GradientFill(GradientDirection.LINEAR_H, 90f, listOf(GradientStop(0f, Color.parseColor("#9e9e9e")), GradientStop(1f, Color.parseColor("#2196f3")))),
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.parseColor("#b3c9bc")), GradientStop(1f, Color.parseColor("#4b696b")))),
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.parseColor("#ffc107")), GradientStop(1f, Color.parseColor("#00bcd4")))),
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.WHITE), GradientStop(1f, Color.parseColor("#b6b6b6")))),
        GradientFill(GradientDirection.LINEAR_V, 180f, listOf(GradientStop(0f, Color.parseColor("#2f93c7")), GradientStop(1f, Color.parseColor("#1f5e8a")))),
        GradientFill(GradientDirection.RADIAL, 0f, listOf(GradientStop(0f, Color.parseColor("#800080")), GradientStop(1f, Color.BLACK))),
        GradientFill(GradientDirection.RADIAL, 0f, listOf(GradientStop(0f, Color.parseColor("#f0f0f0")), GradientStop(1f, Color.parseColor("#cfcfcf")))),
        GradientFill(GradientDirection.RADIAL, 0f, listOf(GradientStop(0f, Color.parseColor("#fba939")), GradientStop(1f, Color.parseColor("#ba2b60")))),
        GradientFill(GradientDirection.RADIAL, 0f, listOf(GradientStop(0f, Color.parseColor("#239eca")), GradientStop(1f, Color.parseColor("#036082")))),
        // Added from tz_gradients_blue.json & tz_gradients_gray.json
        GradientFill(
            type = GradientDirection.RADIAL,
            angle = 0f,
            stops = listOf(GradientStop(0f, Color.parseColor("#203556")), GradientStop(1f, Color.parseColor("#131c2e"))),
            startX = 0.5f,
            startY = 0.5f,
            endX = 0.95999998f,
            endY = 0.95999998f
        ),
        GradientFill(
            type = GradientDirection.RADIAL,
            angle = 0f,
            stops = listOf(GradientStop(0f, Color.parseColor("#d1dce3")), GradientStop(1f, Color.parseColor("#7b888f"))),
            startX = 0.5f,
            startY = 0.5f,
            endX = 0.95999998f,
            endY = 0.95999998f
        ),
        GradientFill(
            type = GradientDirection.RADIAL,
            angle = 0f,
            stops = listOf(GradientStop(0f, Color.parseColor("#d1dce3")), GradientStop(1f, Color.parseColor("#7b888f"))),
            startX = 0.5f,
            startY = 0.5f,
            endX = 1f,
            endY = 0.5f
        ),
        GradientFill(
            type = GradientDirection.RADIAL,
            angle = 0f,
            stops = listOf(GradientStop(0f, Color.parseColor("#203556")), GradientStop(1f, Color.parseColor("#131c2e"))),
            startX = 0.5f,
            startY = 0.5f,
            endX = 1f,
            endY = 0.5f
        ),
        GradientFill(
            type = GradientDirection.LINEAR_V,
            angle = 180f,
            stops = listOf(GradientStop(0f, Color.TRANSPARENT), GradientStop(1f, Color.BLACK)),
            startX = 0.5f,
            startY = 0f,
            endX = 0.5f,
            endY = 1f
        )
    )

    val defaultBgPresets: List<SavedBackgroundPreset> by lazy {
        listOf(
            SavedBackgroundPreset(
                id = "bg_def_slate",
                name = "Studio Slate",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.RADIAL, 0f,
                    listOf(GradientStop(0f, Color.parseColor("#B8C6DB")), GradientStop(1f, Color.parseColor("#6B7B8C")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_ocean",
                name = "Ocean Teal",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.LINEAR_V, 180f,
                    listOf(GradientStop(0f, Color.parseColor("#2193B0")), GradientStop(1f, Color.parseColor("#6DD5ED")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_sunset",
                name = "Sunset Coral",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.LINEAR_DIAG, 135f,
                    listOf(GradientStop(0f, Color.parseColor("#FF512F")), GradientStop(1f, Color.parseColor("#DD2476")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_royal",
                name = "Royal Indigo",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.LINEAR_DIAG, 135f,
                    listOf(GradientStop(0f, Color.parseColor("#373B44")), GradientStop(1f, Color.parseColor("#4286F4")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_aurora",
                name = "Mint Breeze",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.LINEAR_V, 180f,
                    listOf(GradientStop(0f, Color.parseColor("#11998E")), GradientStop(1f, Color.parseColor("#38EF7D")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_dusk",
                name = "Violet Dusk",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.RADIAL, 0f,
                    listOf(GradientStop(0f, Color.parseColor("#7F00FF")), GradientStop(1f, Color.parseColor("#1E0536")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_gold",
                name = "Warm Gold",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.LINEAR_H, 90f,
                    listOf(GradientStop(0f, Color.parseColor("#F7971E")), GradientStop(1f, Color.parseColor("#FFD200")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_ember",
                name = "Deep Ember",
                type = BackgroundType.GRADIENT,
                gradient = GradientFill(
                    GradientDirection.RADIAL, 0f,
                    listOf(GradientStop(0f, Color.parseColor("#BA2B60")), GradientStop(1f, Color.parseColor("#1F1124")))
                )
            ),
            SavedBackgroundPreset(
                id = "bg_def_white",
                name = "Pure White",
                type = BackgroundType.COLOR,
                color = Color.WHITE
            ),
            SavedBackgroundPreset(
                id = "bg_def_black",
                name = "Matte Black",
                type = BackgroundType.COLOR,
                color = Color.parseColor("#121212")
            ),
            SavedBackgroundPreset(
                id = "bg_def_cream",
                name = "Soft Cream",
                type = BackgroundType.COLOR,
                color = Color.parseColor("#FAF3E0")
            ),
            SavedBackgroundPreset(
                id = "bg_def_navy",
                name = "Midnight",
                type = BackgroundType.COLOR,
                color = Color.parseColor("#0F172A")
            )
        )
    }

    // Keep 2 built-in System fonts in the Fonts picker; add more entries here if needed later.
    val fontMap: Map<String, Typeface> = mapOf(
        "Sans Regular" to Typeface.SANS_SERIF,
        "Serif Bold" to Typeface.create(Typeface.SERIF, Typeface.BOLD)
    )

    // Preserves legacy system font keys referenced by saved projects & JsonPresetCodec styles.
    val systemFontFallbackMap: Map<String, Typeface> = mapOf(
        "Sans Regular" to Typeface.SANS_SERIF,
        "Sans Bold" to Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
        "Sans Condensed" to Typeface.create("sans-serif-condensed", Typeface.BOLD),
        "Serif Regular" to Typeface.SERIF,
        "Serif Bold" to Typeface.create(Typeface.SERIF, Typeface.BOLD),
        "Monospace" to Typeface.MONOSPACE,
        "Cursive / Script" to Typeface.create("cursive", Typeface.NORMAL),
        "Casual" to Typeface.create("casual", Typeface.BOLD)
    )

    val quotesEn: Map<String, List<String>> = mapOf(
        "Inspiration" to listOf(
            "Believe you can, and you are already halfway there.",
            "Turn every challenge into a stepping stone for growth.",
            "Small steps every day create extraordinary results."
        ),
        "Motivation" to listOf(
            "Focus on progress, not perfection.",
            "Dream big, start small, and stay consistent.",
            "Your only real limit is the mindset you choose."
        ),
        "Success" to listOf(
            "Work hard in silence and let your success speak.",
            "Excellence is not an act, it is a daily habit."
        ),
        "Life" to listOf(
            "Grateful hearts find beauty in every ordinary moment.",
            "Create a life that feels as good inside as it looks outside."
        )
    )

    val quotesBn: Map<String, List<String>> = mapOf(
        "অনুপ্রেরণা" to listOf(
            "স্বপ্ন সেটা নয় যা তুমি ঘুমিয়ে দেখো, স্বপ্ন সেটাই যা তোমাকে ঘুমাতে দেয় না।",
            "প্রতিটি নতুন দিন নিজেকে নতুনভাবে গড়ে তোলার আরেকটি সুযোগ।",
            "ছোট ছোট প্রচেষ্টাই একদিন বড় সাফল্যের পথ তৈরি করে।"
        ),
        "সাফল্য" to listOf(
            "নীরবে পরিশ্রম করো, তোমার সাফল্যই পৃথিবীকে জানিয়ে দেবে।",
            "ধৈর্য আর একাগ্রতা থাকলে অসম্ভবকেও সম্ভব করা যায়।",
            "হেরে যাওয়া মানেই শেষ নয়, বরং নতুন করে শুরু করার শিক্ষা।"
        ),
        "জীবন" to listOf(
            "যে নিজের ওপর বিশ্বাস রাখে, তার জন্য কোনো পথই কঠিন নয়।",
            "অন্যের সাথে তুলনা নয়, গতকালের চেয়ে আজ ভালো হওয়াই আসল জয়।"
        ),
        "ইতিবাচকতা" to listOf(
            "কৃতজ্ঞ হৃদয়ই জীবনে সবচেয়ে বেশি শান্তি ও আনন্দ খুঁজে পায়।",
            "কঠিন সময় মানুষকে ভেঙে দেয় না, বরং আরও দৃঢ় করে তোলে।"
        )
    )
}
