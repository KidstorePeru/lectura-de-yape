// SOLO PARA PRUEBAS EN EL EMULADOR. Publica avisos falsos con el mismo identificador que Yape.
// Nunca se instala en un celular real ni se entrega.
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "pe.pagos.simulador"
    compileSdk = 35
    defaultConfig { applicationId = "com.bcp.innovacxion.yapeapp"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "prueba" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
