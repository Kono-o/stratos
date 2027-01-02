-keepattributes *Annotation*, InnerClasses
-dontwarn org.slf4j.**

# Google Cast resolves this provider by manifest class name.
-keep class app.stratos.ui.StratosCastOptions { public <init>(); *; }

# The tokenizer resolves its dictionary resources relative to the package.
-keepnames class com.atilika.kuromoji.** { *; }
