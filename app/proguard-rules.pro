# Keep ONNX Runtime JNI
-keep class ai.onnxruntime.** { *; }
-keep class com.microsoft.onnxruntime.** { *; }

# Keep Apache POI XWPF essential classes
-keep class org.apache.poi.** { *; }
-keep class org.openxmlformats.** { *; }
-keep class javax.xml.stream.** { *; }
-dontwarn org.apache.xmlbeans.**
-dontwarn org.openxmlformats.**
-dontwarn org.etsi.uri.**
