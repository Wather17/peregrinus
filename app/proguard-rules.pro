# Preserva nomes de arquivo e números de linha para stack traces legíveis.
-keepattributes SourceFile,LineNumberTable

# Preserva o enum persistido pelo nome no DataStore (ThemeMode.name).
-keepclassmembers enum org.peregrinus.app.data.ThemeMode { *; }
