Models expected (filenames as per ModelRegistry.kt):
- PP-DocLayout-M_int8.onnx           # document layout (choose one: *_S/M/M_int8/M_fp16)
- PP-OCRv6_medium_det_int8.onnx      # text detector (choose any suitable detector you have)
- PP-LCNet_x1_0_doc_ori.onnx         # optional: document orientation
- PP-LCNet_x0_25_textline_ori.onnx   # optional: text-line orientation (lite)
- PP-OCRv6_medium_rec_int8.onnx      # recognition (multilingual if available)
- arabic_PP-OCRv5_mobile_rec.onnx    # optional: Arabic-only recognizer
- en_PP-OCRv5_mobile_rec.onnx        # optional: English-only recognizer
- SLANet_plus.onnx                   # table structure

Dictionaries under assets/dicts/:
- ppocrv6_dict.txt, arabic_v5_dict.txt, en_v5_dict.txt, slanet*_dict.txt
