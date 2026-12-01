package nl.barry.concertagenda

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* Alle meldingen van de app gaan hierlangs: eerst met het gitaar-icoontje; weigert de telefoon dat, dan met het
   standaard-belletje (liever een melding met een bel dan geen melding). Wat er gebeurde staat in de voorkeuren,
   zodat de infopagina kan laten zien of meldingen werken. */
object Notify {
    private const val PREFS = "bandnews"

    fun allowed(ctx: Context): Boolean = (Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun channel(ctx: Context, id: String, name: String, importance: Int) {
        if (Build.VERSION.SDK_INT >= 26) ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, name, importance))
    }

    fun send(ctx: Context, id: Int, b: NotificationCompat.Builder): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        if (!allowed(ctx)) { p.edit().putString("lastnote", "$now · niet verstuurd: meldingen staan uit").apply(); return false }
        return try {
            NotificationManagerCompat.from(ctx).notify(id, b.setSmallIcon(R.drawable.ic_stat_guitar).build())
            p.edit().putString("lastnote", "$now · verstuurd").apply(); true
        } catch (e: SecurityException) {
            p.edit().putString("lastnote", "$now · niet verstuurd: geen toestemming").apply(); false
        } catch (e: Exception) {
            try {
                NotificationManagerCompat.from(ctx).notify(id, b.setSmallIcon(android.R.drawable.ic_popup_reminder).build())
                p.edit().putString("lastnote", "$now · verstuurd met belletje (gitaar lukte niet: ${e.javaClass.simpleName})").apply(); true
            } catch (x: Exception) {
                p.edit().putString("lastnote", "$now · mislukt: ${x.javaClass.simpleName}").apply(); false
            }
        }
    }
}
