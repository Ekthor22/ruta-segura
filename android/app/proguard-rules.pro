# RutaSegura — reglas de R8
# Conserva número de línea para poder leer los informes de fallas (con el archivo mapping.txt)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute RS

# Vista personalizada usada por la interfaz
-keep class cl.ekthor.rutasegura.SosButton { public <init>(...); }

# Google Play Billing trae sus propias reglas; solo silenciamos avisos
-dontwarn com.android.billingclient.**
