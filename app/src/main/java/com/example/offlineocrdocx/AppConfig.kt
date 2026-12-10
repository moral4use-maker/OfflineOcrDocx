package com.example.offlineocrdocx

object AppConfig {
    const val PDF_RENDER_DPI = 300
    const val ORT_THREADS = 3
    const val USE_NNAPI = true

    // Detector (DB) postprocess
    const val DB_THRESH = 0.30f
    const val DB_MIN_AREA = 50
    const val DB_UNCLIP = 1.5f

    // Layout score threshold
    const val LAYOUT_SCORE_THRESH = 0.30f
}
