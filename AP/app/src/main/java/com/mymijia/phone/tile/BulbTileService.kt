package com.mymijia.phone.tile

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.mymijia.phone.App
import com.mymijia.phone.R
import com.mymijia.phone.data.NotBoundException
import com.mymijia.phone.data.NotLoggedInException
import com.mymijia.phone.data.bulbErrorText
import com.mymijia.phone.ui.MainActivity
import kotlinx.coroutines.launch

/**
 * Quick settings tile: one tap toggles the bound bulb (融富府灯泡).
 *
 * The tile shows the cached state immediately and refreshes it from the cloud
 * while the shade is open. Tapping reads the real state, flips it and caches
 * the result, so the tile stays in sync even if the bulb was changed elsewhere.
 */
class BulbTileService : TileService() {

    private val app get() = application as App

    @Volatile
    private var listening = false

    @Volatile
    private var busy = false

    override fun onStartListening() {
        super.onStartListening()
        listening = true
        // Don't overwrite the optimistic state of a toggle that is still in flight.
        if (!busy) renderCached()
        refreshFromCloud()
    }

    override fun onStopListening() {
        listening = false
        super.onStopListening()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        renderCached()
    }

    override fun onClick() {
        super.onClick()
        if (busy) return

        val binding = app.bindingStore.read()
        if (app.sessionStore.read() == null || binding == null) {
            openApp()
            return
        }

        busy = true
        // Flip right away for snappy feedback; the cloud call below confirms it.
        binding.lastOn?.let { renderState(!it, toggling = true) }

        app.appScope.launch {
            val result = app.manager.togglePower()
            busy = false
            result.onSuccess { on ->
                renderState(on, toggling = false)
                val name = app.bindingStore.read()?.name?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.tile_label)
                toast(
                    getString(
                        R.string.toast_state,
                        name,
                        getString(if (on) R.string.state_on else R.string.state_off),
                    )
                )
            }.onFailure { error ->
                if (error is NotLoggedInException || error is NotBoundException) {
                    renderCached()
                    openApp()
                } else {
                    renderCached()
                    toast(bulbErrorText(applicationContext, error))
                }
            }
        }
    }

    private fun refreshFromCloud() {
        if (app.sessionStore.read() == null || app.bindingStore.read() == null) {
            renderCached()
            return
        }
        app.appScope.launch {
            val result = app.manager.refreshPower()
            if (busy) return@launch
            result.onSuccess { on ->
                renderState(on, toggling = false)
            }.onFailure {
                renderCached()
            }
        }
    }

    private fun renderCached() {
        val tile = qsTile ?: return
        val session = app.sessionStore.read()
        val binding = app.bindingStore.read()
        val label = binding?.name?.takeIf { it.isNotBlank() } ?: getString(R.string.tile_label)

        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_bulb)
        tile.label = label
        tile.contentDescription = label

        if (session == null || binding == null) {
            tile.state = Tile.STATE_UNAVAILABLE
            setSubtitle(
                tile,
                getString(if (session == null) R.string.tile_sub_login else R.string.tile_sub_unbound),
            )
        } else {
            val on = binding.lastOn
            tile.state = if (on == true) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            setSubtitle(
                tile,
                getString(
                    when (on) {
                        true -> R.string.state_on
                        false -> R.string.state_off
                        null -> R.string.tile_sub_tap
                    }
                ),
            )
        }
        tile.updateTile()
    }

    private fun renderState(on: Boolean, toggling: Boolean) {
        if (!listening) return
        val tile = qsTile ?: return
        val label = app.bindingStore.read()?.name?.takeIf { it.isNotBlank() }
            ?: getString(R.string.tile_label)

        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_bulb)
        tile.label = label
        tile.contentDescription = label
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        setSubtitle(
            tile,
            getString(
                when {
                    toggling -> R.string.tile_sub_toggling
                    on -> R.string.state_on
                    else -> R.string.state_off
                }
            ),
        )
        tile.updateTile()
    }

    private fun setSubtitle(tile: Tile, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = text
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun toast(text: String) {
        Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /**
         * Asks the system to rebind the tile right away so onStartListening()
         * picks up a new login / binding / state even before the shade opens.
         */
        fun requestRefresh(context: Context) {
            runCatching {
                val appContext = context.applicationContext
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, BulbTileService::class.java),
                )
            }
        }
    }
}
