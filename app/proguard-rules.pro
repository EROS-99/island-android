# Island — garder les classes déclarées dans le manifeste (déjà gardées par AAPT) et rester lisible en cas de crash
-keepattributes SourceFile,LineNumberTable
-keep class com.henoc.island.** { *; }
