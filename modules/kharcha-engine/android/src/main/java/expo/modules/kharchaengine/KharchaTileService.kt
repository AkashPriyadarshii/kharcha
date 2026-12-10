package expo.modules.kharchaengine

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Static Quick Settings tile: opens the app only. Carries no amounts or
 * account state, so nothing financial is exposed on the QS panel.
 */
class KharchaTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        configureTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        configureTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { launchApp() }
        } else {
            launchApp()
        }
    }

    private fun configureTile() {
        val tile = qsTile ?: return
        tile.label = tileLabel()
        tile.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_agenda)
        tile.state = Tile.STATE_ACTIVE
        tile.updateTile()
    }

    private fun tileLabel(): CharSequence {
        val fromApp = applicationInfo?.loadLabel(packageManager)?.toString()?.trim()
        return if (!fromApp.isNullOrEmpty()) fromApp else "Kharcha"
    }

    private fun launchApp() {
        val intent = createLaunchIntent() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun createLaunchIntent(): Intent? {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse("kharcha://")).apply {
            addFlags(flags)
            setPackage(packageName)
        }
        @Suppress("DEPRECATION")
        if (deepLink.resolveActivity(packageManager) != null) return deepLink
        return packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(flags)
        }
    }
}
