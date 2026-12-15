package com.example.offlineocrdocx.model

object ModelRegistry {
    // Filenames expected under assets/models/
    const val DOCLAYOUT = "PP-DocLayout-M_int8.onnx" // pick one of: S, M, M_int8, M_fp16

    const val DET = "PP-OCRv6_medium_det_int8.onnx" // or: small_det, medium_det_fp16, v5_mobile_det
    const val DET_V5 = "PP-OCRv5_mobile_det.onnx"

    // Orientation (optional)
    const val DOC_ORI = "PP-LCNet_x1_0_doc_ori.onnx"
    const val TEXTLINE_ORI = "PP-LCNet_x0_25_textline_ori.onnx" // lite

    // Recognition: choose multilingual single model or per-language
    const val REC_MULTILINGUAL = "PP-OCRv6_medium_rec_int8.onnx" // if available as multilingual

    const val REC_ARABIC = "arabic_PP-OCRv5_mobile_rec.onnx"
    const val REC_ENGLISH = "en_PP-OCRv5_mobile_rec.onnx"

    // Table structure
    const val TABLE_STRUCT = "SLANet_plus.onnx"
}
