package pe.pagos.simulador

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64

/** adb shell am broadcast -n com.bcp.innovacxion.yapeapp/pe.pagos.simulador.Simular --es b64 TEXTO --ei id 1 */
class Simular : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val texto = String(Base64.decode(i.getStringExtra("b64"), Base64.DEFAULT))
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("p", "Pruebas", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(i.getIntExtra("id", 1), Notification.Builder(c, "p").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Confirmación de Pago").setContentText(texto).setStyle(Notification.BigTextStyle().bigText(texto)).build())
    }
}
