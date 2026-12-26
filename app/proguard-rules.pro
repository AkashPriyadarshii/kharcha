# Optional codecs referenced by Apache Commons Compress (fastexcel-reader);
# XLSX files only use DEFLATE/ZIP, so these optional classes are never loaded.
-dontwarn com.github.luben.zstd.**
-dontwarn org.tukaani.xz.**
